package org.soarin.timesheet.qualification;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.soarin.timesheet.reports.CsvExport;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.time.ShopCalendar;
import org.springframework.stereotype.Component;

/**
 * CSV for the competition qualification report (issue #49), with the same safety measures as every
 * export (see {@link CsvExport}: Excel-friendly BOM, formulas neutralised).
 *
 * <p>Columns: {@code result} is what the page shows (an admin decision wins over the hours);
 * {@code calculated_result} is what the hours alone say, so the two can be compared.
 * {@code decision}, {@code decided_by} and {@code decided_at} (shop-local time) are blank when nobody decided.
 *
 * <p>FERPA: this file is an education record. Only admins can download it, and every download is
 * logged (who and which season - never the contents).
 */
@Component
public class QualificationCsv {

    private final ShopCalendar calendar;

    public QualificationCsv(ShopCalendar calendar) {
        this.calendar = calendar;
    }

    public byte[] write(QualificationService.Report report) {
        List<List<Object>> rows = new ArrayList<>();
        for (QualificationService.Row r : report.rows()) {
            Student s = r.student();
            CompeteDecision d = r.decision();
            rows.add(List.of(
                    s.getLastName(), s.getFirstName(), s.getStudentNumber(),
                    r.yearsOfService() == null ? "" : r.yearsOfService(),
                    CsvExport.hours(r.required()),
                    CsvExport.hours(r.done()),
                    CsvExport.hours(r.stillNeeded()),
                    r.shown().label(),
                    r.calculated().label(),
                    d == null ? "" : r.choice().label(),
                    d == null ? "" : d.getDecidedBy(),
                    d == null ? "" : calendar.toShopTime(d.getDecidedAt()).truncatedTo(ChronoUnit.MINUTES).toString()));
        }
        return CsvExport.write(List.of("last_name", "first_name", "student_number", "years_of_service",
                "required_hours", "hours_done", "hours_still_needed", "result", "calculated_result",
                "decision", "decided_by", "decided_at"), rows);
    }
}
