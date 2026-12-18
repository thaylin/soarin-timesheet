package org.soarin.timesheet.student;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Checks the one-time data conversion in {@code V14__years_of_service_and_grade_level.sql}
 * (issue #47) on a database that still has graduation years - the situation on a Pi being updated.
 *
 * <p>How: Flyway is run by hand into a separate, empty schema ({@code migration_check}) - first only
 * up to the migration <em>before</em> ours, so the old {@code graduation_year} column exists; then
 * we insert students the old way; then we let Flyway apply the rest and look at the result. The
 * app's own tables (schema {@code public}) aren't touched.
 *
 * <p>The migration is found by its description rather than its number, so this test keeps working
 * if the file has to be renumbered before merging.
 */
class YearsOfServiceMigrationTest extends IntegrationTest {

    private static final String SCHEMA = "migration_check";

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    private Flyway flyway(String target) {
        return Flyway.configure()
                .dataSource(dataSource)
                .schemas(SCHEMA)
                .locations("classpath:db/migration")
                .target(target)
                .load();
    }

    @AfterEach
    void dropScratchSchema() {
        jdbc.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
    }

    @Test
    void graduationYearsBecomeGradeLevelsAndYearsOfServiceStartsNotSet() {
        List<MigrationInfo> all = Arrays.asList(flyway("latest").info().all());
        int ours = -1;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).getDescription().equalsIgnoreCase("years of service and grade level")) {
                ours = i;
            }
        }
        assertThat(ours).as("the years-of-service migration exists and isn't the first").isPositive();
        String before = all.get(ours - 1).getVersion().getVersion();

        flyway(before).migrate();
        String insert = "INSERT INTO " + SCHEMA + ".student (student_number, first_name, last_name, graduation_year, kind) "
                + "VALUES (?, 'Test', 'Example', ?, ?)";
        jdbc.update(insert, "Y2026", 2026, "STUDENT");
        jdbc.update(insert, "Y2027", 2027, "STUDENT");
        jdbc.update(insert, "Y2028", 2028, "STUDENT");
        jdbc.update(insert, "Y2029", 2029, "STUDENT");
        jdbc.update(insert, "Y2030", 2030, "STUDENT");
        jdbc.update(insert, "Y2031", 2031, "STUDENT");
        jdbc.update(insert, "NONE", null, "STUDENT");
        jdbc.update(insert, "MENTOR", 2027, "MENTOR");   // shouldn't exist, but must not get a grade

        flyway("latest").migrate();

        Map<String, Object> grades = new java.util.HashMap<>();
        jdbc.query("SELECT student_number, grade_level FROM " + SCHEMA + ".student",
                rs -> {
                    grades.put(rs.getString(1), rs.getString(2));
                });
        assertThat(grades).containsEntry("Y2026", null)
                .containsEntry("Y2027", "SENIOR")
                .containsEntry("Y2028", "JUNIOR")
                .containsEntry("Y2029", "SOPHOMORE")
                .containsEntry("Y2030", "FRESHMAN")
                .containsEntry("Y2031", null)
                .containsEntry("NONE", null)
                .containsEntry("MENTOR", null);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM " + SCHEMA + ".student WHERE years_of_service IS NOT NULL",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns "
                + "WHERE table_schema = ? AND table_name = 'student' AND column_name = 'graduation_year'",
                Integer.class, SCHEMA)).isZero();
    }
}
