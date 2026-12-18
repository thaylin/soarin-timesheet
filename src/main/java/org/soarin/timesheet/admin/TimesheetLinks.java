package org.soarin.timesheet.admin;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.timelog.TimesheetService;
import org.springframework.stereotype.Component;

/**
 * Builds the link from a person's name in a report to their timesheet (GitHub issue #32).
 *
 * <p>Templates call it as a Spring bean in {@code th:with}, then use the result in a Thymeleaf link
 * expression so the app's context path is added:
 * <pre>{@code
 * <a th:with="timesheetUrl=${@timesheetLinks.forRange(r.student(), range.from(), range.to())}"
 *    th:href="@{${timesheetUrl}}">Lovelace, Ada</a>
 * }</pre>
 * ({@code @Component("timesheetLinks")} gives the bean that name; {@code ${@name.method(...)}} is
 * how Thymeleaf calls a Spring bean.)
 *
 * <p><b>Why the two steps?</b> Thymeleaf evaluates the expression inside a link's URL
 * ({@code @{${...}}}) in "restricted" mode, a safety rule against URL injection that forbids
 * bean calls, {@code new} and static classes there. Writing {@code @{${@timesheetLinks...}}} fails
 * with "Instantiation of new objects and access to static classes or parameters is forbidden".
 * {@code th:with} evaluates normally (and runs before {@code th:href}), so the bean is called there
 * and the link only reads the finished string.
 *
 * <h2>Why the timesheet page, and who can open it</h2>
 * The link goes to {@code /admin/students/{id}/timesheet} - the page that shows entries by day - not
 * the admin-only "edit student" page. That page is one of the few that read-only mentor logins may
 * view ({@code SecurityConfig.MENTOR_READABLE_PAGES}), so the links work for both admins and mentors;
 * the edit buttons on it are hidden from mentors. Students and mentors share the same timesheet URL
 * (mentors are stored as {@code Student} rows of kind MENTOR).
 *
 * <h2>Privacy</h2>
 * The URL only contains the internal database id and dates - never a name or student number, because
 * URLs end up in browser history and the server's access logs.
 *
 * <h2>Date ranges</h2>
 * The timesheet page shows at most {@value TimesheetService#MAX_RANGE_DAYS} days, but a report can
 * cover up to a year. When the report's range is longer, the link shows the <b>last</b>
 * {@value TimesheetService#MAX_RANGE_DAYS} days of it (ending on the report's last day), which is
 * the closest the timesheet can get to "the same range".
 */
@Component("timesheetLinks")
public class TimesheetLinks {

    /** The timesheet with its default range (the last two weeks) - for reports without dates (the roster). */
    public String forPerson(Student person) {
        return "/admin/students/" + person.getId() + "/timesheet";
    }

    /**
     * The timesheet for {@code from}..{@code to} (both included), shortened to the last
     * {@value TimesheetService#MAX_RANGE_DAYS} days if the range is longer. If either date is missing
     * or they're the wrong way round, links to the default range instead of an error page.
     */
    public String forRange(Student person, LocalDate from, LocalDate to) {
        if (from == null || to == null || from.isAfter(to)) {
            return forPerson(person);
        }
        LocalDate first = from;
        if (ChronoUnit.DAYS.between(from, to) + 1 > TimesheetService.MAX_RANGE_DAYS) {
            first = to.minusDays(TimesheetService.MAX_RANGE_DAYS - 1);
        }
        // ISO dates (2026-11-28) only contain digits and dashes, so no URL encoding is needed.
        return forPerson(person) + "?from=" + first + "&to=" + to;
    }

    /** The timesheet for a single day (used by Daily attendance: "who came on this day"). */
    public String forDay(Student person, LocalDate day) {
        return forRange(person, day, day);
    }
}
