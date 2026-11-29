/**
 * Admin reports and CSV exports.
 *
 * <ul>
 *   <li>{@link org.soarin.timesheet.reports.ReportRange} - the days a report covers (with presets).</li>
 *   <li>{@link org.soarin.timesheet.reports.ReportService} - team time, daily attendance, roster and
 *       one student's entries. Counts time exactly like the kiosk and the timesheets.</li>
 *   <li>{@link org.soarin.timesheet.reports.CsvExport} - writes CSV files safely (quoting and
 *       spreadsheet formula-injection protection).</li>
 * </ul>
 *
 * <p>The web pages are in {@code admin/ReportAdminController}. Exports contain student records
 * (FERPA): they are admin-only, never cached, logged with the admin's username, and their file
 * names never contain student names.
 *
 * <p>Planned additions: required shop time (needs hour requirements/groups) and mentor time
 * (needs mentor records) - see {@code docs/ARCHITECTURE.md}.
 */
package org.soarin.timesheet.reports;
