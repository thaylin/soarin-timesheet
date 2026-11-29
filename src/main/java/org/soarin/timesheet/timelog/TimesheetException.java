package org.soarin.timesheet.timelog;

/**
 * A timesheet correction broke a rule (sign-out before sign-in, overlapping entries, missing
 * reason, ...). The message is written for the admin, so pages show it as-is.
 */
public class TimesheetException extends RuntimeException {

    public TimesheetException(String message) {
        super(message);
    }
}
