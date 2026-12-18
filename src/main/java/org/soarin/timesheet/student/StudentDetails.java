package org.soarin.timesheet.student;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.soarin.timesheet.groups.StudentGroup;

/**
 * The editable details of a student, as typed into the admin form or read from a CSV row.
 *
 * <p>The annotations are <b>Bean Validation</b> rules. Spring checks them automatically for a
 * form parameter marked {@code @Valid} and shows each {@code message} next to the matching field
 * on the page. The CSV import checks the same rules, so both ways of adding students agree.
 *
 * <p>This is a plain "JavaBean" (a no-argument constructor plus getters and setters) because
 * that's what Spring's form binding and Thymeleaf's {@code th:field} expect.
 */
public class StudentDetails {

    @NotBlank(message = "Student ID is required.")
    @Pattern(regexp = "\\s*[A-Za-z0-9-]{1,32}\\s*",
            message = "Student ID may only contain letters, digits and dashes (max 32).")
    private String studentNumber;

    @NotBlank(message = "First name is required.")
    @Size(max = 100, message = "First name is too long (max 100).")
    private String firstName;

    @NotBlank(message = "Last name is required.")
    @Size(max = 100, message = "Last name is too long (max 100).")
    private String lastName;

    /**
     * 1-12, or {@code null} for "Not set". The form offers a drop-down, but the rule is checked
     * here too because a CSV (or a hand-made request) can contain anything.
     */
    @Min(value = Student.MIN_YEARS_OF_SERVICE, message = "Years of service must be between 1 and 12 (or Not set).")
    @Max(value = Student.MAX_YEARS_OF_SERVICE, message = "Years of service must be between 1 and 12 (or Not set).")
    private Integer yearsOfService;

    /**
     * Optional. Spring turns the drop-down's text ("SENIOR") into the enum constant, and an empty
     * choice ("Not set") into {@code null}.
     */
    private GradeLevel gradeLevel;

    /**
     * Ids of the groups the student should be in (the checkboxes on the student form).
     * {@code null} means "don't change their groups" - the CSV import leaves this null. An empty
     * list means "in no groups". (Spring sets an empty list when every box is unticked, thanks to
     * the hidden marker field {@code th:field} adds next to checkboxes.)
     */
    private List<Long> groupIds;

    public StudentDetails() {
    }

    /** Just the ID and name (years of service and grade level not set) - e.g. for a mentor. */
    public StudentDetails(String studentNumber, String firstName, String lastName) {
        this(studentNumber, firstName, lastName, null, null);
    }

    public StudentDetails(String studentNumber, String firstName, String lastName,
                          Integer yearsOfService, GradeLevel gradeLevel) {
        this.studentNumber = studentNumber;
        this.firstName = firstName;
        this.lastName = lastName;
        this.yearsOfService = yearsOfService;
        this.gradeLevel = gradeLevel;
    }

    /**
     * An empty Add student form. New students start at years of service <b>1</b> (their first
     * season) - the decision for issue #47 - so the common case needs no typing. Existing students
     * whose number was never entered stay "Not set" instead (see V14).
     */
    public static StudentDetails forNewStudent() {
        StudentDetails details = new StudentDetails();
        details.setYearsOfService(Student.MIN_YEARS_OF_SERVICE);
        return details;
    }

    /** Pre-fills the edit form from an existing student (whose groups must be loaded). */
    public static StudentDetails of(Student student) {
        StudentDetails details = new StudentDetails(student.getStudentNumber(), student.getFirstName(),
                student.getLastName(), student.getYearsOfService(), student.getGradeLevel());
        details.setGroupIds(student.getGroups().stream().map(StudentGroup::getId).toList());
        return details;
    }

    public List<Long> getGroupIds() {
        return groupIds;
    }

    public void setGroupIds(List<Long> groupIds) {
        this.groupIds = groupIds;
    }

    /** The student ID trimmed and upper-cased, exactly as it will be stored. */
    public String normalizedStudentNumber() {
        return Student.normalizeStudentNumber(studentNumber);
    }

    public String getStudentNumber() {
        return studentNumber;
    }

    public void setStudentNumber(String studentNumber) {
        this.studentNumber = studentNumber;
    }

    public String getFirstName() {
        return firstName;
    }

    public void setFirstName(String firstName) {
        this.firstName = firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public void setLastName(String lastName) {
        this.lastName = lastName;
    }

    public Integer getYearsOfService() {
        return yearsOfService;
    }

    public void setYearsOfService(Integer yearsOfService) {
        this.yearsOfService = yearsOfService;
    }

    public GradeLevel getGradeLevel() {
        return gradeLevel;
    }

    public void setGradeLevel(GradeLevel gradeLevel) {
        this.gradeLevel = gradeLevel;
    }

    /** Clears the student-only fields; mentors never have years of service or a grade level. */
    public void clearStudentOnlyFields() {
        this.yearsOfService = null;
        this.gradeLevel = null;
    }
}
