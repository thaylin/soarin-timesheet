package org.soarin.timesheet.reports;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.time.ShopCalendar;
import org.soarin.timesheet.timelog.CloseReason;
import org.springframework.stereotype.Component;

/**
 * Turns each report into CSV rows (column order and formats in one place).
 *
 * <ul>
 *   <li>Hours are decimal numbers with two decimals ({@code 3.50}), so spreadsheets can add them.</li>
 *   <li>Dates/times are shop-local (New York) as {@code yyyy-MM-dd} / {@code yyyy-MM-dd HH:mm}, which
 *       Excel and Google Sheets recognise.</li>
 *   <li>The roster uses the same column names as the CSV import, so an exported roster can be edited
 *       and imported again.</li>
 * </ul>
 */
@Component
public class ReportCsv {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final ShopCalendar calendar;

    public ReportCsv(ShopCalendar calendar) {
        this.calendar = calendar;
    }

    public byte[] teamTime(ReportService.TeamTimeReport report) {
        List<List<Object>> rows = new ArrayList<>();
        for (ReportService.StudentTotals r : report.rows()) {
            Student s = r.student();
            rows.add(List.of(
                    s.getLastName(), s.getFirstName(), s.getStudentNumber(), blankIfNull(s.getGraduationYear()),
                    s.isActive() ? "active" : "inactive",
                    CsvExport.hours(r.total()), r.daysPresent(), r.visits(), r.needsReview(),
                    dateTime(r.lastSignIn())));
        }
        return CsvExport.write(List.of("last_name", "first_name", "student_number", "graduation_year", "status",
                "hours", "days_present", "visits", "entries_needing_review", "last_sign_in"), rows);
    }

    public byte[] daily(ReportService.DailyReport report) {
        List<List<Object>> rows = new ArrayList<>();
        for (ReportService.DailyTotal d : report.days()) {
            rows.add(List.of(d.date().toString(), d.date().getDayOfWeek().toString().substring(0, 3),
                    d.studentsPresent(), CsvExport.hours(d.total())));
        }
        return CsvExport.write(List.of("date", "weekday", "students_present", "hours"), rows);
    }

    /** Same first four columns as the roster import ({@code StudentImportService}), plus status. */
    public byte[] roster(List<Student> students) {
        List<List<Object>> rows = new ArrayList<>();
        for (Student s : students) {
            rows.add(List.of(s.getStudentNumber(), s.getFirstName(), s.getLastName(),
                    blankIfNull(s.getGraduationYear()), s.isActive() ? "active" : "inactive"));
        }
        return CsvExport.write(List.of("student_number", "first_name", "last_name", "graduation_year", "status"), rows);
    }

    public byte[] studentEntries(List<ReportService.EntryLine> lines) {
        List<List<Object>> rows = new ArrayList<>();
        for (ReportService.EntryLine e : lines) {
            rows.add(List.of(e.date().toString(), dateTime(e.signedInAt()),
                    e.signedOutAt() == null ? "" : dateTime(e.signedOutAt()),
                    CsvExport.hours(e.counted()), howItEnded(e.closeReason()), e.needsReview() ? "yes" : "no"));
        }
        return CsvExport.write(List.of("date", "signed_in", "signed_out", "hours_in_range", "how_it_ended",
                "needs_review"), rows);
    }

    private String dateTime(Instant instant) {
        return instant == null ? "" : DATE_TIME.format(instant.atZone(calendar.zone()));
    }

    private static Object blankIfNull(Object value) {
        return value == null ? "" : value;
    }

    private static String howItEnded(CloseReason reason) {
        if (reason == null) {
            return "still signed in";
        }
        return switch (reason) {
            case SCAN -> "scanned out";
            case AUTO_MIDNIGHT -> "auto signed out at midnight";
            case MANUAL -> "corrected by admin";
        };
    }
}
