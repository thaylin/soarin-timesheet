package org.soarin.timesheet.groups;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
        StudentGroup build = groupService.create(" Build ", "chris");
        assertThat(build.getName()).isEqualTo("Build");

        groupService.update(build.getId(), "Build team", "chris");
        assertThat(groups.findById(build.getId()).orElseThrow().getName()).isEqualTo("Build team");

        groupService.create("Business", "chris");
        assertThat(groupService.list()).extracting(s -> s.group().getName()).containsExactly("Build team", "Business");
    }

    @Test
    void namesAreUniqueIgnoringCase() {
        StudentGroup build = createGroup("Build");

        assertThatThrownBy(() -> groupService.create("BUILD", "chris"))
                .isInstanceOf(GroupException.class).hasMessageContaining("already a group");
        // Renaming a group to its own name (different case) is fine.
        groupService.update(build.getId(), "build", "chris");
    }

    @Test
    void namesAreValidated() {
        assertThatThrownBy(() -> groupService.create("  ", "c")).isInstanceOf(GroupException.class);
        assertThatThrownBy(() -> groupService.create("x".repeat(61), "c")).isInstanceOf(GroupException.class);
    }

    @Test
    void memberCountsAndMembersListActiveStudentsFirst() {
        StudentGroup build = createGroup("Build");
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
        StudentGroup build = createGroup("Build");
        Student ada = createStudent("1", "Ada", "Lovelace");
        putInGroups(ada, build);

        groupService.delete(build.getId(), "chris");

        assertThat(groups.count()).isZero();
        assertThat(students.findWithGroupsById(ada.getId()).orElseThrow().getGroups()).isEmpty();
    }
}
