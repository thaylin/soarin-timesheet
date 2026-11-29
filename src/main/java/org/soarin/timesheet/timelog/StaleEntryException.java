package org.soarin.timesheet.timelog;

/**
 * The admin submitted a form for a time entry that someone else (another admin, a kiosk scan, or
 * the midnight auto sign-out) changed after the form was opened. Nothing was saved; the admin
 * should look at the current times and make their change again.
 */
public class StaleEntryException extends TimesheetException {

    public StaleEntryException() {
        super("Someone else changed this entry after you opened it, so your change was not saved. "
                + "The current times are shown below - please check them and make your change again.");
    }
}
