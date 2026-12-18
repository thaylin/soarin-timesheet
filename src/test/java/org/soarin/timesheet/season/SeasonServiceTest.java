package org.soarin.timesheet.season;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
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
 * Integration tests for {@link SeasonService} (issue #48): the seasons list and its rules,
 * requirements by years of service, the required shop time report's statuses and pace, and the
 * kiosk progress line.
 *
 * <p>The main season here is 10 days long, Jan 1-10 2026, with "year 1: 4 h; year 2 and up: 10 h",
 * and "today" is Jan 5 - exactly half way (5 of 10 days), so someone needing 10 h is "on track" from 5 h.
 */
class SeasonServiceTest extends IntegrationTest {

    @Autowired
    private SeasonService season;

    private Season test;

    @BeforeEach
    void setUp() {
        setNow("2026-01-05T20:00");
        test = createSeason("Test Season", SeasonType.OFF_SEASON, "2026-01-01", "2026-01-10", 1, 4, 2, 10);
    }

    /** Adds a completed visit of {@code hours} hours starting at 3 PM on {@code day}. */
    private void visit(Student s, String day, int hours) {
        entries.save(TimeEntry.manual(s, newYork(day + "T15:00"), newYork(day + "T15:00").plusSeconds(hours * 3600L)));
    }

    private Map<String, SeasonService.RequirementRow> rowsByLastName() {
        return season.requirementReport(null).rows().stream()
                .collect(Collectors.toMap(r -> r.student().getLastName(), Function.identity()));
    }

    private static LocalDate d(String iso) {
        return LocalDate.parse(iso);
    }

    // ---- the seasons list ----------------------------------------------------------------------

    @Test
    void seasonsAreValidated() {
        assertThatThrownBy(() -> season.create("x", SeasonType.OFF_SEASON, null, d("2026-02-01"), "c"))
                .isInstanceOf(SeasonException.class);
        assertThatThrownBy(() -> season.create("x", SeasonType.OFF_SEASON, d("2026-03-01"), d("2026-02-01"), "c"))
                .isInstanceOf(SeasonException.class).hasMessageContaining("on or after");
        assertThatThrownBy(() -> season.create("x", SeasonType.OFF_SEASON, d("2026-02-01"), d("2027-02-03"), "c"))
                .isInstanceOf(SeasonException.class).hasMessageContaining("366");
        assertThatThrownBy(() -> season.create(" ", SeasonType.OFF_SEASON, d("2026-02-01"), d("2026-02-03"), "c"))
                .isInstanceOf(SeasonException.class).hasMessageContaining("name");
        assertThatThrownBy(() -> season.create("x", null, d("2026-02-01"), d("2026-02-03"), "c"))
                .isInstanceOf(SeasonException.class).hasMessageContaining("type");
    }

    @Test
    void seasonsMayNotOverlapButGapsAreFine() {
        assertThatThrownBy(() -> season.create("Overlap", SeasonType.COMPETITION, d("2026-01-10"), d("2026-02-10"), "c"))
                .isInstanceOf(SeasonException.class).hasMessageContaining("overlap \"Test Season\"");
        Season next = season.create("Later", SeasonType.COMPETITION, d("2026-01-20"), d("2026-04-30"), "c");
        // Editing a season may keep its own dates (it doesn't "overlap itself")...
        season.update(next.getId(), "Later", SeasonType.COMPETITION, d("2026-01-15"), d("2026-04-30"), "c");
        // ...but can't be moved onto another one.
        assertThatThrownBy(() -> season.update(next.getId(), "Later", SeasonType.COMPETITION, d("2026-01-09"),
                d("2026-04-30"), "c")).isInstanceOf(SeasonException.class);
        assertThat(season.all()).extracting(Season::getName).containsExactly("Later", "Test Season"); // newest first
    }

    @Test
    void theActiveSeasonIsTheOneContainingToday() {
        assertThat(season.active()).map(Season::getId).contains(test.getId());
        setNow("2026-01-15T12:00"); // in the gap after it
        assertThat(season.active()).isEmpty();
        assertThatThrownBy(() -> season.requirementReport(null)).isInstanceOf(SeasonException.class)
                .hasMessageContaining("No season is active right now");
        // A past season can still be viewed by picking it.
        assertThat(season.requirementReport(test.getId()).season().getId()).isEqualTo(test.getId());
    }

    @Test
    void hoursRulesAreValidatedAndSorted() {
        Season s = season.setRules(test.getId(), List.of(
                new SeasonService.HourRuleInput("3", "60"),
                new SeasonService.HourRuleInput("", ""),               // blank rows are skipped
                new SeasonService.HourRuleInput("1", "7.5")), "c");
        assertThat(s.getRules()).extracting(HourRule::getFromYear).containsExactly(1, 3);
        assertThat(s.getRules().get(0).getRequiredMinutes()).isEqualTo(450);
        assertThat(s.rulesSummary()).isEqualTo("Years 1-2: 7.5 h; year 3 and up: 60 h");

        assertThatThrownBy(() -> season.setRules(test.getId(), List.of(new SeasonService.HourRuleInput("13", "5")), "c"))
                .isInstanceOf(SeasonException.class).hasMessageContaining("1 to 12");
        assertThatThrownBy(() -> season.setRules(test.getId(), List.of(new SeasonService.HourRuleInput("1", "lots")), "c"))
                .isInstanceOf(SeasonException.class).hasMessageContaining("number");
        assertThatThrownBy(() -> season.setRules(test.getId(), List.of(new SeasonService.HourRuleInput("1", "1000.5")), "c"))
                .isInstanceOf(SeasonException.class);
        assertThatThrownBy(() -> season.setRules(test.getId(), List.of(
                new SeasonService.HourRuleInput("1", "5"), new SeasonService.HourRuleInput("1", "6")), "c"))
                .isInstanceOf(SeasonException.class).hasMessageContaining("twice");
    }

    @Test
    void copyHoursFromTheLastSeasonOfTheSameType() {
        Season comp = createSeason("2026 Comp", SeasonType.COMPETITION, "2026-01-11", "2026-04-30", 1, 30);
        Season nextOff = createSeason("2026 Off", SeasonType.OFF_SEASON, "2026-05-01", "2026-12-31");

        Season source = season.copyRulesFromLastOfSameType(nextOff.getId(), "c");

        assertThat(source.getId()).isEqualTo(test.getId());   // the off-season before it, not the competition one
        assertThat(season.get(nextOff.getId()).rulesSummary()).isEqualTo("Year 1: 4 h; year 2 and up: 10 h");
        // No other competition season to copy from:
        assertThatThrownBy(() -> season.copyRulesFromLastOfSameType(comp.getId(), "c"))
                .isInstanceOf(SeasonException.class).hasMessageContaining("no other competition");
    }

    // ---- requirement by years of service --------------------------------------------------------

    @Test
    void requirementComesFromYearsOfServiceNotGroups() {
        StudentGroup build = createGroup("Build");
        Student rookie = createStudent("1", "Rae", "Rookie", 1);
        Student veteran = createStudent("2", "Vic", "Veteran", 5);
        putInGroups(rookie, build);

        Map<String, SeasonService.RequirementRow> rows = rowsByLastName();
        assertThat(rows.get("Rookie").required()).isEqualTo(Duration.ofHours(4));
        assertThat(rows.get("Rookie").groupNames()).containsExactly("Build");     // groups are still shown
        assertThat(rows.get("Veteran").required()).isEqualTo(Duration.ofHours(10)); // "2 and up" covers year 5
        assertThat(rows.get("Veteran").yearsOfService()).isEqualTo(5);
    }

    @Test
    void yearsNotSetIsItsOwnStatusAndASeasonWithoutRulesHasNoRequirement() {
        createStudent("1", "Nora", "NotSet", null);
        assertThat(rowsByLastName().get("NotSet").status()).isEqualTo(SeasonService.Status.YEARS_NOT_SET);
        assertThat(season.requirementReport(null).yearsNotSetCount()).isEqualTo(1);

        season.setRules(test.getId(), List.of(), "c");
        assertThat(rowsByLastName().get("NotSet").status()).isEqualTo(SeasonService.Status.NO_REQUIREMENT);
    }

    @Test
    void aStudentBelowTheLowestRuleHasNoRequirement() {
        season.setRules(test.getId(), List.of(new SeasonService.HourRuleInput("2", "10")), "c");
        createStudent("1", "Rae", "Rookie", 1);
        assertThat(rowsByLastName().get("Rookie").status()).isEqualTo(SeasonService.Status.NO_REQUIREMENT);
    }

    // ---- report statuses ---------------------------------------------------------------------

    @Test
    void statusesAgainstAnEvenPace() {
        Student met = createStudent("1", "Mia", "Met", 2);
        Student onTrack = createStudent("2", "Otto", "OnTrack", 2);
        Student behind = createStudent("3", "Bea", "Behind", 2);
        visit(met, "2026-01-02", 6);
        visit(met, "2026-01-03", 5);
        visit(onTrack, "2026-01-02", 6);
        visit(behind, "2026-01-02", 2);

        Map<String, SeasonService.RequirementRow> rows = rowsByLastName();

        assertThat(rows.get("Met").status()).isEqualTo(SeasonService.Status.MET);
        assertThat(rows.get("Met").remaining()).isZero();
        assertThat(rows.get("OnTrack").status()).isEqualTo(SeasonService.Status.ON_TRACK);
        assertThat(rows.get("OnTrack").expectedByNow()).isEqualTo(Duration.ofHours(5)); // half of 10 h
        assertThat(rows.get("OnTrack").remaining()).isEqualTo(Duration.ofHours(4));
        assertThat(rows.get("Behind").status()).isEqualTo(SeasonService.Status.BEHIND);
    }

    @Test
    void onlyTimeInsideTheSeasonCounts() {
        Student ada = createStudent("1", "Ada", "Lovelace", 2);
        visit(ada, "2025-12-30", 8); // before the season
        visit(ada, "2026-01-03", 2);

        assertThat(rowsByLastName().get("Lovelace").done()).isEqualTo(Duration.ofHours(2));
    }

    @Test
    void beforeTheSeasonStartsNobodyIsBehind() {
        Season next = createSeason("Next", SeasonType.COMPETITION, "2026-02-01", "2026-03-01", 1, 10);
        createStudent("1", "Ada", "Lovelace", 1);

        SeasonService.RequirementRow row = season.requirementReport(next.getId()).rows().get(0);
        assertThat(row.status()).isEqualTo(SeasonService.Status.NOT_STARTED);
        assertThat(row.done()).isZero();
    }

    @Test
    void afterTheSeasonEndsTimeIsCountedUpToTheEnd() {
        Student ada = createStudent("1", "Ada", "Lovelace", 2);
        visit(ada, "2026-01-09", 3);
        visit(ada, "2026-01-12", 5); // after the season
        setNow("2026-01-20T12:00");

        SeasonService.RequirementReport report = season.requirementReport(test.getId());
        assertThat(report.active()).isFalse();
        assertThat(report.asOf()).isEqualTo("2026-01-10");
        SeasonService.RequirementRow row = report.rows().get(0);
        assertThat(row.done()).isEqualTo(Duration.ofHours(3));
        assertThat(row.expectedByNow()).isEqualTo(Duration.ofHours(10)); // the whole season has passed
        assertThat(row.status()).isEqualTo(SeasonService.Status.BEHIND);
    }

    @Test
    void inactiveStudentsAreLeftOut() {
        Student ada = createStudent("1", "Ada", "Lovelace", 1);
        Student gone = students.findById(createStudent("2", "Gone", "Away", 1).getId()).orElseThrow();
        gone.setActive(false);
        students.save(gone);

        assertThat(season.requirementReport(null).rows()).extracting(r -> r.student().getId()).containsExactly(ada.getId());
    }

    // ---- kiosk progress ----------------------------------------------------------------------

    @Test
    void kioskProgressIsOffByDefault() {
        Student ada = createStudent("1", "Ada", "Lovelace", 2);
        assertThat(kioskProgress(ada)).isEmpty();
    }

    @Test
    void kioskProgressWhenTurnedOn() {
        season.setKioskShowsSeasonProgress(true, "chris");
        Student ada = createStudent("1", "Ada", "Lovelace", 2);
        visit(ada, "2026-01-02", 3);

        SeasonService.SeasonProgress progress = kioskProgress(ada).orElseThrow();
        assertThat(progress.seasonName()).isEqualTo("Test Season");
        assertThat(progress.done()).isEqualTo(Duration.ofHours(3));
        assertThat(progress.required()).isEqualTo(Duration.ofHours(10));
        assertThat(progress.remaining()).isEqualTo(Duration.ofHours(7));
        assertThat(progress.met()).isFalse();
    }

    @Test
    void kioskProgressIsHiddenWithoutARequirementOrOutsideASeason() {
        season.setKioskShowsSeasonProgress(true, "chris");
        Student notSet = createStudent("1", "Nell", "NotSet", null);
        assertThat(kioskProgress(notSet)).isEmpty();   // never says "years of service not set" at the kiosk

        Student ada = createStudent("2", "Ada", "Lovelace", 2);
        setNow("2026-01-20T12:00"); // no season is active
        assertThat(kioskProgress(ada)).isEmpty();
    }

    private java.util.Optional<SeasonService.SeasonProgress> kioskProgress(Student s) {
        return season.kioskProgressFor(students.findWithGroupsById(s.getId()).orElseThrow());
    }
}
