package org.soarin.timesheet.groups;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Groups and their required hours ("Add, Remove and Edit hours for each group").
 *
 * <p>Rules: names are 1-60 characters and unique ignoring capitalisation; required hours are
 * 0-{@value StudentGroup#MAX_REQUIRED_HOURS_TEXT} (stored as minutes). Deleting a group removes its
 * memberships but never students. Who is in which group is set on each student's edit page
 * ({@code StudentService}).
 */
@Service
public class GroupService {

    private static final Logger log = LoggerFactory.getLogger(GroupService.class);

    /** A group with how many active students are in it, for the groups list. */
    public record GroupSummary(StudentGroup group, long activeMembers) {
    }

    private final StudentGroupRepository groups;
    private final StudentRepository students;

    public GroupService(StudentGroupRepository groups, StudentRepository students) {
        this.groups = groups;
        this.students = students;
    }

    /** All groups alphabetically, with active member counts. */
    @Transactional(readOnly = true)
    public List<GroupSummary> list() {
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : groups.countActiveMembers()) {
            counts.put((Long) row[0], (Long) row[1]);
        }
        return groups.findAllSorted().stream()
                .map(g -> new GroupSummary(g, counts.getOrDefault(g.getId(), 0L)))
                .toList();
    }

    /** All groups alphabetically (e.g. for the checkboxes on the student form). */
    @Transactional(readOnly = true)
    public List<StudentGroup> all() {
        return groups.findAllSorted();
    }

    @Transactional(readOnly = true)
    public StudentGroup get(long id) {
        return groups.findById(id).orElseThrow(() -> new GroupException("Group not found."));
    }

    /** A group's members: active students first, then by last name. */
    @Transactional(readOnly = true)
    public List<Student> members(long groupId) {
        get(groupId);
        return students.findMembersOfGroup(groupId);
    }

    @Transactional
    public StudentGroup create(String name, BigDecimal requiredHours, String actorUsername) {
        String clean = requireName(name, null);
        StudentGroup group = groups.save(new StudentGroup(clean, toMinutes(requiredHours)));
        log.info("Admin '{}' created group {} ('{}', {} h)", actorUsername, group.getId(), clean, group.requiredHours());
        return group;
    }

    @Transactional
    public StudentGroup update(long id, String name, BigDecimal requiredHours, String actorUsername) {
        StudentGroup group = get(id);
        String clean = requireName(name, id);
        group.update(clean, toMinutes(requiredHours));
        log.info("Admin '{}' edited group {} ('{}', {} h)", actorUsername, id, clean, group.requiredHours());
        return group;
    }

    /** Deletes a group; its memberships go with it (the database cascades), students stay. */
    @Transactional
    public void delete(long id, String actorUsername) {
        StudentGroup group = get(id);
        groups.delete(group);
        log.info("Admin '{}' deleted group {} ('{}')", actorUsername, id, group.getName());
    }

    private String requireName(String name, Long existingId) {
        String clean = name == null ? "" : name.strip();
        if (clean.isEmpty() || clean.length() > 60) {
            throw new GroupException("Please enter a group name (up to 60 characters).");
        }
        groups.findByNameIgnoreCase(clean)
                .filter(other -> !other.getId().equals(existingId))
                .ifPresent(other -> {
                    throw new GroupException("There is already a group called \"" + other.getName() + "\".");
                });
        return clean;
    }

    /** Hours (e.g. 7.5) to whole minutes, after checking the range. Empty means 0. */
    static int toMinutes(BigDecimal hours) {
        BigDecimal value = hours == null ? BigDecimal.ZERO : hours;
        if (value.signum() < 0 || value.compareTo(StudentGroup.MAX_REQUIRED_HOURS) > 0) {
            throw new GroupException("Required hours must be between 0 and " + StudentGroup.MAX_REQUIRED_HOURS + ".");
        }
        return value.multiply(BigDecimal.valueOf(60)).setScale(0, RoundingMode.HALF_UP).intValueExact();
    }
}
