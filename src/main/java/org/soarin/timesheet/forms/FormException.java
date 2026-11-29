package org.soarin.timesheet.forms;

/** A forms rule was broken (duplicate name, deleting a form in use, ...). Shown to the admin. */
public class FormException extends RuntimeException {

    public FormException(String message) {
        super(message);
    }
}
