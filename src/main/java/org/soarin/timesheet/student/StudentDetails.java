package org.soarin.timesheet.student;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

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

    @Min(value = 1990, message = "Graduation year looks wrong.")
    @Max(value = 2100, message = "Graduation year looks wrong.")
    private Integer graduationYear;

    public StudentDetails() {
    }

    public StudentDetails(String studentNumber, String firstName, String lastName, Integer graduationYear) {
        this.studentNumber = studentNumber;
        this.firstName = firstName;
        this.lastName = lastName;
        this.graduationYear = graduationYear;
    }

    /** Pre-fills the edit form from an existing student. */
    public static StudentDetails of(Student student) {
        return new StudentDetails(student.getStudentNumber(), student.getFirstName(),
                student.getLastName(), student.getGraduationYear());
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

    public Integer getGraduationYear() {
        return graduationYear;
    }

    public void setGraduationYear(Integer graduationYear) {
        this.graduationYear = graduationYear;
    }
}
