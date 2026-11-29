package org.soarin.timesheet.groups;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;

/** Integration tests for {@link GroupService}. */
class GroupServiceTest extends IntegrationTest {

    @Autowired
    private StudentGroupRepository groups;

    @Test
    void createEditAndListGroups() {
        StudentGroup build = groupService.create(" Build ", new BigDecimal("7.5"), "chris");
        assertThat(build.getName()).isEqualTo("Build");
        assertThat(build.getRequiredMinutes()).isEqualTo(450);
        assertThat(build.requiredHours()).isEqualByComparingTo("7.50");

        groupService.update(build.getId(), "Build team", BigDecimal.valueOf(60), "chris");
        assertThat(groups.findById(build.getId()).orElseThrow().getRequiredMinutes()).isEqualTo(3600);

        groupService.create("Business", null, "chris"); // no hours = no requirement
        assertThat(groupService.list()).extracting(s -> s.group().getName()).containsExactly("Build team", "Business");
    }

    @Test
    void namesAreUniqueIgnoringCase() {
        StudentGroup build = createGroup("Build", 60);

        assertThatThrownBy(() -> groupService.create("BUILD", BigDecimal.TEN, "chris"))
                .isInstanceOf(GroupException.class).hasMessageContaining("already a group");
        // Renaming a group to its own name (different case) is fine.
        groupService.update(build.getId(), "build", BigDecimal.TEN, "chris");
    }

    @Test
    void hoursAndNamesAreValidated() {
        assertThatThrownBy(() -> groupService.create("X", new BigDecimal("-1"), "c")).isInstanceOf(GroupException.class);
        assertThatThrownBy(() -> groupService.create("X", new BigDecimal("1000.5"), "c")).isInstanceOf(GroupException.class);
        assertThatThrownBy(() -> groupService.create("  ", BigDecimal.ONE, "c")).isInstanceOf(GroupException.class);
        assertThatThrownBy(() -> groupService.create("x".repeat(61), BigDecimal.ONE, "c")).isInstanceOf(GroupException.class);
    }

    @Test
    void memberCountsAndMembersListActiveStudentsFirst() {
        StudentGroup build = createGroup("Build", 60);
        Student ada = createStudent("1", "Ada", "Lovelace");
        Student alan = createStudent("2", "Alan", "Turing");
        putInGroups(ada, build);
        putInGroups(alan, build);
        Student inactive = students.findById(alan.getId()).orElseThrow();
        inactive.setActive(false);
        students.save(inactive);

        assertThat(groupService.list().get(0).activeMembers()).isEqualTo(1);
        assertThat(groupService.members(build.getId())).extracting(Student::getLastName).containsExactly("Lovelace", "Turing");
    }

    @Test
    void deletingAGroupKeepsItsStudents() {
        StudentGroup build = createGroup("Build", 60);
        Student ada = createStudent("1", "Ada", "Lovelace");
        putInGroups(ada, build);

        groupService.delete(build.getId(), "chris");

        assertThat(groups.count()).isZero();
        assertThat(students.findWithGroupsById(ada.getId()).orElseThrow().getGroups()).isEmpty();
    }
}
