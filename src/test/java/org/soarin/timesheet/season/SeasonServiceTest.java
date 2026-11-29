package org.soarin.timesheet.season;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.groups.StudentGroup;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.soarin.timesheet.timelog.TimeEntry;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Integration tests for {@link SeasonService}: settings, requirements (highest group wins),
 * the required shop time report's statuses and pace, and the kiosk progress line.
 *
 * <p>The season used here is 10 days long, Jan 1-10 2026, and "today" is Jan 5 - exactly half way
 * (5 of 10 days), so someone with a 10 h requirement is "on track" from 5 h.
 */
class SeasonServiceTest extends IntegrationTest {

    @Autowired
    private SeasonService season;

    private StudentGroup build;     // 10 h
    private StudentGroup outreach;  // 4 h

    @BeforeEach
    void setUp() {
        season.updateSeason("Test Season", LocalDate.parse("2026-01-01"), LocalDate.parse("2026-01-10"), "chris");
        setNow("2026-01-05T20:00");
        build = createGroup("Build", 10);
        outreach = createGroup("Outreach", 4);
    }

    /** Adds a completed visit of {@code hours} hours starting at 3 PM on {@code day}. */
    private void visit(Student s, String day, int hours) {
        entries.save(TimeEntry.manual(s, newYork(day + "T15:00"), newYork(day + "T15:00").plusSeconds(hours * 3600L)));
    }

    private Map<String, SeasonService.RequirementRow> rowsByLastName() {
        return season.requirementReport().rows().stream()
                .collect(Collectors.toMap(r -> r.student().getLastName(), Function.identity()));
    }

    // ---- settings ---------------------------------------------------------------------------

    @Test
    void seasonDatesAreValidated() {
        assertThatThrownBy(() -> season.updateSeason("x", null, LocalDate.parse("2026-02-01"), "c"))
                .isInstanceOf(SeasonException.class);
        assertThatThrownBy(() -> season.updateSeason("x", LocalDate.parse("2026-02-01"), LocalDate.parse("2026-01-01"), "c"))
                .isInstanceOf(SeasonException.class).hasMessageContaining("on or after");
        assertThatThrownBy(() -> season.updateSeason("x", LocalDate.parse("2026-01-01"), LocalDate.parse("2027-01-03"), "c"))
                .isInstanceOf(SeasonException.class).hasMessageContaining("366");
    }

    @Test
    void reportNeedsASeason() {
        jdbcResetSeason();
        assertThatThrownBy(() -> season.requirementReport()).isInstanceOf(SeasonException.class)
                .hasMessageContaining("Settings");
    }

    // ---- requirement = highest group --------------------------------------------------------

    @Test
    void requirementIsTheHighestOfTheStudentsGroups() {
        Student ada = createStudent("1", "Ada", "Lovelace");
        putInGroups(ada, build, outreach);

        assertThat(rowsByLastName().get("Lovelace").required()).isEqualTo(Duration.ofHours(10));
        assertThat(rowsByLastName().get("Lovelace").groupNames()).containsExactly("Build", "Outreach");
    }

    // ---- report statuses ---------------------------------------------------------------------

    @Test
    void statusesAgainstAnEvenPace() {
        Student met = createStudent("1", "Mia", "Met");
        Student onTrack = createStudent("2", "Otto", "OnTrack");
        Student behind = createStudent("3", "Bea", "Behind");
        Student noGroup = createStudent("4", "Nell", "NoGroup");
        putInGroups(met, build);
        putInGroups(onTrack, build);
        putInGroups(behind, build);
        visit(met, "2026-01-02", 6);
        visit(met, "2026-01-03", 5);
        visit(onTrack, "2026-01-02", 6);
        visit(behind, "2026-01-02", 2);
        visit(noGroup, "2026-01-02", 3);

        Map<String, SeasonService.RequirementRow> rows = rowsByLastName();

        assertThat(rows.get("Met").status()).isEqualTo(SeasonService.Status.MET);
        assertThat(rows.get("Met").remaining()).isZero();
        assertThat(rows.get("OnTrack").status()).isEqualTo(SeasonService.Status.ON_TRACK);
        assertThat(rows.get("OnTrack").expectedByNow()).isEqualTo(Duration.ofHours(5)); // half of 10 h
        assertThat(rows.get("OnTrack").remaining()).isEqualTo(Duration.ofHours(4));
        assertThat(rows.get("Behind").status()).isEqualTo(SeasonService.Status.BEHIND);
        assertThat(rows.get("NoGroup").status()).isEqualTo(SeasonService.Status.NO_REQUIREMENT);
        assertThat(rows.get("NoGroup").done()).isEqualTo(Duration.ofHours(3));
    }

