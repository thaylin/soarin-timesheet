package org.soarin.timesheet.student;

/**
 * Who a {@link Student} row really is (added in {@code V7__mentor_time.sql}).
 *
 * <p>Mentors who scan in at the kiosk are stored in the same table as students so they get the
 * kiosk, auto sign-out, timesheets and corrections without duplicated code. Everything that is
 * only about students (students list, groups and required hours, forms, team time, daily
 * attendance, roster) asks for {@link #STUDENT} only.
 */
public enum PersonKind {

    /** A team member who is a student - the original and default kind. */
    STUDENT,

    /** An adult mentor who scans in so their shop time is recorded ("Mentor time"). */
    MENTOR;

    /** "student" / "mentor", for messages. */
    public String word() {
        return this == STUDENT ? "student" : "mentor";
    }
}
