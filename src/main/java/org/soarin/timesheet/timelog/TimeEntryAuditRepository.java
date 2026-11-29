package org.soarin.timesheet.timelog;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Read/write access to the time-entry change history. The app only ever <em>adds</em> rows
 * (via {@link TimesheetCorrectionService}) and reads them for the admin pages.
 */
public interface TimeEntryAuditRepository extends JpaRepository<TimeEntryAudit, Long> {

    /** History of one entry, newest first. */
    List<TimeEntryAudit> findByTimeEntryIdOrderByCreatedAtDescIdDesc(Long timeEntryId);

    /** The latest 50 changes to any of a student's entries, newest first. */
    List<TimeEntryAudit> findTop50ByStudentIdOrderByCreatedAtDescIdDesc(Long studentId);
}
