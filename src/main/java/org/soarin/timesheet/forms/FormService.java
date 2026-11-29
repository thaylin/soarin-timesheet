package org.soarin.timesheet.forms;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.soarin.timesheet.forms.FormRecordRepository.FormRecord;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentRepository;
import org.soarin.timesheet.student.StudentService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Forms students must turn in: managing the kinds of form, the forms grid (every student × every
 * active form), and recording which are turned in.
 *
 * <h2>How saving the grid works (and why)</h2>
 * The grid page sends back two lists of {@code studentId:formId} pairs: the boxes that were ticked
 * <em>when the page was shown</em> ("was") and the boxes ticked <em>now</em> ("done"). We only apply
 * the <b>difference</b> - newly ticked pairs are added, newly unticked ones removed - and leave every
 * other cell alone. So if two admins have the grid open and each ticks different students, neither
 * save undoes the other's work.
 *
 * <p>Log lines contain the admin, counts and internal ids only - never student names.
 */
@Service
public class FormService {

    private static final Logger log = LoggerFactory.getLogger(FormService.class);

    /** A student-form pair, written as {@code "studentId:formId"} in the grid's form fields. */
    public record Cell(long studentId, long formTypeId) {

        /** Parses {@code "12:3"}. @throws FormException if it isn't in that shape */
        public static Cell parse(String text) {
            String[] parts = text == null ? new String[0] : text.split(":", -1);
            try {
                if (parts.length == 2) {
                    return new Cell(Long.parseLong(parts[0]), Long.parseLong(parts[1]));
                }
            } catch (NumberFormatException e) {
                // fall through
            }
            throw new FormException("The form grid sent something unexpected. Please reload the page and try again.");
        }

        /** The text form used in the page, e.g. {@code "12:3"}. */
        public String key() {
            return studentId + ":" + formTypeId;
        }
    }

    /** One student's row in the grid. {@code records} is keyed by form type id. */
    public record GridRow(Student student, Map<Long, FormRecord> records, int missing) {

        public boolean has(Long formTypeId) {
            return records.containsKey(formTypeId);
        }

        public FormRecord record(Long formTypeId) {
            return records.get(formTypeId);
        }
    }

    /** The whole grid: the active forms (columns) and one row per student shown. */
    public record FormGrid(List<FormType> forms, List<GridRow> rows) {

        /** How many of the shown students have turned in each form. */
        public long doneCount(Long formTypeId) {
            return rows.stream().filter(r -> r.has(formTypeId)).count();
        }
    }

    /**
     * Which students the grid shows.
     *
     * @param groupId     only members of this group, or null for everyone
     * @param query       name / student ID search text, or blank
     * @param missingOnly only students missing at least one active form
     */
    public record GridFilter(Long groupId, String query, boolean missingOnly) {
    }

    /** One active form and whether a student has turned it in (for the student page). */
    public record FormStatus(FormType form, FormRecord record) {

        public boolean done() {
            return record != null;
        }
    }

    /** What a grid save changed. */
    public record SaveResult(int added, int removed) {
    }

    private final FormTypeRepository formTypes;
    private final FormRecordRepository records;
    private final StudentService studentService;
    private final StudentRepository students;
    private final Clock clock;

    public FormService(FormTypeRepository formTypes, FormRecordRepository records, StudentService studentService,
                       StudentRepository students, Clock clock) {
        this.formTypes = formTypes;
        this.records = records;
        this.studentService = studentService;
        this.students = students;
        this.clock = clock;
    }

    // ---- the grid ---------------------------------------------------------------------------

    /** The forms grid for active students matching the filter, sorted by last name. */
    @Transactional(readOnly = true)
    public FormGrid grid(GridFilter filter) {
        List<FormType> forms = formTypes.findActiveInOrder();
        List<Student> shown = studentService.search(filter.query(), StudentService.Filter.ACTIVE);
        if (filter.groupId() != null) {
            Set<Long> members = students.findMembersOfGroup(filter.groupId()).stream()
                    .map(Student::getId).collect(Collectors.toSet());
            shown = shown.stream().filter(s -> members.contains(s.getId())).toList();
        }

        Map<Long, Map<Long, FormRecord>> byStudent = new HashMap<>();
        for (FormRecord r : records.findForStudents(shown.stream().map(Student::getId).toList())) {
            byStudent.computeIfAbsent(r.studentId(), id -> new HashMap<>()).put(r.formTypeId(), r);
        }

        List<GridRow> rows = new ArrayList<>();
        for (Student s : shown) {
            Map<Long, FormRecord> mine = byStudent.getOrDefault(s.getId(), Map.of());
            int missing = (int) forms.stream().filter(f -> !mine.containsKey(f.getId())).count();
            if (!filter.missingOnly() || missing > 0) {
                rows.add(new GridRow(s, mine, missing));
            }
        }
        return new FormGrid(forms, rows);
    }

