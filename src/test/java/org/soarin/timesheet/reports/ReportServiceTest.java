package org.soarin.timesheet.reports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.soarin.timesheet.timelog.AutoCloseService;
import org.soarin.timesheet.timelog.TimeEntry;
import org.springframework.beans.factory.annotation.Autowired;

/** Integration tests for {@link ReportService} against real PostgreSQL. Times are New York local. */
class ReportServiceTest extends IntegrationTest {

    @Autowired
    private ReportService reports;

    @Autowired
    private AutoCloseService autoClose;

    private Student ada;
    private Student grace;

    private static final ReportRange NOVEMBER_16_TO_20 =
            new ReportRange(LocalDate.parse("2026-11-16"), LocalDate.parse("2026-11-20"));

    @BeforeEach
    void setUp() {
        setNow("2026-11-25T12:00");
        ada = createStudent("1001", "Ada", "Lovelace");
        grace = createStudent("1002", "Grace", "Hopper");
    }

    private void entry(Student s, String in, String out) {
        entries.save(TimeEntry.manual(s, newYork(in), newYork(out)));
    }

    private ReportService.StudentTotals rowFor(ReportService.TeamTimeReport report, Student s) {
        return report.rows().stream().filter(r -> r.student().getId().equals(s.getId())).findFirst().orElseThrow();
    }

    @Test
    void teamTimeTotalsDaysAndVisits() {
        entry(ada, "2026-11-16T15:00", "2026-11-16T17:00");
        entry(ada, "2026-11-16T18:00", "2026-11-16T19:00");
        entry(ada, "2026-11-18T15:00", "2026-11-18T16:30");
        entry(grace, "2026-11-17T15:00", "2026-11-17T16:00");

        ReportService.TeamTimeReport report = reports.teamTime(NOVEMBER_16_TO_20);

        ReportService.StudentTotals a = rowFor(report, ada);
        assertThat(a.total()).isEqualTo(Duration.ofMinutes(270));
        assertThat(a.daysPresent()).isEqualTo(2);
        assertThat(a.visits()).isEqualTo(3);
        assertThat(a.lastSignIn()).isEqualTo(newYork("2026-11-18T15:00"));
        assertThat(report.total()).isEqualTo(Duration.ofMinutes(330));
        assertThat(report.studentsWithTime()).isEqualTo(2);
        assertThat(report.visits()).isEqualTo(4);
        assertThat(report.averagePerAttendingStudent()).isEqualTo(Duration.ofMinutes(165));
    }

    @Test
    void rowsAreSortedByLastNameAndIncludeActiveStudentsWithNoTime() {
        Student alan = createStudent("1003", "Alan", "Turing");
        entry(ada, "2026-11-16T15:00", "2026-11-16T17:00");

        ReportService.TeamTimeReport report = reports.teamTime(NOVEMBER_16_TO_20);

        assertThat(report.rows()).extracting(r -> r.student().getLastName())
                .containsExactly("Hopper", "Lovelace", "Turing");
        assertThat(rowFor(report, alan).total()).isZero();
        assertThat(report.studentsWithTime()).isEqualTo(1);
    }

