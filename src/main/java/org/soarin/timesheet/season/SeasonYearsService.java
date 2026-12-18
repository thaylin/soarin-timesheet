package org.soarin.timesheet.season;

import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.soarin.timesheet.student.PersonKind;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentAddedEvent;
import org.soarin.timesheet.student.StudentRepository;
import org.soarin.timesheet.time.ShopCalendar;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Each student's years of service <b>frozen per season</b> (issue #48) - see
 * {@link SeasonStudentYears} for why.
 *
 * <h2>The rules</h2>
 * <ol>
 *   <li><b>Recording ("freezing")</b> only happens for the <em>active</em> season (today between its
 *       dates). Every active student without a row gets one holding their current years of service.
 *       It runs at start-up, every night ({@link SeasonYearsScheduler}), whenever the required shop
 *       time report is opened, when a season is saved, and the moment a student is added
 *       ({@link StudentAddedEvent}). So in practice a season's numbers are captured on its first day,
 *       and a newcomer's on the day they're added - before anyone presses "Advance years of service"
 *       for the next year.</li>
 *   <li><b>"Not set" isn't final.</b> After the v2.0.0 update every existing student's years of
 *       service is "Not set" until an admin fills it in. If a frozen row says "Not set" and the
 *       student's years of service has since been set, the row takes the new number (while the season
 *       is still active). Otherwise the post-update setup would be lost.</li>
 *   <li><b>No row yet</b> (e.g. a past season entered after the fact): the student's
 *       <em>current</em> years of service is used. Admins can correct any season's numbers on its
 *       "Years of service" page.</li>
 * </ol>
 *
 * <h2>Two at once</h2>
 * Recording can be started from several places at the same moment (two admins opening the season's
 * pages on its first day, or someone opening the report while the nightly job runs). Without care
 * both would see "no row yet" for a student and both insert one, and the second insert fails on the
 * one-row-per-student rule ({@code uq_season_student_years}) with an error page. So everything that
 * adds or changes a season's rows first takes a database lock for that season ({@link #lockSeason}):
 * the second caller waits until the first one has saved, then sees its rows and has nothing to add.
 *
 * <p>FERPA logging: counts and internal ids only.
 */
@Service
public class SeasonYearsService {

    private static final Logger log = LoggerFactory.getLogger(SeasonYearsService.class);

    private final SeasonRepository seasons;
    private final SeasonStudentYearsRepository frozen;
    private final StudentRepository students;
    private final ShopCalendar calendar;
    private final Clock clock;
    private final JdbcTemplate jdbc;

    /**
     * Any fixed number: the first half of the PostgreSQL "advisory lock" id used by
     * {@link #lockSeason} (the second half is the season id). Different from the Advance page's
     * lock, which uses the one-number form.
     */
    static final int SEASON_LOCK_KEY = 48_001;

    public SeasonYearsService(SeasonRepository seasons, SeasonStudentYearsRepository frozen,
                              StudentRepository students, ShopCalendar calendar, Clock clock,
                              JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.seasons = seasons;
        this.frozen = frozen;
        this.students = students;
        this.calendar = calendar;
        this.clock = clock;
    }

    /** Freezes years of service for the active season, if there is one (rules 1 and 2). */
    @Transactional
    public void freezeActiveSeason() {
        seasons.findContaining(today()).ifPresent(this::freeze);
    }

    /**
     * Freezes years of service for {@code season} if it is active today; does nothing otherwise.
     *
     * @return how many rows were added or filled in
     */
    @Transactional
    public int freeze(Season season) {
        if (!season.contains(today())) {
            return 0;
        }
        lockSeason(season); // before reading the rows: see "Two at once" above
        Map<Long, SeasonStudentYears> existing = new HashMap<>();
        for (SeasonStudentYears row : frozen.findBySeasonId(season.getId())) {
            existing.put(row.getStudentId(), row);
        }
        int changed = 0;
        for (Student s : students.findByActiveTrueAndKind(PersonKind.STUDENT)) {
            changed += freezeOne(season, s, existing.get(s.getId())) ? 1 : 0;
        }
        if (changed > 0) {
            log.info("Recorded years of service for {} students in season {}", changed, season.getId());
        }
        return changed;
    }

    /**
     * A new student was just added: record their years of service for the active season straight
     * away, so pressing Advance later the same day can't change it.
     *
     * <p>{@code @EventListener}: Spring calls this when {@code StudentService} or the CSV import
     * publishes a {@link StudentAddedEvent}, in the same transaction.
     */
    @EventListener
    public void onStudentAdded(StudentAddedEvent event) {
        Optional<Season> active = seasons.findContaining(today());
        if (active.isEmpty()) {
            return;
        }
        lockSeason(active.get());
        students.findById(event.studentId()).ifPresent(s -> freezeOne(active.get(), s,
                frozen.findBySeasonIdAndStudentId(active.get().getId(), s.getId()).orElse(null)));
    }

    /**
     * The years of service that count for {@code student} in {@code season} ({@code null} = Not set).
     * See {@link #yearsFor(Map, Student)} for the rule.
     */
    @Transactional(readOnly = true)
    public Integer yearsFor(Season season, Student student) {
        return yearsFor(frozen.findBySeasonIdAndStudentId(season.getId(), student.getId()).orElse(null), student);
    }

    /** All frozen rows of a season, by student id (for reports, which look up many students). */
    @Transactional(readOnly = true)
    public Map<Long, SeasonStudentYears> frozenRows(Season season) {
        Map<Long, SeasonStudentYears> rows = new HashMap<>();
        for (SeasonStudentYears row : frozen.findBySeasonId(season.getId())) {
            rows.put(row.getStudentId(), row);
        }
        return rows;
    }

