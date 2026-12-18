package org.soarin.timesheet.admin;

import java.util.Comparator;
import org.soarin.timesheet.reports.ReportService;
import org.soarin.timesheet.reports.SortColumns;
import org.soarin.timesheet.season.SeasonService;
import org.soarin.timesheet.student.Student;

/**
 * The sortable columns of every report table (GitHub issue #43), in one place.
 *
 * <p>Each constant lists the column keys used in the URL ({@code ?sort=hours&dir=desc}) and what each
 * key sorts by. The keys must match the ones the templates pass to {@code sortLink(...)}; the tests in
 * {@code ReportSortingAndLinksTest} click every heading of every report to make sure they do.
 *
 * <p>Defaults (what you see when you open a report):
 * <ul>
 *   <li>Daily attendance: newest day first - the report is organised by day, and the most recent
 *       day is usually the one you want.</li>
 *   <li>Team time, Mentor time, Roster, Required shop time: by name (last, first), A&rarr;Z.</li>
 * </ul>
 *
 * <p>To make a new column sortable: add it here with {@code .text(...)} (A&rarr;Z first) or
 * {@code .number(...)} (biggest/newest first), then use {@code sortLink} in the template's
 * {@code <th>}. The CSV download picks the new order up automatically because the controller sorts
 * before writing it.
 */
final class ReportColumns {

    private ReportColumns() {
        // only constants
    }

    /** "Lovelace, Ada" style sort text (the way names are shown in the tables). */
    private static String name(Student s) {
        return s.getLastName() + ", " + s.getFirstName();
    }

    /**
     * Team time and Mentor time (same row type). Mentor time has no years-of-service or grade columns,
     * but having the keys available does no harm. "grade" sorts in school order (Freshman ...
     * Senior, the order of {@code GradeLevel}); biggest first means Seniors first.
     */
    static final SortColumns<ReportService.StudentTotals> TEAM =
            SortColumns.<ReportService.StudentTotals>defaultTo("name", false,
                            Comparator.comparing(ReportService.StudentTotals::student, ReportService.BY_NAME))
                    .text("name", r -> name(r.student()))
                    .text("id", r -> r.student().getStudentNumber())
                    .number("years", r -> r.student().getYearsOfService())
                    .number("grade", r -> r.student().getGradeLevel())
                    .number("hours", ReportService.StudentTotals::total)
                    .number("days", ReportService.StudentTotals::daysPresent)
                    .number("visits", ReportService.StudentTotals::visits)
                    .number("last", ReportService.StudentTotals::lastSignIn);

    /** Daily attendance: newest day first by default. Ties (same count/hours) show newest day first too. */
    static final SortColumns<ReportService.DailyTotal> DAILY =
            SortColumns.<ReportService.DailyTotal>defaultTo("date", true,
                            Comparator.comparing(ReportService.DailyTotal::date).reversed())
                    .number("date", ReportService.DailyTotal::date)
                    .number("students", ReportService.DailyTotal::studentsPresent)
                    .number("hours", ReportService.DailyTotal::total);

    /** Team roster (a plain list of students). */
    static final SortColumns<Student> ROSTER =
            SortColumns.<Student>defaultTo("last", false, ReportService.BY_NAME)
                    .text("last", Student::getLastName)
                    .text("first", Student::getFirstName)
                    .text("id", Student::getStudentNumber)
                    .number("years", Student::getYearsOfService)
                    .number("grade", Student::getGradeLevel)
                    // Boolean sorts false < true, so "descending first" puts Active above Inactive.
                    .column("status", Student::isActive, true);

    /**
     * Required shop time. "status" sorts in the order of {@link SeasonService.Status} (Met, On track,
     * Behind, ...); clicking it first shows Met at the top, clicking again puts the students who
     * need attention first.
     */
    static final SortColumns<SeasonService.RequirementRow> REQUIREMENTS =
            SortColumns.<SeasonService.RequirementRow>defaultTo("name", false,
                            Comparator.comparing(SeasonService.RequirementRow::student, ReportService.BY_NAME))
                    .text("name", r -> name(r.student()))
                    .text("groups", r -> String.join(", ", r.groupNames()))
                    .number("years", SeasonService.RequirementRow::yearsOfService)
                    .number("required", SeasonService.RequirementRow::required)
                    .number("done", SeasonService.RequirementRow::done)
                    .number("remaining", SeasonService.RequirementRow::remaining)
                    .number("expected", SeasonService.RequirementRow::expectedByNow)
                    .column("status", SeasonService.RequirementRow::status, false);
}
