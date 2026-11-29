package org.soarin.timesheet.timelog;

/** What an admin did to a time entry (recorded in {@link TimeEntryAudit}). */
public enum AuditAction {

    /** Created a missing entry by hand. */
    ADDED,

    /** Changed the sign-in and/or sign-out time. */
    EDITED,

    /** Removed an entry (e.g. recorded by mistake). */
    DELETED,

    /** Reviewed a flagged entry and accepted the recorded times without changing them. */
    CONFIRMED;

    /** Human-friendly label for the history tables in the admin pages. */
    public String label() {
        return switch (this) {
            case ADDED -> "Added";
            case EDITED -> "Edited";
            case DELETED -> "Deleted";
            case CONFIRMED -> "Confirmed";
        };
    }
}
