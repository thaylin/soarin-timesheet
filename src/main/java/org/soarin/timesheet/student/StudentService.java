package org.soarin.timesheet.student;

import org.springframework.context.ApplicationEventPublisher;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.soarin.timesheet.groups.StudentGroup;
import org.soarin.timesheet.groups.StudentGroupRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Roster management for the admin area: search, add, edit, deactivate and reactivate students.
 *
 * <p>Rules enforced here (so they hold no matter which page or import calls them):
 * <ul>
 *   <li>Every change passes the {@link StudentDetails} validation rules.</li>
 *   <li>Student IDs are stored trimmed and upper-case, and must be unique - including among
 *       inactive students, so an old badge number can't silently be reused.</li>
 *   <li>Students are never deleted, only deactivated (their time history must be kept).</li>
 * </ul>
 *
 * <p><b>FERPA logging:</b> log lines name the admin who acted and the student's internal
 * database id only - never the student's name or student ID.
 */
@Service
public class StudentService {

    private static final Logger log = LoggerFactory.getLogger(StudentService.class);

    /** Which students a roster search should include. */
    public enum Filter {
        ACTIVE(List.of(true)),
        INACTIVE(List.of(false)),
        ALL(List.of(true, false));

        private final List<Boolean> activeStates;

        Filter(List<Boolean> activeStates) {
            this.activeStates = activeStates;
        }
    }

    private final StudentRepository students;
    private final StudentGroupRepository groups;
    private final Validator validator;
    private final ApplicationEventPublisher events;

    public StudentService(StudentRepository students, StudentGroupRepository groups, Validator validator,
                          ApplicationEventPublisher events) {
        this.students = students;
        this.groups = groups;
        this.validator = validator;
        this.events = events;
    }

    /**
     * Finds <b>students</b> (not mentors) whose first name, last name, full name or student ID
     * contains the search text (case-insensitive). Blank search text lists everyone matching the
     * filter. Every student-only page (students list, forms grid, reports) uses this.
     */
    @Transactional(readOnly = true)
    public List<Student> search(String text, Filter filter) {
        return search(text, filter, PersonKind.STUDENT);
    }

    /** Like {@link #search(String, Filter)} but for the given kind (the Mentors page asks for mentors). */
    @Transactional(readOnly = true)
    public List<Student> search(String text, Filter filter, PersonKind kind) {
        String term = text == null ? "" : text.strip();
        String escaped = term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return students.search(kind, filter.activeStates,
                "%" + escaped.toLowerCase(Locale.ROOT) + "%",
                "%" + escaped.toUpperCase(Locale.ROOT) + "%");
    }

    /**
     * How many active students have years of service "Not set" (issue #47). After the v2.0.0
     * update that is everyone, until an admin fills them in.
     */
    @Transactional(readOnly = true)
    public long countActiveWithYearsNotSet() {
        return students.countByActiveTrueAndKindAndYearsOfServiceIsNull(PersonKind.STUDENT);
    }

    /** One student, with their groups loaded (so pages can show them). */
    @Transactional(readOnly = true)
    public Student get(long id) {
        return students.findWithGroupsById(id).orElseThrow(() -> new StudentException(null, "Student not found."));
    }

    /** Adds a new, active student (in the chosen groups, if any). */
    @Transactional
    public Student create(StudentDetails details, String actorUsername) {
        return create(details, PersonKind.STUDENT, actorUsername);
    }

    /**
     * Adds a new, active student or mentor. Badge IDs are unique across both. Both can be put in
     * groups: for a student it describes which parts of the team they're in; for a mentor it only marks them as one
     * of the group's mentors (issue #46 - see {@code GroupService}).
     */
    @Transactional
    public Student create(StudentDetails details, PersonKind kind, String actorUsername) {
        validate(details);
        String number = details.normalizedStudentNumber();
        if (students.findByStudentNumber(number).isPresent()) {
            throw duplicateId();
        }
        Student student = new Student(number, details.getFirstName(), details.getLastName(), kind);
        if (kind == PersonKind.STUDENT) {
            // Mentors never get these (they have no requirement and no grade).
            student.setYearsOfService(details.getYearsOfService());
            student.setGradeLevel(details.getGradeLevel());
        }
        applyGroups(student, details.getGroupIds());
        Student saved = students.save(student);
        log.info("Admin '{}' added {} id {}", actorUsername, kind.word(), saved.getId());
        if (kind == PersonKind.STUDENT) {
            // Lets the season feature freeze their years of service for the active season (issue #48).
            events.publishEvent(new StudentAddedEvent(saved.getId()));
        }
        return saved;
    }

    /** Changes a student's details (including their student ID, e.g. for a replacement badge). */
    @Transactional
    public Student update(long id, StudentDetails details, String actorUsername) {
        validate(details);
        Student student = get(id);
        String number = details.normalizedStudentNumber();
        students.findByStudentNumber(number)
                .filter(other -> !other.getId().equals(student.getId()))
                .ifPresent(other -> {
                    throw duplicateId();
                });
        if (student.isMentor()) {
            details.clearStudentOnlyFields();
        }
        boolean detailsChanged = student.updateDetails(number, details.getFirstName(), details.getLastName(),
                details.getYearsOfService(), details.getGradeLevel());
        boolean groupsChanged = applyGroups(student, details.getGroupIds());
        if (detailsChanged || groupsChanged) {
            log.info("Admin '{}' edited {} id {}", actorUsername, student.getKind().word(), student.getId());
        }
        return student;
    }

    /**
     * Puts the student (or mentor) in exactly the given groups. {@code null} = leave their groups
     * alone (the CSV import does that); an empty list = no groups.
     *
     * <p>Mentors used to be refused here. Since issue #46 they may be in groups as "group mentors":
     * that is safe because every requirement/member calculation filters to students (and since
     * issue #48 groups carry no hours at all).
     *
     * @return true if their groups changed
     */
    private boolean applyGroups(Student student, List<Long> groupIds) {
        if (groupIds == null) {
            return false;
        }
        Set<Long> wanted = new HashSet<>(groupIds);
        List<StudentGroup> found = groups.findAllById(wanted);
        if (found.size() != wanted.size()) {
            throw new StudentException("groupIds", "One of the chosen groups no longer exists. Please reload the page.");
        }
        return student.setGroups(found);
    }

    /**
     * Deactivates or reactivates a student. An inactive student's scans are treated as
     * "not recognized" at the kiosk. If they were signed in at the time, that entry stays open
     * and is closed (and flagged for review) by the midnight auto sign-out as usual.
     * <p>
     * Deactivating also announces a {@link PersonDeactivatedEvent}, so other features can tidy up
     * - e.g. their profile picture is deleted. Reactivating does not bring that back.
     */
    @Transactional
    public void setActive(long id, boolean active, String actorUsername) {
        Student student = get(id);
        if (student.isActive() != active) {
            student.setActive(active);
            log.info("Admin '{}' {} {} id {}", actorUsername, active ? "reactivated" : "deactivated", student.getKind().word(), student.getId());
            if (!active) {
                events.publishEvent(new PersonDeactivatedEvent(student.getId(), actorUsername));
            }
        }
    }

    private void validate(StudentDetails details) {
        Set<ConstraintViolation<StudentDetails>> problems = validator.validate(details);
        if (!problems.isEmpty()) {
            ConstraintViolation<StudentDetails> first = problems.iterator().next();
            throw new StudentException(first.getPropertyPath().toString(), first.getMessage());
        }
    }

    private static StudentException duplicateId() {
        return new StudentException("studentNumber", "Another student or mentor already has that ID.");
    }
}
