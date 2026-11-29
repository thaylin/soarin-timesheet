package org.soarin.timesheet.admin;

import java.time.LocalDateTime;
import org.springframework.format.annotation.DateTimeFormat;

/**
 * The fields of the add/edit time entry form.
 *
 * <p>The times are shop-local wall-clock times from {@code <input type="datetime-local">}, which
 * browsers send as e.g. {@code 2026-11-28T15:30}. {@code @DateTimeFormat(iso = DATE_TIME)} tells
 * Spring how to turn that text into a {@link LocalDateTime} (and back, when pre-filling the form).
 * {@code TimesheetCorrectionService} converts them to exact instants and checks all the rules.
 */
public class TimeEntryForm {

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private LocalDateTime signedIn;

    /** Empty means "still signed in" (only allowed for today's open entry). */
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private LocalDateTime signedOut;

    private String reason;

    /**
     * Edit only: the entry's version when the page was opened (a hidden field). Lets the service
     * refuse the save if someone else changed the entry in the meantime.
     */
    private Integer version;

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
    }

    public LocalDateTime getSignedIn() {
        return signedIn;
    }

    public void setSignedIn(LocalDateTime signedIn) {
        this.signedIn = signedIn;
    }

    public LocalDateTime getSignedOut() {
        return signedOut;
    }

    public void setSignedOut(LocalDateTime signedOut) {
        this.signedOut = signedOut;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }
}
