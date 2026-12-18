package org.soarin.timesheet.qualification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.qualification.QualificationService.Choice;
import org.soarin.timesheet.qualification.QualificationService.Row;
import org.soarin.timesheet.qualification.QualificationService.Status;
import org.soarin.timesheet.season.Season;
import org.soarin.timesheet.season.SeasonException;
import org.soarin.timesheet.season.SeasonType;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.YearsOfServiceService;
import org.soarin.timesheet.support.IntegrationTest;
import org.soarin.timesheet.timelog.TimeEntry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The competition qualification rules (issue #49, {@link QualificationService}).
 *
 * <p>The usual story in these tests: the 2026 off-season runs May 1 - Dec 15 and asks 20 h of
 * first-years and 40 h from year 2 up; the 2027 competition season starts Jan 5. All names are
 * made up (FERPA: never real students in a public repository).
 */
class QualificationServiceTest extends IntegrationTest {

    @Autowired
    private QualificationService qualification;

    @Autowired
    private YearsOfServiceService advance;

    @Autowired
    private JdbcTemplate jdbc;

    private Student ada;      // year 1, will do 20 h -> qualified
    private Student grace;    // year 2, will do 20 h of 40 -> in progress, then not qualified
    private Student alan;     // years of service not set

    @BeforeEach
    void team() {
        setNow("2026-06-01T12:00");
        ada = joined(createStudent("1001", "Ada", "Lovelace", 1), "2026-03-01T12:00");
        grace = joined(createStudent("1002", "Grace", "Hopper", 2), "2026-03-01T12:00");
        alan = joined(createStudent("1003", "Alan", "Turing", null), "2026-03-01T12:00");
    }

    /**
     * Sets when the student was added. Needed because {@code Student.onCreate} stamps the real time
     * (not the test clock), and "new member" depends on it.
     */
    private Student joined(Student s, String newYorkTime) {
        jdbc.update("UPDATE student SET created_at = ? WHERE id = ?", Timestamp.from(newYork(newYorkTime)), s.getId());
        return students.findById(s.getId()).orElseThrow();
    }

    /** {@code hours} hours of shop time, in 5-hour visits on consecutive days from {@code firstDay}. */
    private void work(Student s, String firstDay, int hours) {
        java.time.LocalDate day = java.time.LocalDate.parse(firstDay);
        for (int left = hours; left > 0; left -= 5, day = day.plusDays(1)) {
            java.time.Instant in = newYork(day + "T15:00");
            entries.save(TimeEntry.manual(s, in, in.plusSeconds(Math.min(5, left) * 3600L)));
        }
    }

    private Season offSeason() {
        return createSeason("2026 Off-season", SeasonType.OFF_SEASON, "2026-05-01", "2026-12-15", 1, 20, 2, 40);
    }

    private Season competition() {
        return createSeason("2027 Competition", SeasonType.COMPETITION, "2027-01-05", "2027-04-30");
    }

    private Map<String, Row> rowsByFirstName(QualificationService.Report report) {
        return report.rows().stream().collect(Collectors.toMap(r -> r.student().getFirstName(), Function.identity()));
    }

    @Test
    void duringTheOffSeasonUnfinishedHoursAreInProgress() {
        offSeason();
        Season comp = competition();
        work(ada, "2026-05-10", 20);
        work(grace, "2026-05-10", 20);
        setNow("2026-06-10T12:00");

        QualificationService.Report report = qualification.report(null);   // default: the next competition season
        assertThat(report.competition().getId()).isEqualTo(comp.getId());
        assertThat(report.offSeasonRunning()).isTrue();
        Map<String, Row> rows = rowsByFirstName(report);
        assertThat(rows.get("Ada").shown()).isEqualTo(Status.QUALIFIED);
        assertThat(rows.get("Grace").shown()).isEqualTo(Status.IN_PROGRESS);
        assertThat(rows.get("Grace").stillNeeded()).hasHours(20);
        assertThat(rows.get("Alan").shown()).isEqualTo(Status.YEARS_NOT_SET);
    }

    @Test
    void afterTheOffSeasonUnfinishedHoursAreNotQualifiedAndLateJoinersAreNewMembers() {
        offSeason();
        competition();
        work(ada, "2026-05-10", 20);
        work(grace, "2026-05-10", 20);
        Student newbie = joined(createStudent("1004", "Hedy", "Lamarr", 1), "2026-12-20T12:00");
        // Joined on the off-season's last day: still had the chance, so judged on hours.
        Student lastDay = joined(createStudent("1005", "Katherine", "Johnson", 1), "2026-12-15T18:00");

        setNow("2027-01-02T12:00");
        Map<String, Row> rows = rowsByFirstName(qualification.report(null));
        assertThat(rows.get("Ada").shown()).isEqualTo(Status.QUALIFIED);
        assertThat(rows.get("Grace").shown()).isEqualTo(Status.NOT_QUALIFIED);
        assertThat(rows.get("Hedy").shown()).isEqualTo(Status.NEW_MEMBER);
        assertThat(rows.get("Hedy").newMember()).isTrue();
        assertThat(rows.get("Katherine").shown()).isEqualTo(Status.NOT_QUALIFIED);
        assertThat(newbie.getId()).isNotEqualTo(lastDay.getId());
    }

    @Test
    void advancingYearsOfServiceAfterTheOffSeasonDoesNotChangeTheResult() {
        offSeason();                 // created while running: everyone's years are frozen now
        competition();
        work(ada, "2026-05-10", 20);  // enough for year 1, not for year 2

        setNow("2027-01-02T12:00");
        advance.advance(null, "chris");   // Ada is now in year 2...
        Row row = rowsByFirstName(qualification.report(null)).get("Ada");
        assertThat(row.yearsOfService()).isEqualTo(1);      // ...but judged as year 1
        assertThat(row.shown()).isEqualTo(Status.QUALIFIED);
    }

    @Test
    void pairsWithTheMostRecentOffSeasonEndingBeforeTheCompetitionStarts() {
        Season older = createSeason("2025 Off-season", SeasonType.OFF_SEASON, "2025-05-01", "2025-12-15", 1, 5);
        Season comp2026 = createSeason("2026 Competition", SeasonType.COMPETITION, "2026-01-05", "2026-04-30");
        Season newer = offSeason();
        // A "Not set" season in the gap is ignored.
        createSeason("Winter break", SeasonType.NOT_SET, "2026-12-16", "2027-01-04");
        Season comp2027 = competition();

        assertThat(qualification.pairedOffSeason(comp2027)).map(Season::getId).contains(newer.getId());
        assertThat(qualification.pairedOffSeason(comp2026)).map(Season::getId).contains(older.getId());
        assertThat(qualification.report(comp2026.getId()).offSeason().getId()).isEqualTo(older.getId());
    }

    @Test
    void withoutAnOffSeasonThereIsNothingToCheck() {
        Season comp = competition();
        QualificationService.Report report = qualification.report(comp.getId());
        assertThat(report.offSeason()).isNull();
        assertThat(report.rows()).extracting(Row::shown).containsOnly(Status.NO_OFF_SEASON);
    }

    @Test
    void anOffSeasonWithNoHoursForTheirYearCountsAsQualified() {
        createSeason("2026 Off-season", SeasonType.OFF_SEASON, "2026-05-01", "2026-12-15", 2, 40);   // nothing for year 1
        competition();
        setNow("2027-01-02T12:00");
        assertThat(rowsByFirstName(qualification.report(null)).get("Ada").shown()).isEqualTo(Status.QUALIFIED);
    }

    @Test
    void anAdminDecisionReplacesTheResultAndRecordsWhoAndWhen() {
        offSeason();
        Season comp = competition();
        Student newbie = joined(createStudent("1004", "Hedy", "Lamarr", 1), "2026-12-20T12:00");
        setNow("2027-01-02T12:00");

        qualification.decide(comp.getId(), newbie.getId(), Choice.MAY_COMPETE_JOINED_LATE, "chris");
        qualification.decide(comp.getId(), ada.getId(), Choice.NOT_ELIGIBLE, "chris");
        Map<String, Row> rows = rowsByFirstName(qualification.report(comp.getId()));

        Row hedy = rows.get("Hedy");
        assertThat(hedy.shown()).isEqualTo(Status.QUALIFIED);
        assertThat(hedy.calculated()).isEqualTo(Status.NEW_MEMBER);     // still visible for the record
        assertThat(hedy.choice()).isEqualTo(Choice.MAY_COMPETE_JOINED_LATE);
        assertThat(hedy.decision().getReason()).isEqualTo(CompeteReason.JOINED_DURING_COMPETITION);
        assertThat(hedy.decision().getDecidedBy()).isEqualTo("chris");
        assertThat(hedy.decision().getDecidedAt()).isEqualTo(newYork("2027-01-02T12:00"));
        assertThat(rows.get("Ada").shown()).isEqualTo(Status.NOT_QUALIFIED);

        // Changing it updates the same record; clearing it goes back to the hours.
        setNow("2027-01-03T09:00");
        qualification.decide(comp.getId(), newbie.getId(), Choice.MAY_COMPETE_ADMIN, "dana");
        Row changed = rowsByFirstName(qualification.report(comp.getId())).get("Hedy");
        assertThat(changed.decision().getDecidedBy()).isEqualTo("dana");
        assertThat(changed.decision().getReason()).isEqualTo(CompeteReason.ADMIN_DECISION);

        qualification.decide(comp.getId(), newbie.getId(), null, "dana");
        assertThat(rowsByFirstName(qualification.report(comp.getId())).get("Hedy").shown()).isEqualTo(Status.NEW_MEMBER);
    }

    @Test
    void decisionsOnlyApplyToCompetitionSeasons() {
        Season off = offSeason();
        assertThatThrownBy(() -> qualification.decide(off.getId(), ada.getId(), Choice.MAY_COMPETE_ADMIN, "chris"))
                .isInstanceOf(SeasonException.class)
                .hasMessageContaining("isn't a Competition season");
        assertThatThrownBy(() -> qualification.report(off.getId())).isInstanceOf(SeasonException.class);
    }

    @Test
    void withoutACompetitionSeasonTheReportSaysWhatToDo() {
        offSeason();
        assertThatThrownBy(() -> qualification.report(null))
                .isInstanceOf(SeasonException.class)
                .hasMessageContaining("Add a Competition season first");
    }
}