    @Test
    void inactiveStudentsAppearOnlyIfTheyHaveTimeInTheRange() {
        Student former = createStudent("1004", "Former", "Member");
        Student leftEarlier = createStudent("1005", "Left", "Earlier");
        entry(former, "2026-11-17T15:00", "2026-11-17T16:00");
        former.setActive(false);
        students.save(former);
        leftEarlier.setActive(false);
        students.save(leftEarlier);

        ReportService.TeamTimeReport report = reports.teamTime(NOVEMBER_16_TO_20);

        assertThat(report.rows()).extracting(r -> r.student().getLastName()).contains("Member").doesNotContain("Earlier");
        assertThat(report.total()).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void onlyTimeInsideTheRangeCounts() {
        // 10 PM Nov 15 -> 2 AM Nov 16: only the 2 hours on Nov 16 are inside the range.
        entry(ada, "2026-11-15T22:00", "2026-11-16T02:00");
        // 11 PM Nov 20 -> 1 AM Nov 21: only the hour on Nov 20 counts.
        entry(ada, "2026-11-20T23:00", "2026-11-21T01:00");

        ReportService.StudentTotals a = rowFor(reports.teamTime(NOVEMBER_16_TO_20), ada);

        assertThat(a.total()).isEqualTo(Duration.ofHours(3));
        assertThat(a.daysPresent()).isEqualTo(2);
        assertThat(a.visits()).isEqualTo(2);
    }

    @Test
    void entriesNeedingReviewAreCounted() {
        setNow("2026-11-17T16:00");
        entries.save(new TimeEntry(ada, clock.instant()));
        setNow("2026-11-18T00:00:05");
        autoClose.closeEntriesFromPreviousDays();
        setNow("2026-11-25T12:00");

        ReportService.TeamTimeReport report = reports.teamTime(NOVEMBER_16_TO_20);

        assertThat(rowFor(report, ada).needsReview()).isEqualTo(1);
        assertThat(report.needsReview()).isEqualTo(1);
        assertThat(rowFor(report, ada).total()).isEqualTo(Duration.ofHours(8)); // 4 PM to midnight
    }

    @Test
    void anOpenEntryCountsUntilNow() {
        setNow("2026-11-20T17:30");
        entries.save(new TimeEntry(ada, newYork("2026-11-20T15:00")));

        assertThat(rowFor(reports.teamTime(NOVEMBER_16_TO_20), ada).total()).isEqualTo(Duration.ofMinutes(150));
    }

    @Test
    void dailyAttendanceCountsEachStudentOncePerDayAndListsEmptyDays() {
        entry(ada, "2026-11-16T15:00", "2026-11-16T16:00");
        entry(ada, "2026-11-16T17:00", "2026-11-16T18:00");
        entry(grace, "2026-11-16T15:30", "2026-11-16T17:30");
        entry(grace, "2026-11-19T15:00", "2026-11-19T16:00");

        ReportService.DailyReport report = reports.daily(NOVEMBER_16_TO_20);

        assertThat(report.days()).hasSize(5);
        assertThat(report.days().get(0).date()).isEqualTo("2026-11-16");
        assertThat(report.days().get(0).studentsPresent()).isEqualTo(2);
        assertThat(report.days().get(0).total()).isEqualTo(Duration.ofHours(4));
        assertThat(report.days().get(1).studentsPresent()).isZero();
        assertThat(report.days().get(3).studentsPresent()).isEqualTo(1);
        assertThat(report.total()).isEqualTo(Duration.ofHours(5));
        assertThat(report.busiestDayStudents()).isEqualTo(2);
    }

    @Test
    void dailyAttendanceSplitsALateSessionBetweenDays() {
        entry(ada, "2026-11-16T22:00", "2026-11-17T01:00");

        ReportService.DailyReport report = reports.daily(NOVEMBER_16_TO_20);

        assertThat(report.days().get(0).total()).isEqualTo(Duration.ofHours(2));
        assertThat(report.days().get(1).total()).isEqualTo(Duration.ofHours(1));
        assertThat(report.days().get(1).studentsPresent()).isEqualTo(1);
    }

    @Test
    void studentEntriesAreClippedToTheRange() {
        entry(ada, "2026-11-15T22:00", "2026-11-16T02:00");
        entry(ada, "2026-11-18T15:00", "2026-11-18T16:00");
        entry(grace, "2026-11-18T15:00", "2026-11-18T16:00");

        List<ReportService.EntryLine> lines = reports.studentEntries(ada.getId(), NOVEMBER_16_TO_20);

        assertThat(lines).hasSize(2);
        assertThat(lines.get(0).date()).isEqualTo("2026-11-15"); // the day it started
        assertThat(lines.get(0).counted()).isEqualTo(Duration.ofHours(2));
        assertThat(lines.get(1).counted()).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void unknownStudentIsReported() {
        assertThatThrownBy(() -> reports.studentEntries(999_999L, NOVEMBER_16_TO_20)).isInstanceOf(ReportException.class);
    }
}