    @Test
    void onlyTimeInsideTheSeasonCounts() {
        Student ada = createStudent("1", "Ada", "Lovelace");
        putInGroups(ada, build);
        visit(ada, "2025-12-30", 8); // before the season
        visit(ada, "2026-01-03", 2);

        assertThat(rowsByLastName().get("Lovelace").done()).isEqualTo(Duration.ofHours(2));
    }

    @Test
    void beforeTheSeasonStartsNobodyIsBehind() {
        season.updateSeason("Next", LocalDate.parse("2026-02-01"), LocalDate.parse("2026-03-01"), "chris");
        Student ada = createStudent("1", "Ada", "Lovelace");
        putInGroups(ada, build);

        SeasonService.RequirementRow row = rowsByLastName().get("Lovelace");
        assertThat(row.status()).isEqualTo(SeasonService.Status.NOT_STARTED);
        assertThat(row.done()).isZero();
    }

    @Test
    void afterTheSeasonEndsTimeIsCountedUpToTheEnd() {
        Student ada = createStudent("1", "Ada", "Lovelace");
        putInGroups(ada, build);
        visit(ada, "2026-01-09", 3);
        visit(ada, "2026-01-12", 5); // after the season
        setNow("2026-01-20T12:00");

        SeasonService.RequirementReport report = season.requirementReport();
        assertThat(report.asOf()).isEqualTo("2026-01-10");
        SeasonService.RequirementRow row = report.rows().get(0);
        assertThat(row.done()).isEqualTo(Duration.ofHours(3));
        assertThat(row.expectedByNow()).isEqualTo(Duration.ofHours(10)); // the whole season has passed
        assertThat(row.status()).isEqualTo(SeasonService.Status.BEHIND);
    }

    @Test
    void inactiveStudentsAreLeftOut() {
        Student ada = createStudent("1", "Ada", "Lovelace");
        Student gone = students.findById(createStudent("2", "Gone", "Away").getId()).orElseThrow();
        gone.setActive(false);
        students.save(gone);

        assertThat(season.requirementReport().rows()).extracting(r -> r.student().getId()).containsExactly(ada.getId());
    }

    // ---- kiosk progress ----------------------------------------------------------------------

    @Test
    void kioskProgressIsOffByDefault() {
        Student ada = createStudent("1", "Ada", "Lovelace");
        putInGroups(ada, build);
        assertThat(kioskProgress(ada)).isEmpty();
    }

    @Test
    void kioskProgressWhenTurnedOn() {
        season.setKioskShowsSeasonProgress(true, "chris");
        Student ada = createStudent("1", "Ada", "Lovelace");
        putInGroups(ada, build);
        visit(ada, "2026-01-02", 3);

        SeasonService.SeasonProgress progress = kioskProgress(ada).orElseThrow();
        assertThat(progress.seasonName()).isEqualTo("Test Season");
        assertThat(progress.done()).isEqualTo(Duration.ofHours(3));
        assertThat(progress.required()).isEqualTo(Duration.ofHours(10));
        assertThat(progress.remaining()).isEqualTo(Duration.ofHours(7));
        assertThat(progress.met()).isFalse();
    }

    @Test
    void kioskProgressIsHiddenWithoutARequirementOrOutsideTheSeason() {
        season.setKioskShowsSeasonProgress(true, "chris");
        Student noGroup = createStudent("1", "Nell", "NoGroup");
        assertThat(kioskProgress(noGroup)).isEmpty();

        Student ada = createStudent("2", "Ada", "Lovelace");
        putInGroups(ada, build);
        setNow("2026-01-20T12:00"); // season is over
        assertThat(kioskProgress(ada)).isEmpty();
    }

    private java.util.Optional<SeasonService.SeasonProgress> kioskProgress(Student s) {
        return season.kioskProgressFor(students.findWithGroupsById(s.getId()).orElseThrow());
    }

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private void jdbcResetSeason() {
        jdbc.execute("UPDATE shop_settings SET season_start = NULL, season_end = NULL");
    }
}
