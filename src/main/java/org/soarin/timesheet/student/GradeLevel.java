package org.soarin.timesheet.student;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * A student's grade in high school (issue #47). Optional: a student may have no grade level
 * (for unusual cases, or when it isn't known yet).
 *
 * <p>Stored in the {@code student.grade_level} column as the constant's name
 * ({@code "FRESHMAN"}, ...) because the entity field uses {@code @Enumerated(EnumType.STRING)}.
 * <b>Never rename these constants</b> - existing rows store the name, and a database CHECK
 * constraint ({@code V14__years_of_service_and_grade_level.sql}) only allows these four values.
 *
 * <p>Grade levels are <em>not</em> moved on automatically each year (the "Advance years of
 * service" button changes years of service only). Admins update grades by hand on the student
 * form, or by exporting the roster CSV, editing the {@code grade_level} column and importing it again.
 */
public enum GradeLevel {
    FRESHMAN("Freshman"),
    SOPHOMORE("Sophomore"),
    JUNIOR("Junior"),
    SENIOR("Senior");

    private final String label;

    GradeLevel(String label) {
        this.label = label;
    }

    /** The word shown on pages and written to CSV files, e.g. "Sophomore". */
    public String label() {
        return label;
    }

    /**
     * Reads a grade level typed in a CSV cell. Accepts the label or the constant name in any
     * capitalisation ("Senior", "senior", "SENIOR").
     *
     * @return the grade, or empty if the text isn't one of the four grades
     */
    public static Optional<GradeLevel> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String wanted = text.strip().toUpperCase(Locale.ROOT);
        return Arrays.stream(values()).filter(g -> g.name().equals(wanted)).findFirst();
    }
}
