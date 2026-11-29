package org.soarin.timesheet.timelog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;

/** Integration tests for the admin timesheet view ({@link TimesheetService#forStudent}). */
class TimesheetServiceTest extends IntegrationTest {

    @Autowired
    private TimesheetService timesheets;

    private Student ada;

    @BeforeEach
    void addStudent() {
        ada = createStudent("1001", "Ada", "Lovelace");
    }

    private void entry(String in, String out) {
        entries.save(TimeEntry.manual(ada, newYork(in), newYork(out)));
    }

    @Test
    void groupsEntriesByDayNewestFirstWithTotals() {
        setNow("2026-11-20T12:00");
        entry("2026-11-16T15:00", "2026-11-16T17:00");
        entry("2026-11-16T18:00", "2026-11-16T19:30");
        entry("2026-11-18T15:00", "2026-11-18T16:00");

        TimesheetService.StudentTimesheet sheet = timesheets.forStudent(ada.getId(), null, null);

        assertThat(sheet.days()).extracting(TimesheetService.Day::date)
                .containsExactly(LocalDate.parse("2026-11-18"), LocalDate.parse("2026-11-16"));
        assertThat(sheet.days().get(1).entries()).hasSize(2);
        assertThat(sheet.days().get(1).total()).isEqualTo(Duration.ofMinutes(210));
        assertThat(sheet.total()).isEqualTo(Duration.ofMinutes(270));
    }

    @Test
    void anEntryCrossingMidnightIsSplitBetweenDaysLikeTheKiosk() {
        setNow("2026-11-20T12:00");
        entry("2026-11-16T22:00", "2026-11-17T02:00");

        TimesheetService.StudentTimesheet sheet = timesheets.forStudent(ada.getId(), null, null);

        assertThat(sheet.days()).hasSize(2);
        TimesheetService.Day nov17 = sheet.days().get(0);
        TimesheetService.Day nov16 = sheet.days().get(1);
        assertThat(nov17.date()).isEqualTo("2026-11-17");
        assertThat(nov17.entries()).isEmpty();                 // listed on the day it started...
        assertThat(nov17.total()).isEqualTo(Duration.ofHours(2)); // ...but counted on both days
        assertThat(nov16.entries()).hasSize(1);
        assertThat(nov16.entries().get(0).length()).isEqualTo(Duration.ofHours(4));
        assertThat(nov16.total()).isEqualTo(Duration.ofHours(2));
        assertThat(sheet.total()).isEqualTo(Duration.ofHours(4));
    }

    @Test
    void anOpenEntryCountsUntilNow() {
        setNow("2026-11-20T15:00");
        entries.save(new TimeEntry(ada, newYork("2026-11-20T13:30")));

        TimesheetService.StudentTimesheet sheet = timesheets.forStudent(ada.getId(), null, null);

        assertThat(sheet.total()).isEqualTo(Duration.ofMinutes(90));
        assertThat(sheet.days().get(0).entries().get(0).open()).isTrue();
    }

    @Test
    void defaultRangeIsTheLastTwoWeeks() {
        setNow("2026-11-20T12:00");
        entry("2026-11-06T15:00", "2026-11-06T16:00"); // 15 days ago - outside
        entry("2026-11-07T15:00", "2026-11-07T16:00"); // 14th day - inside

        TimesheetService.StudentTimesheet sheet = timesheets.forStudent(ada.getId(), null, null);

        assertThat(sheet.from()).isEqualTo("2026-11-07");
        assertThat(sheet.to()).isEqualTo("2026-11-20");
        assertThat(sheet.total()).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void customRangeIsHonoured() {
        setNow("2026-11-20T12:00");
        entry("2026-10-01T15:00", "2026-10-01T16:00");

        TimesheetService.StudentTimesheet sheet = timesheets.forStudent(ada.getId(),
                LocalDate.parse("2026-09-25"), LocalDate.parse("2026-10-05"));

        assertThat(sheet.total()).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void backwardsOrTooLongRangesAreRejected() {
        assertThatThrownBy(() -> timesheets.forStudent(ada.getId(), LocalDate.parse("2026-11-10"), LocalDate.parse("2026-11-01")))
                .isInstanceOf(TimesheetException.class);
        assertThatThrownBy(() -> timesheets.forStudent(ada.getId(), LocalDate.parse("2026-01-01"), LocalDate.parse("2026-11-01")))
                .isInstanceOf(TimesheetException.class).hasMessageContaining("92");
    }
}
