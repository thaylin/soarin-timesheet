/**
 * The time log: {@link org.soarin.timesheet.timelog.TimeEntry} rows (one per stretch of shop
 * time) and everything that reads or changes them.
 *
 * <ul>
 *   <li>{@link org.soarin.timesheet.timelog.AutoCloseService} / {@code AutoCloseScheduler} - the
 *       end-of-day auto sign-out.</li>
 *   <li>{@link org.soarin.timesheet.timelog.TimesheetService} - read-only views for the admin area
 *       (a student's hours by day, review queue, who's signed in, change history).</li>
 *   <li>{@link org.soarin.timesheet.timelog.TimesheetCorrectionService} - the <b>only</b> way the
 *       admin area changes entries: add / edit / delete / confirm, with all the rules, and a
 *       {@link org.soarin.timesheet.timelog.TimeEntryAudit} row for every change.</li>
 * </ul>
 *
 * <p>Future features that read this data - reports, required-hours / remaining-hours
 * calculations - should live in new classes (or a new package such as
 * {@code org.soarin.timesheet.reports}) that use {@link org.soarin.timesheet.timelog.TimeEntryRepository}
 * and {@link org.soarin.timesheet.time.ShopCalendar}, so day boundaries are always computed the
 * same way.
 */
package org.soarin.timesheet.timelog;
