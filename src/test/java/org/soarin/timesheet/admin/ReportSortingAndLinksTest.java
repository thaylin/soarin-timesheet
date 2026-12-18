package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.season.SeasonService;
import org.soarin.timesheet.student.PersonKind;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.soarin.timesheet.timelog.TimeEntry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Report names link to timesheets (GitHub issue #32) and report tables sort by any column, with
 * the CSV in the same order (GitHub issue #43). Runs through HTTP against a real database.
 *
 * <p>Test data (made-up people): two students, "Lovelace, Ada" (3h 30m on Mon Nov 16) and
 * "Baker, Bea" (1h on Nov 16 and 5h on Wed Nov 18), plus one mentor who scans in.
 */
class ReportSortingAndLinksTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private SeasonService season;

    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");
    private static final RequestPostProcessor MONA = user("mona").roles("MENTOR");

    private Student ada;
    private Student bea;
    private Student max;

    @BeforeEach
    void setUp() {
        setNow("2026-11-25T12:00");
        createAdmin("chris");
        createMentor("mona");
        ada = createStudent("1001", "Ada", "Lovelace");
        bea = createStudent("1002", "Bea", "Baker");
        max = students.save(new Student("M-1", "Max", "Mentor", PersonKind.MENTOR));
        entries.save(TimeEntry.manual(ada, newYork("2026-11-16T15:00"), newYork("2026-11-16T18:30")));
        entries.save(TimeEntry.manual(bea, newYork("2026-11-16T15:00"), newYork("2026-11-16T16:00")));
        entries.save(TimeEntry.manual(bea, newYork("2026-11-18T15:00"), newYork("2026-11-18T20:00")));
        entries.save(TimeEntry.manual(max, newYork("2026-11-18T15:00"), newYork("2026-11-18T17:00")));
    }

    /** GETs a page or CSV and returns its body, with "&amp;" turned back into "&" so URLs are easy to match. */
    private String fetch(MockHttpServletRequestBuilder request, RequestPostProcessor who) throws Exception {
        byte[] body = mvc.perform(request.with(who)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        return new String(body, StandardCharsets.UTF_8).replace("&amp;", "&");
    }

    private static MockHttpServletRequestBuilder week(String url) {
        return get(url).param("from", "2026-11-16").param("to", "2026-11-18");
    }

    /** Asserts {@code first} appears before {@code second} in {@code text}. */
    private static void assertBefore(String text, String first, String second) {
        assertThat(text).contains(first).contains(second);
        assertThat(text.indexOf(first)).as("'%s' should come before '%s'", first, second)
                .isLessThan(text.indexOf(second));
    }

    private String timesheet(Student s) {
        return "/admin/students/" + s.getId() + "/timesheet";
    }

    // ---- #32: names link to timesheets -----------------------------------------------------------

    @Test
    void dailyAttendanceListsWhoCameEachDayLinkedToThatDaysTimesheet() throws Exception {
        String page = fetch(week("/admin/reports/daily"), CHRIS);

        assertThat(page)
                .contains("href=\"" + timesheet(ada) + "?from=2026-11-16&to=2026-11-16\"")
                .contains("href=\"" + timesheet(bea) + "?from=2026-11-16&to=2026-11-16\"")
                .contains("href=\"" + timesheet(bea) + "?from=2026-11-18&to=2026-11-18\"")
                .doesNotContain(timesheet(ada) + "?from=2026-11-18")
                // Daily attendance counts students only; mentors are never listed there.
                .doesNotContain(timesheet(max));
    }

    @Test
    void teamAndMentorTimeLinkToTheTimesheetForTheSameRange() throws Exception {
        assertThat(fetch(week("/admin/reports/team"), CHRIS))
                .contains("href=\"" + timesheet(ada) + "?from=2026-11-16&to=2026-11-18\"");
        assertThat(fetch(week("/admin/reports/mentors"), CHRIS))
                .contains("href=\"" + timesheet(max) + "?from=2026-11-16&to=2026-11-18\"");
    }

    @Test
    void rosterNamesLinkToTheTimesheet() throws Exception {
        assertThat(fetch(get("/admin/reports/roster"), CHRIS))
                .contains("href=\"" + timesheet(ada) + "\"")
                .contains("href=\"" + timesheet(bea) + "\"");
    }

    @Test
    void requiredShopTimeLinksToTheSeasonSoFar() throws Exception {
        season.updateSeason("Test", LocalDate.parse("2026-11-01"), LocalDate.parse("2026-12-31"), "chris");

        assertThat(fetch(get("/admin/reports/requirements"), CHRIS))
                .contains("href=\"" + timesheet(ada) + "?from=2026-11-01&to=");
    }

    @Test
    void readOnlyMentorsGetTheSameLinksAndCanOpenThem() throws Exception {
        String page = fetch(week("/admin/reports/daily").param("sort", "hours"), MONA);

        assertThat(page)
                .contains("href=\"" + timesheet(ada) + "?from=2026-11-16&to=2026-11-16\"")
                .doesNotContain("Download CSV"); // downloads stay admin-only
        // The link target is a page mentors may view (read-only).
        mvc.perform(get(timesheet(ada)).param("from", "2026-11-16").param("to", "2026-11-16").with(MONA))
                .andExpect(status().isOk());
        // ...but sorting doesn't open up the CSV for them.
        mvc.perform(week("/admin/reports/daily.csv").param("sort", "hours").with(MONA))
                .andExpect(status().isForbidden());
    }

    // ---- #43: sortable columns -------------------------------------------------------------------

    @Test
    void dailyAttendanceOpensNewestDayFirstAndTheCsvMatches() throws Exception {
        String page = fetch(week("/admin/reports/daily"), CHRIS);
        assertBefore(page, "Wed, Nov 18, 2026", "Mon, Nov 16, 2026");

        String csv = fetch(week("/admin/reports/daily.csv"), CHRIS);
        assertBefore(csv, "2026-11-18,WED", "2026-11-17,TUE");
        assertBefore(csv, "2026-11-17,TUE", "2026-11-16,MON");

        String oldestFirst = fetch(week("/admin/reports/daily.csv").param("sort", "date").param("dir", "asc"), CHRIS);
        assertBefore(oldestFirst, "2026-11-16,MON", "2026-11-18,WED");
    }

    @Test
    void teamTimeSortsByAColumnAndTheCsvAndLinksFollow() throws Exception {
        // Default: by name (Baker before Lovelace).
        assertBefore(fetch(week("/admin/reports/team"), CHRIS), "Baker, Bea", "Lovelace, Ada");

        // Fewest hours first: Ada (3h 30m) before Bea (6h).
        String page = fetch(week("/admin/reports/team").param("sort", "hours").param("dir", "asc"), CHRIS);
        assertBefore(page, "Lovelace, Ada", "Baker, Bea");
        assertThat(page)
                // Clicking Hours again reverses it, keeping the range.
                .contains("href=\"?from=2026-11-16&to=2026-11-18&sort=hours&dir=desc\"")
                .contains("aria-sort=\"ascending\"")
                // The download link carries the same order.
                .contains("team.csv?from=2026-11-16&to=2026-11-18&sort=hours&dir=asc");

        String csv = fetch(week("/admin/reports/team.csv").param("sort", "hours").param("dir", "asc"), CHRIS);
        assertBefore(csv, "Lovelace,Ada", "Baker,Bea");
    }

    @Test
    void rosterAndRequiredShopTimeSortToo() throws Exception {
        assertBefore(fetch(get("/admin/reports/roster"), CHRIS), ">Baker<", ">Lovelace<");
        assertBefore(fetch(get("/admin/reports/roster").param("sort", "first"), CHRIS), ">Lovelace<", ">Baker<");
        assertBefore(fetch(get("/admin/reports/roster.csv").param("sort", "first"), CHRIS), "Ada,Lovelace", "Bea,Baker");

        season.updateSeason("Test", LocalDate.parse("2026-11-01"), LocalDate.parse("2026-12-31"), "chris");
        assertBefore(fetch(get("/admin/reports/requirements").param("sort", "done").param("dir", "asc"), CHRIS),
                "Lovelace, Ada", "Baker, Bea");
        assertBefore(fetch(get("/admin/reports/requirements.csv").param("sort", "done").param("dir", "asc"), CHRIS),
                "Lovelace,Ada", "Baker,Bea");
    }

    @Test
    void individualCsvListsTheNewestDayFirstLikeTheTimesheetPage() throws Exception {
        String csv = fetch(week("/admin/students/" + bea.getId() + "/timesheet.csv"), CHRIS);
        assertBefore(csv, "2026-11-18,", "2026-11-16,");
    }

    /**
     * Every report page rendered WITH query parameters, as an admin and as a read-only mentor.
     * Thymeleaf evaluates some expressions (e.g. inside {@code @{...}} links) in "restricted" mode,
     * which only fails at render time - so each page/parameter combination must actually be rendered,
     * including the range picker's quick-range links that carry the sort along.
     */
    @Test
    void everyReportRendersWithRangeSortAndFilterParameters() throws Exception {
        season.updateSeason("Test", LocalDate.parse("2026-11-01"), LocalDate.parse("2026-12-31"), "chris");
        for (RequestPostProcessor who : List.of(CHRIS, MONA)) {
            for (String report : List.of("/admin/reports/team", "/admin/reports/mentors", "/admin/reports/daily")) {
                String page = fetch(week(report).param("sort", "hours").param("dir", "asc"), who);
                // The quick-range links keep the sort (preset + sort + dir).
                assertThat(page).contains("preset=THIS_WEEK&sort=hours&dir=asc");
                fetch(get(report).param("preset", "LAST_MONTH").param("sort", "hours").param("dir", "desc"), who);
            }
            fetch(get("/admin/reports/roster").param("show", "ALL").param("sort", "years").param("dir", "desc"), who);
            fetch(get("/admin/reports/requirements").param("sort", "status").param("dir", "desc"), who);
        }
    }

    @Test
    void everySortableHeadingWorksOnEveryReportAndItsCsv() throws Exception {
        season.updateSeason("Test", LocalDate.parse("2026-11-01"), LocalDate.parse("2026-12-31"), "chris");
        Map<String, List<String>> headings = Map.of(
                "/admin/reports/team", List.of("name", "id", "years", "grade", "hours", "days", "visits", "last"),
                "/admin/reports/mentors", List.of("name", "id", "hours", "days", "visits", "last"),
                "/admin/reports/daily", List.of("date", "students", "hours"),
                "/admin/reports/roster", List.of("last", "first", "id", "years", "grade", "status"),
                "/admin/reports/requirements",
                List.of("name", "groups", "required", "done", "remaining", "expected", "status"));

        for (Map.Entry<String, List<String>> report : headings.entrySet()) {
            String page = fetch(get(report.getKey()), CHRIS);
            for (String key : report.getValue()) {
                // The template really has a heading link for this column...
                assertThat(page).as(report.getKey() + " heading " + key).contains("sort=" + key + "&dir=");
                // ...and both directions work for the page and the CSV.
                for (String dir : List.of("asc", "desc")) {
                    fetch(get(report.getKey()).param("sort", key).param("dir", dir), CHRIS);
                    fetch(get(report.getKey() + ".csv").param("sort", key).param("dir", dir), CHRIS);
                }
            }
            // An old bookmark or a typo falls back to the default order instead of an error.
            fetch(get(report.getKey()).param("sort", "nonsense").param("dir", "up"), CHRIS);
        }
    }
}