    /**
     * Saves a grid: applies only the cells that changed since the page was shown (see the class
     * notes). Ticking needs an existing student and an <em>active</em> form; un-ticking always works.
     *
     * @param wasDone cells that were ticked when the page was shown
     * @param nowDone cells ticked when the admin pressed Save
     */
    @Transactional
    public SaveResult saveGrid(Collection<Cell> wasDone, Collection<Cell> nowDone, String actorUsername) {
        Set<Cell> before = new HashSet<>(wasDone);
        Set<Cell> after = new HashSet<>(nowDone);
        Set<Cell> toAdd = new HashSet<>(after);
        toAdd.removeAll(before);
        Set<Cell> toRemove = new HashSet<>(before);
        toRemove.removeAll(after);

        Set<Long> activeForms = formTypes.findActiveInOrder().stream().map(FormType::getId).collect(Collectors.toSet());
        int added = 0;
        for (Cell cell : toAdd) {
            if (!activeForms.contains(cell.formTypeId()) || !students.existsById(cell.studentId())) {
                throw new FormException("A student or form on the page no longer exists. Please reload the page.");
            }
            added += records.insertIfAbsent(cell.studentId(), cell.formTypeId(), actorUsername, clock.instant()) ? 1 : 0;
        }
        int removed = 0;
        for (Cell cell : toRemove) {
            removed += records.delete(cell.studentId(), cell.formTypeId()) ? 1 : 0;
        }
        if (added + removed > 0) {
            log.info("Admin '{}' updated forms: {} ticked, {} unticked", actorUsername, added, removed);
        }
        return new SaveResult(added, removed);
    }

    /** One student's status for every active form (for their edit page). */
    @Transactional(readOnly = true)
    public List<FormStatus> statusFor(long studentId) {
        Map<Long, FormRecord> mine = new HashMap<>();
        for (FormRecord r : records.findForStudent(studentId)) {
            mine.put(r.formTypeId(), r);
        }
        return formTypes.findActiveInOrder().stream()
                .map(f -> new FormStatus(f, mine.get(f.getId())))
                .toList();
    }

    // ---- form types -------------------------------------------------------------------------

    /** Every form type, active ones first. */
    @Transactional(readOnly = true)
    public List<FormType> allTypes() {
        return formTypes.findAllInOrder();
    }

    @Transactional(readOnly = true)
    public FormType getType(long id) {
        return formTypes.findById(id).orElseThrow(() -> new FormException("Form not found."));
    }

    /** How many students have this form recorded (shown on the management page). */
    @Transactional(readOnly = true)
    public long recordCount(long formTypeId) {
        return records.countForFormType(formTypeId);
    }

    @Transactional
    public FormType createType(String name, String description, Integer sortOrder, String actorUsername) {
        FormType type = formTypes.save(new FormType(requireName(name, null), cleanDescription(description),
                cleanSortOrder(sortOrder)));
        log.info("Admin '{}' added form type {} ('{}')", actorUsername, type.getId(), type.getName());
        return type;
    }

    @Transactional
    public FormType updateType(long id, String name, String description, Integer sortOrder, String actorUsername) {
        FormType type = getType(id);
        type.update(requireName(name, id), cleanDescription(description), cleanSortOrder(sortOrder));
        log.info("Admin '{}' edited form type {} ('{}')", actorUsername, id, type.getName());
        return type;
    }

    /** Archives (hides from the grid, keeping records) or restores a form type. */
    @Transactional
    public void setActive(long id, boolean active, String actorUsername) {
        FormType type = getType(id);
        type.setActive(active);
        log.info("Admin '{}' {} form type {}", actorUsername, active ? "restored" : "archived", id);
    }

    /** Deletes a form type - only allowed if no student has it recorded (otherwise archive it). */
    @Transactional
    public void deleteType(long id, String actorUsername) {
        FormType type = getType(id);
        long inUse = records.countForFormType(id);
        if (inUse > 0) {
            throw new FormException("\"" + type.getName() + "\" is recorded for " + inUse + " student"
                    + (inUse == 1 ? "" : "s") + ", so it can't be deleted. Archive it instead - that hides it "
                    + "from the grid but keeps the records.");
        }
        formTypes.delete(type);
        log.info("Admin '{}' deleted form type {} ('{}')", actorUsername, id, type.getName());
    }

    private String requireName(String name, Long existingId) {
        String clean = name == null ? "" : name.strip();
        if (clean.isEmpty() || clean.length() > 80) {
            throw new FormException("Please enter a form name (up to 80 characters).");
        }
        formTypes.findByNameIgnoreCase(clean)
                .filter(other -> !other.getId().equals(existingId))
                .ifPresent(other -> {
                    throw new FormException("There is already a form called \"" + other.getName() + "\".");
                });
        return clean;
    }

    private static String cleanDescription(String description) {
        String clean = description == null ? "" : description.strip();
        if (clean.length() > 300) {
            throw new FormException("The description can be at most 300 characters.");
        }
        return clean.isEmpty() ? null : clean;
    }

    private static int cleanSortOrder(Integer sortOrder) {
        int value = sortOrder == null ? 0 : sortOrder;
        if (value < 0 || value > 999) {
            throw new FormException("The order must be a number from 0 to 999.");
        }
        return value;
    }
}
