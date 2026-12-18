package org.soarin.timesheet.student;

import java.time.Clock;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.soarin.timesheet.time.ShopCalendar;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The yearly "Advance years of service" button and its "Undo" (issue #47).
 *
 * <h2>What Advance does</h2>
 * Adds 1 to the years of service of every <b>active student</b> whose years of service is set.
 * <ul>
 *   <li>Mentors and inactive students are never touched (decided in the issue).</li>
 *   <li>Students whose years of service is "Not set" stay "Not set" - we can't add 1 to an unknown
 *       number, and guessing would hide the gap.</li>
 *   <li>Students already at the maximum (12) stay at 12.</li>
 *   <li>Grade levels are <b>not</b> changed (decided in the issue): update them by hand or by CSV.</li>
 * </ul>
 * Press it <b>before</b> adding the new season's members, otherwise the newcomers (who start at 1)
 * would also go up to 2. The page says so.
 *
 * <h2>Guarding against mistakes</h2>
 * <ul>
 *   <li>The page shows when it was last pressed and by whom, and warns if that was within the last
 *       {@link #RECENT_MONTHS} months.</li>
 *   <li>The page sends back the <b>revision</b> it showed ({@link Status#revision()}: the id of the
 *       last press and whether it was undone). If the history has changed since - a double-click,
 *       a refreshed form, another admin pressed Advance or Undo first - nothing happens. This stops
 *       one person's two clicks becoming two years, and stops an old page re-applying an advance
 *       someone else just undid.</li>
 *   <li>Advance and Undo hold a database lock ({@link #lockHistory()}) from that check until they
 *       commit, so two requests arriving at the same moment run one after the other: the second
 *       one sees the first one's history row and is refused.</li>
 *   <li>{@link #undoLast} takes back the most recent press, for exactly the students it changed.</li>
 * </ul>
 *
 * <p><b>FERPA logging:</b> only the admin's username and how many students changed.
 */
@Service
public class YearsOfServiceService {

    private static final Logger log = LoggerFactory.getLogger(YearsOfServiceService.class);

    /** Pressing Advance again within this many months shows an extra warning. */
    public static final int RECENT_MONTHS = 6;

    private final StudentRepository students;
    private final YearsOfServiceAdvanceRepository advances;
    private final Clock clock;
    private final ShopCalendar calendar;
    private final JdbcTemplate jdbc;

    /** Any fixed number: the id of the PostgreSQL "advisory lock" Advance and Undo share (see {@link #lockHistory()}). */
    static final long HISTORY_LOCK_KEY = 47_001L;

    /** The revision a page shows when Advance has never been pressed. */
    public static final String NEVER_PRESSED = "none";

    public YearsOfServiceService(StudentRepository students, YearsOfServiceAdvanceRepository advances,
                                 Clock clock, ShopCalendar calendar, JdbcTemplate jdbc) {
        this.students = students;
        this.jdbc = jdbc;
        this.advances = advances;
        this.clock = clock;
        this.calendar = calendar;
    }

    /**
     * Everything the Advance page shows before the admin decides.
     *
     * @param last          the most recent press (maybe undone), if there ever was one
     * @param pressedRecently true if a press that still stands happened in the last {@link #RECENT_MONTHS} months
     * @param willChange    active students who would go up by 1
     * @param notSet        active students whose years of service is "Not set" (left alone)
     * @param atMaximum     active students already at 12 (left alone)
     */
    public record Status(Optional<YearsOfServiceAdvance> last, boolean pressedRecently,
                         int willChange, int notSet, int atMaximum) {

        /** True if "Undo last advance" should be offered. */
        public boolean canUndo() {
            return last.isPresent() && !last.get().isUndone();
        }

        /** The id of the last press (the Undo form sends it back); {@code null} if never pressed. */
        public Long lastId() {
            return last.map(YearsOfServiceAdvance::getId).orElse(null);
        }

        /**
         * What the Advance form sends back (see the class comment): {@code "none"}, {@code "12"} or
         * {@code "12-undone"}. Includes the undone state because Undo changes press 12 in place -
         * an id alone wouldn't notice it.
         */
        public String revision() {
            return revisionOf(last);
        }
    }

    /** The result of {@link #advance} or {@link #undoLast}: how many students changed. */
    public record Outcome(int changed) {
    }

    @Transactional(readOnly = true)
    public Status status() {
        int willChange = 0;
        int notSet = 0;
        int atMaximum = 0;
        for (Student s : students.findByActiveTrueAndKind(PersonKind.STUDENT)) {
            if (s.getYearsOfService() == null) {
                notSet++;
            } else if (s.getYearsOfService() >= Student.MAX_YEARS_OF_SERVICE) {
                atMaximum++;
            } else {
                willChange++;
            }
        }
        boolean recent = advances.findFirstByUndoneAtIsNullOrderByIdDesc()
                .map(a -> isRecent(a.getAdvancedAt()))
                .orElse(false);
        return new Status(advances.findFirstByOrderByIdDesc(), recent, willChange, notSet, atMaximum);
    }

    /**
     * Adds 1 to every eligible active student's years of service and records the press.
     *
     * @param expectedRevision the {@link Status#revision()} the admin saw on the page ({@code null}
     *                         or empty means "never pressed")
     * @throws StudentException if someone advanced (or undid) in the meantime - nothing is changed
     */
    @Transactional
    public Outcome advance(String expectedRevision, String actorUsername) {
        lockHistory();
        String expected = expectedRevision == null || expectedRevision.isBlank() ? NEVER_PRESSED : expectedRevision.strip();
        if (!revisionOf(advances.findFirstByOrderByIdDesc()).equals(expected)) {
            throw changedMeanwhile();
        }
        List<Long> changed = new ArrayList<>();
        for (Student s : students.findByActiveTrueAndKind(PersonKind.STUDENT)) {
            Integer years = s.getYearsOfService();
            if (years != null && years < Student.MAX_YEARS_OF_SERVICE) {
                // A plain field change: JPA notices it ("dirty checking") and writes an UPDATE when
                // the transaction commits. Each update also bumps the student's @Version, so an
                // admin editing one of these students at the same moment gets a "someone else
                // changed this" message instead of silently undoing the advance.
                s.setYearsOfService(years + 1);
                changed.add(s.getId());
            }
        }
        advances.save(new YearsOfServiceAdvance(clock.instant(), actorUsername, changed));
        log.info("Admin '{}' advanced years of service for {} active students", actorUsername, changed.size());
        return new Outcome(changed.size());
    }

    /**
     * Takes back the most recent Advance: subtracts 1 from exactly the students it changed.
     *
     * <p>A student who was edited afterwards still gets 1 subtracted (the admin is told the count).
     * One whose years of service has since been cleared to "Not set", or is already 1, is left as
     * it is - there is nothing sensible to subtract from.
     *
     * @param expectedLastId the id of the press shown on the page (must still be the latest, not undone)
     */
    @Transactional
    public Outcome undoLast(Long expectedLastId, String actorUsername) {
        lockHistory();
        YearsOfServiceAdvance last = advances.findFirstByOrderByIdDesc()
                .filter(a -> !a.isUndone())
                .orElseThrow(() -> new StudentException(null, "There is no advance to undo."));
        if (!last.getId().equals(expectedLastId)) {
            throw changedMeanwhile();
        }
        int reverted = 0;
        for (Student s : students.findAllById(last.getStudentIds())) {
            Integer years = s.getYearsOfService();
            if (years != null && years > Student.MIN_YEARS_OF_SERVICE) {
                s.setYearsOfService(years - 1);
                reverted++;
            }
        }
        last.markUndone(clock.instant(), actorUsername);
        log.info("Admin '{}' undid advance {} of years of service: {} students changed back",
                actorUsername, last.getId(), reverted);
        return new Outcome(reverted);
    }

    /** True if {@code when} is within the last {@link #RECENT_MONTHS} months (shop-local calendar months). */
    boolean isRecent(Instant when) {
        ZonedDateTime cutoff = ZonedDateTime.ofInstant(clock.instant(), calendar.zone()).minusMonths(RECENT_MONTHS);
        return when.isAfter(cutoff.toInstant());
    }

    private static String revisionOf(Optional<YearsOfServiceAdvance> last) {
        return last.map(a -> a.getId() + (a.isUndone() ? "-undone" : "")).orElse(NEVER_PRESSED);
    }

    /**
     * Makes Advance and Undo take turns. {@code pg_advisory_xact_lock} is a PostgreSQL lock on a
     * number we choose rather than on a table; a second request asking for the same number waits
     * until the first transaction commits or rolls back, then the lock is released automatically.
     * Without it, two requests could both pass the revision check before either saved its history
     * row, and the roster would go up by two. It must be the first thing in the transaction, so
     * everything read afterwards (history and students) already includes the other request's
     * changes. JdbcTemplate runs inside the same transaction as JPA here.
     */
    private void lockHistory() {
        jdbc.queryForObject("SELECT 1 FROM pg_advisory_xact_lock(?)", Integer.class, HISTORY_LOCK_KEY);
    }

    private static StudentException changedMeanwhile() {
        return new StudentException(null, "Years of service were advanced or undone since you opened this page, "
                + "so nothing was changed. Check the page again before pressing anything.");
    }
}
