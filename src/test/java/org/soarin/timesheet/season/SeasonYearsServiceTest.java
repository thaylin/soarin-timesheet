package org.soarin.timesheet.season;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentDetails;
import org.soarin.timesheet.student.StudentService;
import org.soarin.timesheet.student.YearsOfServiceService;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Years of service frozen per season (issue #48, {@link SeasonYearsService}) - the rule that keeps
 * a season's results stable after "Advance years of service" is pressed.
 */
class SeasonYearsServiceTest extends IntegrationTest {

    @Autowired
    private SeasonYearsService years;

    @Autowired
    private YearsOfServiceService advance;

    @Autowired
    private StudentService studentService;

    private Integer yearsIn(Season season, Student student) {
        return years.yearsFor(season, students.findById(student.getId()).orElseThrow());
    }

    @Test
    void advancingLaterDoesNotChangeASeasonThatWasFrozen() {
        setNow("2026-06-01T12:00");
        Student ada = createStudent("1", "Ada", "Lovelace", 1);
        Season off = createSeason("2026 Off", SeasonType.OFF_SEASON, "2026-05-01", "2026-12-31", 1, 20, 2, 40);
        // Creating a season that is already under way records everyone straight away.
        assertThat(yearsIn(off, ada)).isEqualTo(1);

        setNow("2027-01-05T12:00");                    // the off-season is over
        advance.advance(null, "chris");                // Ada is now in year 2...
        assertThat(students.findById(ada.getId()).orElseThrow().getYearsOfService()).isEqualTo(2);
        // ...but the off-season still judges her as year 1 (20 h, not 40 h).
        assertThat(yearsIn(off, ada)).isEqualTo(1);
        assertThat(seasonService.requirementReport(off.getId()).rows().get(0).required()).hasHours(20);
    }

    @Test
    void studentsAddedDuringASeasonAreFrozenWhenAdded() {
        setNow("2026-06-01T12:00");
        Season off = createSeason("2026 Off", SeasonType.OFF_SEASON, "2026-05-01", "2026-12-31", 1, 20);
        // Through StudentService, like the Add student page: announces StudentAddedEvent.
        Student newbie = studentService.create(new StudentDetails("9", "New", "Member", 1, null), "chris");
        assertThat(students.findById(newbie.getId()).orElseThrow().getYearsOfService()).isEqualTo(1);

        // Advance pressed the same day (by mistake - it should be pressed before adding members):
        advance.advance(null, "chris");
        assertThat(yearsIn(off, newbie)).isEqualTo(1);
    }

    @Test
    void notSetIsFilledInOnceTheStudentsYearsAreSet() {
        setNow("2026-06-01T12:00");
        Student ada = createStudent("1", "Ada", "Lovelace", null);   // like straight after the v2.0.0 update
        Season off = createSeason("2026 Off", SeasonType.OFF_SEASON, "2026-05-01", "2026-12-31", 1, 20);
        assertThat(yearsIn(off, ada)).isNull();

        Student loaded = students.findById(ada.getId()).orElseThrow();
        loaded.setYearsOfService(3);
        students.save(loaded);
        years.freezeActiveSeason();                    // e.g. the nightly run

        setNow("2027-01-05T12:00");
        advance.advance(null, "chris");                // now 4
        assertThat(yearsIn(off, ada)).isEqualTo(3);
    }

    @Test
    void seasonsThatAreNotActiveAreNotFrozenAndUseTodaysNumber() {
        setNow("2026-06-01T12:00");
        Student ada = createStudent("1", "Ada", "Lovelace", 2);
        Season past = createSeason("2025 Off", SeasonType.OFF_SEASON, "2025-05-01", "2025-12-31", 1, 20);
        assertThat(years.frozenRows(past)).isEmpty();
        assertThat(yearsIn(past, ada)).isEqualTo(2);
    }

    @Test
    void anExplicitNotSetCorrectionSticksOverAnAutomaticNotSet() {
        setNow("2026-06-01T12:00");
        Student ada = createStudent("1", "Ada", "Lovelace", null);       // frozen as an automatic "Not set"
        Season off = createSeason("2026 Off", SeasonType.OFF_SEASON, "2026-05-01", "2026-12-31", 1, 20);

        setNow("2027-01-05T12:00");                    // season over: nothing is filled in any more
        Student loaded = students.findById(ada.getId()).orElseThrow();
        loaded.setYearsOfService(3);
        students.save(loaded);
        assertThat(yearsIn(off, ada)).isEqualTo(3);    // the automatic "Not set" falls back to today's number

        // The admin says: for that season it really was "Not set".
        Map<Long, Integer> wanted = new HashMap<>();
        wanted.put(ada.getId(), null);
        assertThat(years.correct(off, wanted, "chris")).isEqualTo(1);
        assertThat(yearsIn(off, ada)).isNull();
        assertThat(years.frozenRows(off).get(ada.getId()).getCorrectedBy()).isEqualTo("chris");

        // Saving the page again with the same values changes nothing.
        assertThat(years.correct(off, wanted, "chris")).isZero();
    }

    @Test
    void adminsCanCorrectASeasonsNumbers() {
        setNow("2026-06-01T12:00");
        Student ada = createStudent("1", "Ada", "Lovelace", 2);
        Student bob = createStudent("2", "Bob", "Example", 1);
        Season past = createSeason("2025 Off", SeasonType.OFF_SEASON, "2025-05-01", "2025-12-31", 1, 20);

        Map<Long, Integer> wanted = new HashMap<>();
        wanted.put(ada.getId(), 1);       // she was in year 1 last year
        wanted.put(bob.getId(), 1);       // unchanged - no row needed
        assertThat(years.correct(past, wanted, "chris")).isEqualTo(1);

        assertThat(yearsIn(past, ada)).isEqualTo(1);
        assertThat(years.frozenRows(past).get(ada.getId()).getCorrectedBy()).isEqualTo("chris");
        assertThat(years.frozenRows(past)).doesNotContainKey(bob.getId());
    }
}
