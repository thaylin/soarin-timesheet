package org.soarin.timesheet.student;

/**
 * A roster rule was broken, e.g. "that student ID is already used by another student". The
 * message is written for the admin, so pages show it as-is.
 */
public class StudentException extends RuntimeException {

    /** The form field the problem belongs to (e.g. {@code "studentNumber"}), or null for the whole form. */
    private final String field;

    public StudentException(String field, String message) {
        super(message);
        this.field = field;
    }

    public String getField() {
        return field;
    }
}
