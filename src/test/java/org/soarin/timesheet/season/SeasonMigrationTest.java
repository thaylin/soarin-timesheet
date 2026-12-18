package org.soarin.timesheet.season;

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
 * Checks {@code V15__seasons_and_hours_by_years_of_service.sql} (issue #48) on a database that
 * still has the old single season and group hours - the situation on a Pi being updated.
 * Same technique as {@code YearsOfServiceMigrationTest}: Flyway into a scratch schema, stop just
 * before the migration, add old-style data, then apply it.
 */
class SeasonMigrationTest extends IntegrationTest {

    private static final String SCHEMA = "season_migration_check";

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    private Flyway flyway(String target) {
        return Flyway.configure().dataSource(dataSource).schemas(SCHEMA)
                .locations("classpath:db/migration").target(target).load();
    }

    @AfterEach
    void dropScratchSchema() {
        jdbc.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
    }

    /** Migrates up to (not including) the migration with this description. */
    private void migrateUpTo(String description) {
        List<MigrationInfo> all = Arrays.asList(flyway("latest").info().all());
        int ours = -1;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).getDescription().equalsIgnoreCase(description)) {
                ours = i;
            }
        }
        assertThat(ours).as("migration '%s' exists", description).isPositive();
        flyway(all.get(ours - 1).getVersion().getVersion()).migrate();
    }

    @Test
    void theOldSeasonBecomesTheFirstEntryAndGroupHoursAreDropped() {
        migrateUpTo("seasons and hours by years of service");
        jdbc.update("UPDATE " + SCHEMA + ".shop_settings SET season_name = NULL, "
                + "season_start = DATE '2026-01-05', season_end = DATE '2026-04-15'");
        jdbc.update("INSERT INTO " + SCHEMA + ".student_group (name, required_minutes) VALUES ('Build', 3600)");

        flyway("latest").migrate();

        List<Map<String, Object>> seasons = jdbc.queryForList(
                "SELECT name, season_type, start_date::text AS s, end_date::text AS e FROM " + SCHEMA + ".season");
        assertThat(seasons).hasSize(1);
        assertThat(seasons.get(0)).containsEntry("name", "Season")           // no name -> "Season"
                .containsEntry("season_type", "NOT_SET")
                .containsEntry("s", "2026-01-05")
                .containsEntry("e", "2026-04-15");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM " + SCHEMA + ".season_requirement", Integer.class)).isZero();
        assertThat(columnExists("student_group", "required_minutes")).isFalse();
        assertThat(columnExists("shop_settings", "season_start")).isFalse();
        assertThat(jdbc.queryForObject("SELECT name FROM " + SCHEMA + ".student_group", String.class)).isEqualTo("Build");
    }

    @Test
    void withoutAnOldSeasonTheListStartsEmpty() {
        migrateUpTo("seasons and hours by years of service");
        flyway("latest").migrate();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM " + SCHEMA + ".season", Integer.class)).isZero();
    }

    @Test
    void theDatabaseRefusesOverlappingSeasons() {
        flyway("latest").migrate();
        jdbc.update("INSERT INTO " + SCHEMA + ".season (name, start_date, end_date) VALUES ('A', '2026-01-01', '2026-03-01')");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update("INSERT INTO " + SCHEMA
                        + ".season (name, start_date, end_date) VALUES ('B', '2026-03-01', '2026-05-01')"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    private boolean columnExists(String table, String column) {
        return jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema = ? "
                + "AND table_name = ? AND column_name = ?", Integer.class, SCHEMA, table, column) > 0;
    }
}
