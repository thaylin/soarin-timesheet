package org.soarin.timesheet.support;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.soarin.timesheet.account.AccountRole;
import org.soarin.timesheet.account.AccountService;
import org.soarin.timesheet.account.AdminAccount;
import org.soarin.timesheet.groups.GroupService;
import org.soarin.timesheet.groups.StudentGroup;
import org.soarin.timesheet.season.Season;
import org.soarin.timesheet.season.SeasonService;
import org.soarin.timesheet.season.SeasonType;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentRepository;
import org.soarin.timesheet.timelog.TimeEntry;
import org.soarin.timesheet.timelog.TimeEntryRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Base class for tests that need the whole app running against a real database.
 *
 * <p>Starts the full Spring application once (Spring caches it between test classes that share
 * this setup) with the midnight scheduler turned off, so only the test decides when things
 * happen. Every test starts with empty tables.
 *
 * <p>Helpers take <b>New York local times</b> because that's how humans think about the shop
 * ("signed in at 9 PM"); they're converted to instants for the app.
 */
@SpringBootTest(properties = "soarin.scheduling.enabled=false")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
public abstract class IntegrationTest {

    protected static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

    @Autowired
    protected MutableClock clock;

    @Autowired
    protected StudentRepository students;

    @Autowired
    protected TimeEntryRepository entries;

    @Autowired
    protected AccountService accountService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    protected GroupService groupService;

    @Autowired
    private org.soarin.timesheet.kiosk.KioskThrottle kioskThrottle;

    /**
     * Runs before every test: empty tables (no seasons), settings back to their defaults (kiosk
     * progress off, default team branding and no logo), and a known starting time (a plain winter weekday).
     */
    @BeforeEach
    protected void resetDatabaseAndClock() {
        jdbc.execute("TRUNCATE team_logo, student_notice, student_photo, time_entry_audit, time_entry, student_form, form_type, student_group_member, "
                + "compete_decision, student_group, years_of_service_advance_student, years_of_service_advance, season_student_years, "
                + "season_requirement, season, student, admin_account, retired_username "
                + "RESTART IDENTITY CASCADE");
        jdbc.execute("UPDATE shop_settings SET kiosk_shows_season_progress = FALSE, kiosk_name_entry = TRUE");
        // Team branding (V12) back to the defaults: "Soarin", no number, the original colours.
        jdbc.execute("UPDATE shop_settings SET team_name = 'Soarin', team_number = NULL, "
                + "banner_background = '#17202b', banner_text = '#ffffff', accent_colour = '#1f5fae'");
        setNow("2026-01-15T15:00");
        // The kiosk throttle lives in memory and is shared by every test: start each one clean.
        kioskThrottle.reset();
    }

    /** Creates a group (groups have no hours since issue #48). */
    protected StudentGroup createGroup(String name) {
        return groupService.create(name, "test");
    }

    @Autowired
    protected SeasonService seasonService;

    /**
     * Creates a season with hours rules given as pairs: {@code createSeason("S", OFF_SEASON,
     * "2026-01-01", "2026-01-10", 1, 20, 2, 40)} = year 1: 20 h, year 2 and up: 40 h.
     */
    protected Season createSeason(String name, SeasonType type, String start, String end, int... yearHourPairs) {
        Season season = seasonService.create(name, type, LocalDate.parse(start), LocalDate.parse(end), "test");
        List<SeasonService.HourRuleInput> rules = new ArrayList<>();
        for (int i = 0; i + 1 < yearHourPairs.length; i += 2) {
            rules.add(new SeasonService.HourRuleInput(String.valueOf(yearHourPairs[i]), String.valueOf(yearHourPairs[i + 1])));
        }
        return seasonService.setRules(season.getId(), rules, "test");
    }

    /** Creates a student with the given years of service (null = Not set). */
    protected Student createStudent(String studentNumber, String firstName, String lastName, Integer yearsOfService) {
        Student s = new Student(studentNumber, firstName, lastName);
        s.setYearsOfService(yearsOfService);
        return students.save(s);
    }

    /** Puts a student in exactly these groups (replacing any others). */
    protected void putInGroups(Student student, StudentGroup... groups) {
        Student loaded = students.findWithGroupsById(student.getId()).orElseThrow();
        loaded.setGroups(List.of(groups));
        students.save(loaded);
    }

    /** A password that satisfies the password policy, used for test accounts. */
    protected static final String TEST_PASSWORD = "correct horse battery staple";

    /**
     * Creates an active ADMIN account with {@link #TEST_PASSWORD}.
     *
     * <p>Tests that act "as" an admin with Spring Security's {@code user("name")} helper must create
     * the matching account first, because {@code ActiveAccountFilter} checks the account exists
     * and is active on every admin request.
     */
    protected AdminAccount createAdmin(String username) {
        return accountService.createAccount(username, "Test " + username, TEST_PASSWORD, AccountRole.ADMIN, "test");
    }

    /** Creates an active read-only MENTOR account (act as it with {@code user(name).roles("MENTOR")}). */
    protected AdminAccount createMentor(String username) {
        return accountService.createAccount(username, "Test " + username, TEST_PASSWORD, AccountRole.MENTOR, "test");
    }

    /** Converts a New York wall-clock time to an instant (not for the ambiguous fall-back hour). */
    protected static Instant newYork(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(NEW_YORK).toInstant();
    }

    /** Sets "now" to a New York wall-clock time, e.g. {@code "2026-11-15T21:00"}. */
    protected void setNow(String newYorkLocalDateTime) {
        clock.set(newYork(newYorkLocalDateTime));
    }

    protected Student createStudent(String studentNumber, String firstName, String lastName) {
        return students.save(new Student(studentNumber, firstName, lastName));
    }

    /** All time entries, oldest first. */
    protected List<TimeEntry> allEntries() {
        return entries.findAll().stream()
                .sorted(Comparator.comparing(TimeEntry::getSignedInAt))
                .toList();
    }
}
