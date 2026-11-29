package org.soarin.timesheet.forms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.forms.FormService.Cell;
import org.soarin.timesheet.forms.FormService.GridFilter;
import org.soarin.timesheet.forms.FormService.GridRow;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;

/** Integration tests for {@link FormService}: form types, the grid and saving it. */
class FormServiceTest extends IntegrationTest {

    @Autowired
    private FormService forms;

    @Autowired
    private FormRecordRepository records;

    private Student ada;
    private Student grace;
    private FormType safety;
    private FormType photo;

    private static final GridFilter EVERYONE = new GridFilter(null, null, false);

    @BeforeEach
    void setUp() {
        ada = createStudent("1001", "Ada", "Lovelace");
        grace = createStudent("1002", "Grace", "Hopper");
        safety = forms.createType("Shop Safety Quiz", null, 1, "chris");
        photo = forms.createType("Photo Release", "Signed by a parent", 2, "chris");
    }

    private Cell cell(Student s, FormType f) {
        return new Cell(s.getId(), f.getId());
    }

    private GridRow rowFor(FormService.FormGrid grid, Student s) {
        return grid.rows().stream().filter(r -> r.student().getId().equals(s.getId())).findFirst().orElseThrow();
    }

    // ---- form types -------------------------------------------------------------------------

    @Test
    void gridColumnsFollowTheOrderAndNamesAreUnique() {
        forms.createType("Consent and Release", null, 0, "chris");
        assertThat(forms.grid(EVERYONE).forms()).extracting(FormType::getName)
                .containsExactly("Consent and Release", "Shop Safety Quiz", "Photo Release");

        assertThatThrownBy(() -> forms.createType("photo release", null, 0, "chris"))
                .isInstanceOf(FormException.class).hasMessageContaining("already a form");
        assertThatThrownBy(() -> forms.createType("  ", null, 0, "chris")).isInstanceOf(FormException.class);
        assertThatThrownBy(() -> forms.createType("X", null, 1000, "chris")).isInstanceOf(FormException.class);
    }

    @Test
    void archivingHidesAFormButKeepsItsRecords() {
        forms.saveGrid(List.of(), List.of(cell(ada, photo)), "chris");

        forms.setActive(photo.getId(), false, "chris");

        assertThat(forms.grid(EVERYONE).forms()).extracting(FormType::getName).containsExactly("Shop Safety Quiz");
        assertThat(records.countForFormType(photo.getId())).isEqualTo(1);
        forms.setActive(photo.getId(), true, "chris");
        assertThat(rowFor(forms.grid(EVERYONE), ada).has(photo.getId())).isTrue();
    }

    @Test
    void aFormCanOnlyBeDeletedWhenNobodyHasItRecorded() {
        forms.saveGrid(List.of(), List.of(cell(ada, photo)), "chris");

        assertThatThrownBy(() -> forms.deleteType(photo.getId(), "chris"))
                .isInstanceOf(FormException.class).hasMessageContaining("Archive it instead");
        forms.deleteType(safety.getId(), "chris");
        assertThat(forms.allTypes()).extracting(FormType::getName).containsExactly("Photo Release");
    }

    // ---- the grid ---------------------------------------------------------------------------

    @Test
    void gridShowsActiveStudentsWithWhatTheyAreMissing() {
        forms.saveGrid(List.of(), List.of(cell(ada, safety), cell(ada, photo), cell(grace, safety)), "chris");
        Student gone = students.findById(createStudent("1003", "Gone", "Away").getId()).orElseThrow();
        gone.setActive(false);
        students.save(gone);

        FormService.FormGrid grid = forms.grid(EVERYONE);

        assertThat(grid.rows()).extracting(r -> r.student().getLastName()).containsExactly("Hopper", "Lovelace");
        assertThat(rowFor(grid, ada).missing()).isZero();
        assertThat(rowFor(grid, grace).missing()).isEqualTo(1);
        assertThat(rowFor(grid, grace).record(safety.getId()).recordedBy()).isEqualTo("chris");
        assertThat(grid.doneCount(safety.getId())).isEqualTo(2);
    }

