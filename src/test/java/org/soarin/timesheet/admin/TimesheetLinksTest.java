package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.student.Student;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Unit tests for {@link TimesheetLinks}: where a name in a report links to (GitHub issue #32).
 * Plain JUnit - the helper has no dependencies.
 */
class TimesheetLinksTest {

    private final TimesheetLinks links = new TimesheetLinks();

    /** A student that was never saved, with its database id set by hand. */
    private static Student studentWithId(long id) {
        Student s = new Student("T-1", "Test", "Person");
        // The id is normally set by the database; ReflectionTestUtils sets the private field directly.
        ReflectionTestUtils.setField(s, "id", id);
        return s;
    }

    @Test
    void linksUseOnlyTheInternalIdAndDates() {
        String url = links.forRange(studentWithId(42), LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-28"));

        assertThat(url).isEqualTo("/admin/students/42/timesheet?from=2026-11-01&to=2026-11-28");
        assertThat(url).doesNotContain("T-1").doesNotContain("Person");
    }

    @Test
    void longRangesAreShortenedToTheirLast92Days() {
        String url = links.forRange(studentWithId(42), LocalDate.parse("2026-01-01"), LocalDate.parse("2026-12-31"));

        // 92 days ending on Dec 31 start on Oct 1.
        assertThat(url).isEqualTo("/admin/students/42/timesheet?from=2026-10-01&to=2026-12-31");
    }

    @Test
    void aRangeOfExactly92DaysIsKept() {
        String url = links.forRange(studentWithId(7), LocalDate.parse("2026-10-01"), LocalDate.parse("2026-12-31"));
        assertThat(url).endsWith("?from=2026-10-01&to=2026-12-31");
    }

    @Test
    void oneDayAndMissingOrBackwardsDates() {
        Student s = studentWithId(5);
        assertThat(links.forDay(s, LocalDate.parse("2026-11-16")))
                .isEqualTo("/admin/students/5/timesheet?from=2026-11-16&to=2026-11-16");
        assertThat(links.forRange(s, null, LocalDate.parse("2026-11-16"))).isEqualTo("/admin/students/5/timesheet");
        assertThat(links.forRange(s, LocalDate.parse("2026-11-20"), LocalDate.parse("2026-11-16")))
                .isEqualTo("/admin/students/5/timesheet");
        assertThat(links.forPerson(s)).isEqualTo("/admin/students/5/timesheet");
    }
}