    /** Like {@link #yearsFor(Season, Student)} but using rows already loaded with {@link #frozenRows}. */
    public static Integer yearsFor(Map<Long, SeasonStudentYears> rows, Student student) {
        return yearsFor(rows.get(student.getId()), student);
    }

    /**
     * The rule in one place: the frozen number if there is one; an admin's correction even if it is
     * "Not set"; otherwise (no row, or an automatic "Not set" row) the student's current number.
     */
    private static Integer yearsFor(SeasonStudentYears row, Student student) {
        if (row != null && (row.getYearsOfService() != null || row.getCorrectedBy() != null)) {
            return row.getYearsOfService();
        }
        return student.getYearsOfService();
    }

    /**
     * An admin's corrections for one season, without a "what the page showed" check (used by
     * code and tests that build the corrections themselves).
     *
     * @param yearsByStudentId student id &rarr; years of service (1-12) or {@code null} for "Not set"
     * @return how many students' numbers changed
     */
    @Transactional
    public int correct(Season season, Map<Long, Integer> yearsByStudentId, String actorUsername) {
        return correct(season, yearsByStudentId, null, actorUsername);
    }

    /**
     * An admin's corrections from the season's Years of service page.
     *
     * <p>The page sends every student's drop-down, plus the value it <b>showed</b> for each one
     * ({@code shownByStudentId}). Only students whose drop-down the admin actually changed count.
     * That matters for a page left open: if years of service were filled in elsewhere meanwhile, the
     * untouched rows still say "Not set" and must not overwrite the new numbers. If a student the
     * admin <em>did</em> change no longer has the number the page showed, nothing is saved and the
     * admin is asked to reload (like the Advance page).
     *
     * @param shownByStudentId student id &rarr; the value the page showed, or {@code null} to skip
     *                         that check and compare with the number in effect now
     * @throws SeasonException if the page was out of date for a changed student - nothing is saved
     */
    @Transactional
    public int correct(Season season, Map<Long, Integer> yearsByStudentId, Map<Long, Integer> shownByStudentId,
                       String actorUsername) {
        for (Integer years : yearsByStudentId.values()) {
            if (years != null && (years < Student.MIN_YEARS_OF_SERVICE || years > Student.MAX_YEARS_OF_SERVICE)) {
                throw new SeasonException("Years of service must be between 1 and 12 (or Not set).");
            }
        }
        lockSeason(season); // a freeze running now could otherwise add the same student's row
        Map<Long, SeasonStudentYears> existing = frozenRows(season);
        List<Student> known = students.findAllById(yearsByStudentId.keySet());
        int changed = 0;
        for (Student s : known) {
            if (s.isMentor()) {
                continue;
            }
            Integer wanted = yearsByStudentId.get(s.getId());
            SeasonStudentYears row = existing.get(s.getId());
            if (shownByStudentId != null) {
                if (!shownByStudentId.containsKey(s.getId())) {
                    continue;                              // no "shown" value: not a row from the page
                }
                Integer shown = shownByStudentId.get(s.getId());
                if (Objects.equals(wanted, shown)) {
                    continue;                              // the admin didn't touch this drop-down
                }
                if (!Objects.equals(shown, yearsFor(row, s))) {
                    throw new SeasonException("Years of service changed since you opened this page, so nothing "
                            + "was saved. The page now shows the current numbers: make your change again.");
                }
            }
            // Compare with the number that is actually used now (the rule in yearsFor), not just the
            // stored one: an automatic "Not set" row falls back to the student's current number, so
            // an admin choosing "Not set" there is a real change and must be recorded (correctedBy
            // set), otherwise the fallback would keep using the current number.
            if (Objects.equals(wanted, yearsFor(row, s))) {
                continue;
            }
            if (row == null) {
                SeasonStudentYears created = new SeasonStudentYears(season.getId(), s.getId(), wanted, clock.instant());
                created.correct(wanted, clock.instant(), actorUsername);
                frozen.save(created);
            } else {
                row.correct(wanted, clock.instant(), actorUsername);
            }
            changed++;
        }
        log.info("Admin '{}' corrected years of service for {} students in season {}", actorUsername, changed, season.getId());
        return changed;
    }

    /** Adds a row, or fills in a "Not set" one. @return true if anything changed */
    private boolean freezeOne(Season season, Student student, SeasonStudentYears row) {
        if (student.isMentor() || !student.isActive()) {
            return false;
        }
        if (row == null) {
            frozen.save(new SeasonStudentYears(season.getId(), student.getId(), student.getYearsOfService(), clock.instant()));
            return true;
        }
        if (row.getYearsOfService() == null && row.getCorrectedBy() == null && student.getYearsOfService() != null) {
            row.fillIn(student.getYearsOfService(), clock.instant());
            return true;
        }
        return false;
    }

    /**
     * Waits until no other transaction is recording or correcting this season's years of service,
     * and keeps that lock until this transaction commits or rolls back (PostgreSQL releases
     * {@code pg_advisory_xact_lock} by itself then). Must run inside a transaction and before the
     * season's rows are read, so the reads see what the previous holder saved.
     */
    private void lockSeason(Season season) {
        jdbc.queryForObject("SELECT 1 FROM pg_advisory_xact_lock(?, ?)", Integer.class,
                SEASON_LOCK_KEY, Math.toIntExact(season.getId()));
    }

    private LocalDate today() {
        return calendar.shopDate(clock.instant());
    }
}
