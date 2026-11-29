package org.soarin.timesheet.notices;

/** A notice couldn't be saved; the message is written for the admin and shown on the page. */
public class NoticeException extends RuntimeException {

    public NoticeException(String message) {
        super(message);
    }
}