    @Test
    void filtersByMissingGroupAndSearch() {
        forms.saveGrid(List.of(), List.of(cell(ada, safety), cell(ada, photo)), "chris");
        putInGroups(grace, createGroup("Build", 0));

        assertThat(forms.grid(new GridFilter(null, null, true)).rows())
                .extracting(r -> r.student().getLastName()).containsExactly("Hopper");
        Long buildId = groupService.all().get(0).getId();
        assertThat(forms.grid(new GridFilter(buildId, null, false)).rows())
                .extracting(r -> r.student().getLastName()).containsExactly("Hopper");
        assertThat(forms.grid(new GridFilter(null, "love", false)).rows())
                .extracting(r -> r.student().getLastName()).containsExactly("Lovelace");
    }

    // ---- saving -----------------------------------------------------------------------------

    @Test
    void savingTicksAndUnticks() {
        FormService.SaveResult first = forms.saveGrid(List.of(), List.of(cell(ada, safety), cell(grace, photo)), "chris");
        assertThat(first.added()).isEqualTo(2);

        FormService.SaveResult second = forms.saveGrid(
                List.of(cell(ada, safety), cell(grace, photo)), List.of(cell(ada, safety)), "pat");

        assertThat(second.added()).isZero();
        assertThat(second.removed()).isEqualTo(1);
        assertThat(rowFor(forms.grid(EVERYONE), grace).has(photo.getId())).isFalse();
        assertThat(rowFor(forms.grid(EVERYONE), ada).record(safety.getId()).recordedBy()).isEqualTo("chris");
    }

    /**
     * Two admins open the grid (nothing ticked). Pat ticks Grace and saves; then Chris ticks Ada and
     * saves from the older page. Pat's tick must survive - only Chris's own change is applied.
     */
    @Test
    void savesFromTwoOpenPagesDoNotUndoEachOther() {
        List<Cell> shownToBoth = List.of();

        forms.saveGrid(shownToBoth, List.of(cell(grace, safety)), "pat");
        forms.saveGrid(shownToBoth, List.of(cell(ada, safety)), "chris");

        FormService.FormGrid grid = forms.grid(EVERYONE);
        assertThat(rowFor(grid, grace).has(safety.getId())).isTrue();
        assertThat(rowFor(grid, ada).has(safety.getId())).isTrue();
    }

    @Test
    void cannotTickAnArchivedFormOrAMissingStudent() {
        forms.setActive(photo.getId(), false, "chris");
        assertThatThrownBy(() -> forms.saveGrid(List.of(), List.of(cell(ada, photo)), "chris"))
                .isInstanceOf(FormException.class);
        assertThatThrownBy(() -> forms.saveGrid(List.of(), List.of(new Cell(999_999L, safety.getId())), "chris"))
                .isInstanceOf(FormException.class);
        assertThat(records.findForStudent(ada.getId())).isEmpty();
    }

    @Test
    void cellsAreParsedStrictly() {
        assertThat(Cell.parse("12:3")).isEqualTo(new Cell(12, 3));
        assertThat(new Cell(12, 3).key()).isEqualTo("12:3");
        for (String bad : new String[] {null, "", "12", "12:x", "1:2:3", "a:b"}) {
            assertThatThrownBy(() -> Cell.parse(bad)).isInstanceOf(FormException.class);
        }
    }

    @Test
    void statusForOneStudent() {
        forms.saveGrid(List.of(), List.of(cell(ada, photo)), "chris");

        List<FormService.FormStatus> status = forms.statusFor(ada.getId());

        assertThat(status).extracting(s -> s.form().getName()).containsExactly("Shop Safety Quiz", "Photo Release");
        assertThat(status).extracting(FormService.FormStatus::done).containsExactly(false, true);
    }
}
