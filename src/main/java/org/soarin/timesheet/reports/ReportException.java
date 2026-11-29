package org.soarin.timesheet.reports;

/** A report request was invalid (e.g. a backwards date range). The message is shown to the admin. */
public class ReportException extends RuntimeException {

    public ReportException(String message) {
        super(message);
    }
}
