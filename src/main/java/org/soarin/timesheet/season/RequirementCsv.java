package org.soarin.timesheet.season;

import java.util.ArrayList;
import java.util.List;
import org.soarin.timesheet.reports.CsvExport;
import org.soarin.timesheet.student.Student;
import org.springframework.stereotype.Component;

/**
 * CSV for the required shop time report (same safety measures as every export - see
 * {@link CsvExport}). Hours are decimal; a blank "required_hours" means no requirement.
 */
@Component
public class RequirementCsv {

    public byte[] write(SeasonService.RequirementReport report) {
        List<List<Object>> rows = new ArrayList<>();
        for (SeasonService.RequirementRow r : report.rows()) {
            Student s = r.student();
            boolean hasRequirement = !r.required().isZero();
            rows.add(List.of(
                    s.getLastName(), s.getFirstName(), s.getStudentNumber(),
                    String.join("; ", r.groupNames()),
                    hasRequirement ? CsvExport.hours(r.required()) : "",
                    CsvExport.hours(r.done()),
                    hasRequirement ? CsvExport.hours(r.remaining()) : "",
                    hasRequirement ? CsvExport.hours(r.expectedByNow()) : "",
                    r.status().label()));
        }
        return CsvExport.write(List.of("last_name", "first_name", "student_number", "groups", "required_hours",
                "hours_done", "hours_remaining", "expected_by_now", "status"), rows);
    }
}
