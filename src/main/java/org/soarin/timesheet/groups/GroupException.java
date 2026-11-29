package org.soarin.timesheet.groups;

/** A group rule was broken (duplicate name, bad hours, ...). The message is shown to the admin. */
public class GroupException extends RuntimeException {

    public GroupException(String message) {
        super(message);
    }
}
