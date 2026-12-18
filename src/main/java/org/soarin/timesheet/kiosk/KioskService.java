package org.soarin.timesheet.kiosk;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.soarin.timesheet.config.ShopProperties;
import org.soarin.timesheet.notices.NoticeService;
import org.soarin.timesheet.season.SeasonService;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentRepository;
import org.soarin.timesheet.time.ShopCalendar;
import org.soarin.timesheet.timelog.AutoCloseService;
import org.soarin.timesheet.timelog.TimeEntry;
import org.soarin.timesheet.timelog.TimeEntryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The business logic behind the kiosk: turns one scan into a sign-in or sign-out.
 *
 * <h2>The rules, in the order they are applied</h2>
 * <ol>
 *   <li><b>A typed name?</b> If the input has a space in it, it's a full name, not an ID (IDs never
 *       contain spaces). If an admin has turned name entry off (Settings), answer
 *       {@link ScanOutcome#NAME_ENTRY_OFF}. Otherwise find the ACTIVE person whose
 *       "first last" is exactly that, ignoring capitals and extra spaces. Anything but exactly one
 *       match → {@link ScanOutcome#UNKNOWN_NAME} (the same answer for none and several - FERPA).
 *       One match → carry on from step 3 as if they'd scanned, but mark the entry "by name" and
 *       show only the outcome and "Ada L." (no hours, season progress or notice).</li>
 *   <li><b>Clean up the input.</b> Trim spaces and upper-case it (see
 *       {@link Student#normalizeStudentNumber(String)}). If it doesn't look like an ID
 *       (letters, digits and dashes, at most 32 characters) treat it as unknown.</li>
 *   <li><b>Unknown ID</b> (or a deactivated student): record nothing, return
 *       {@link ScanOutcome#UNKNOWN_ID}.</li>
 *   <li><b>Left open from a previous day?</b> If the student's open entry started before today's
 *       midnight (e.g. the Pi was off when the midnight job should have run), auto-close it at
 *       that midnight first, exactly like {@link AutoCloseService} would have.</li>
 *   <li><b>Duplicate scan?</b> If the student's last real scan was less than 60 seconds ago
 *       (configurable: {@code soarin.duplicate-window}), record nothing and say "already signed
 *       in/out". Automatic midnight closes are not scans and don't count.</li>
 *   <li><b>Toggle.</b> Open entry → close it (sign out). No open entry → open one (sign in).</li>
 *   <li><b>Today's total.</b> Add up the parts of all of the student's entries that fall inside
 *       today's shop day, counting an open entry up to "now".</li>
 *   <li><b>Next scan.</b> Work out how long until this person's next scan will count again
 *       (the duplicate window, measured from their last real scan), so the kiosk can say
 *       "Your next scan counts in 45 seconds" (GitHub issue #40).</li>
 * </ol>
 *
 * <h2>Spring notes for maintainers</h2>
 * <ul>
 *   <li>{@code @Service} tells Spring to create one instance of this class at startup and pass
 *       it to anything that asks for it in its constructor ("dependency injection").</li>
 *   <li>{@code @Transactional} on {@link #scan(String)} means every database read and write in
 *       that method happens in one transaction: either all of it is saved, or (if an exception
 *       is thrown) none of it is. Changes to loaded entities (like calling
 *       {@code entry.closeByScan(now)}) are saved automatically when the method returns - you
 *       don't need to call {@code save()} for them.</li>
 * </ul>
 *
 * <h2>Concurrency</h2>
 * Two scans of the same badge can arrive at nearly the same moment (a double beep). The student
 * row is locked with {@code SELECT ... FOR UPDATE} (see
 * {@link StudentRepository#findActiveByStudentNumberForUpdate(String)}), so the second scan waits
 * for the first to finish and then sees it as a duplicate. As a last line of defence, the
 * database itself refuses to store two open entries for one student (a partial unique index in
 * {@code V1__init.sql}).
 */
@Service
public class KioskService {

    private static final Logger log = LoggerFactory.getLogger(KioskService.class);

    /**
     * What a plausible (already normalised) student ID looks like. Anything else is rejected
     * before we even query the database. Loosen this if the school's ID format changes.
     */
    private static final Pattern PLAUSIBLE_ID =
            Pattern.compile("[A-Z0-9-]{1," + Student.MAX_STUDENT_NUMBER_LENGTH + "}");

    private final StudentRepository students;
    private final TimeEntryRepository entries;
    private final AutoCloseService autoClose;
    private final ShopCalendar calendar;
    private final ShopProperties properties;
    private final SeasonService season;
    private final NoticeService notices;
    private final Clock clock;

    /** Spring calls this constructor and supplies each argument automatically (dependency injection). */
    public KioskService(StudentRepository students,
                        TimeEntryRepository entries,
                        AutoCloseService autoClose,
                        ShopCalendar calendar,
                        ShopProperties properties,
                        SeasonService season,
                        NoticeService notices,
                        Clock clock) {
        this.students = students;
        this.entries = entries;
        this.autoClose = autoClose;
        this.calendar = calendar;
        this.properties = properties;
        this.season = season;
        this.notices = notices;
        this.clock = clock;
    }

    /**
     * Handles one scan. See the class documentation for the exact rules.
     *
     * @param rawStudentId exactly what the scanner (or keyboard) typed; may be {@code null} or junk
     * @return what happened, with only the information the kiosk is allowed to display
     */
    @Transactional
    public ScanResult scan(String rawStudentId) {
        // 0. Something with a space in it is a typed name, not an ID (IDs never contain spaces).
        if (looksLikeName(rawStudentId)) {
            return scanByName(rawStudentId);
        }

        // 1. Normalise and sanity-check the input.
        String studentNumber = Student.normalizeStudentNumber(rawStudentId);
        if (!PLAUSIBLE_ID.matcher(studentNumber).matches()) {
            log.debug("Kiosk scan rejected: input is not a plausible student ID");
            return ScanResult.unknown();
        }

        // 2. Look the student up (and lock their row until this transaction ends).
        Optional<Student> found = students.findActiveByStudentNumberForUpdate(studentNumber);
        if (found.isEmpty()) {
            // Never log the ID itself - it identifies a student (or reveals a typo of one).
            log.debug("Kiosk scan: no active student matched");
            return ScanResult.unknown();
        }
        return signInOrOut(found.get(), false);
    }

    /**
     * Name entry: someone without their badge typed their full name. Acts only if exactly ONE
     * active person has that first + last name (ignoring capitals and extra spaces). There are no
     * suggestions or partial matches, and "no match" and "several matches" get the same answer, so
     * the kiosk can't be used to look up who is on the team (FERPA).
     */
    private ScanResult scanByName(String rawName) {
        if (!season.kioskNameEntryAllowed()) {
            return ScanResult.nameEntryOff();
        }
        String fullName = normalizeFullName(rawName);
        if (fullName.length() > MAX_FULL_NAME_LENGTH) {
            return ScanResult.unknownName();
        }
        List<Long> matches = students.findActiveIdsByFullName(fullName);
        if (matches.size() != 1) {
            // Never log the name, or how many matched.
            log.debug("Kiosk name entry: no single match");
            return ScanResult.unknownName();
        }
        // Lock the row like the ID path does (and re-check it's still active).
        Optional<Student> found = students.findByIdForUpdate(matches.get(0)).filter(Student::isActive);
        if (found.isEmpty()) {
            return ScanResult.unknownName();
        }
        return signInOrOut(found.get(), true);
    }

    /**
     * Steps 3-5: the actual sign-in / sign-out for a person we've identified (and row-locked).
     *
     * @param byName true when they typed their name instead of using their badge/ID: the entry is
     *               marked "by name" for admins, and the result leaves out today's hours, season
     *               progress and their notice (the person typing might not be them)
     */
    private ScanResult signInOrOut(Student student, boolean byName) {
        // Read the clock exactly once so every decision below uses the same "now".
        Instant now = clock.instant();
        Optional<TimeEntry> latest = entries.findFirstByStudentIdOrderBySignedInAtDesc(student.getId());

        // 3. An entry left open from an earlier day gets closed at that day's midnight first.
        if (latest.isPresent() && autoClose.isStale(latest.get(), now)) {
            autoClose.autoClose(latest.get());
            // Write the close to the database right now. Without this, Hibernate would send the
            // INSERT for today's new entry *before* this UPDATE (it orders inserts first), and the
            // database's "only one open entry per student" index would reject the insert.
            entries.flush();
        }

        // 4. Duplicate-scan suppression.
        if (latest.isPresent() && isWithinDuplicateWindow(latest.get().lastScanAt(), now)) {
            TimeEntry last = latest.get();
            ScanOutcome outcome = last.isOpen() ? ScanOutcome.ALREADY_SIGNED_IN : ScanOutcome.ALREADY_SIGNED_OUT;
            log.debug("Kiosk scan ignored as duplicate (entry {})", last.getId());
            // The ignored scan doesn't restart the window: the next scan counts once the window
            // has passed since the scan that WAS recorded.
            return result(outcome, student, now, null, byName, nextScanIn(last.lastScanAt(), now));
        }

        // 5. Toggle.
        if (latest.isPresent() && latest.get().isOpen()) {
            TimeEntry open = latest.get();
            open.closeByScan(now); // saved automatically at the end of the transaction
            if (byName) {
                open.markSignedOutByName();
            }
            log.debug("Kiosk sign-out recorded (entry {}{})", open.getId(), byName ? ", by name" : "");
            return result(ScanOutcome.SIGNED_OUT, student, now, null, byName, nextScanIn(now, now));
        }
        TimeEntry entry = new TimeEntry(student, now);
        if (byName) {
            entry.markSignedInByName();
        }
        TimeEntry created = entries.save(entry);
        log.debug("Kiosk sign-in recorded (entry {}{})", created.getId(), byName ? ", by name" : "");
        // An admin's notice for this person, shown only on a real sign-in. Same transaction, so a
        // "show once" notice is only used up if the sign-in is actually saved. Never by name: the
        // person typing might not be them (and a show-once notice would be used up).
        String notice = byName ? null : notices.takeForSignIn(student.getId(), now).orElse(null);
        return result(ScanOutcome.SIGNED_IN, student, now, notice, byName, nextScanIn(now, now));
    }

    /**
     * True if {@code lastScan} happened less than the duplicate window before {@code now}.
     * Exactly 60 seconds later counts as a new scan. A last scan in the "future" (which can only
     * happen if the system clock was moved backwards) is also treated as a duplicate, which is
     * the safe choice: it records nothing.
     */
    private boolean isWithinDuplicateWindow(Instant lastScan, Instant now) {
        return Duration.between(lastScan, now).compareTo(properties.duplicateWindow()) < 0;
    }

    /**
     * How long until a scan will count again, given the time of the last scan that was actually
     * recorded: {@code lastRecordedScan + duplicate window - now}, never below zero.
     *
     * <p>Examples with the default 60-second window: just signed in → 60 s; an ignored repeat scan
     * 15 s after signing in → 45 s. (If the system clock was moved backwards the answer can be
     * longer than the window - that matches {@link #isWithinDuplicateWindow}, which keeps ignoring
     * scans until then.)
     *
     * @param lastRecordedScan when the last scan that changed something happened
     * @param now              the current time (read once per scan - see {@code signInOrOut})
     */
    Duration nextScanIn(Instant lastRecordedScan, Instant now) {
        Duration left = Duration.between(now, lastRecordedScan.plus(properties.duplicateWindow()));
        return left.isNegative() ? Duration.ZERO : left;
    }

    /**
     * Builds the kiosk result, including the student's total time for today (badge/ID only).
     *
     * @param nextScanIn see {@link ScanResult#nextScanIn()} and {@link #nextScanIn(Instant, Instant)}
     */
    private ScanResult result(ScanOutcome outcome, Student student, Instant now, String notice, boolean byName,
                              Duration nextScanIn) {
        if (byName) {
            // Name entry: just the outcome, "Ada L." and the next-scan countdown - see ScanResult.
            return new ScanResult(outcome, student.kioskDisplayName(), null, null, null, nextScanIn);
        }
        // Season progress is only included if an admin turned it on (Settings) - see SeasonService.
        return new ScanResult(outcome, student.kioskDisplayName(), todayTotal(student, now),
                season.kioskProgressFor(student).orElse(null), notice, nextScanIn);
    }

    /** Longest full name we'll look up: first (100) + space + last (100). */
    static final int MAX_FULL_NAME_LENGTH = 201;

    /** A typed name has a space (or other whitespace) between words; IDs never do. */
    static boolean looksLikeName(String raw) {
        return raw != null && raw.strip().codePoints().anyMatch(Character::isWhitespace);
    }

    /** "  Ada   LOVELACE " -> "ada lovelace": trimmed, single spaces, lower-case. */
    static String normalizeFullName(String raw) {
        return raw.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /**
     * Total time the student has spent in the shop during the current shop day. Entries that
     * started yesterday (before midnight) only count from midnight; an open entry counts up to
     * {@code now}.
     */
    private Duration todayTotal(Student student, Instant now) {
        LocalDate today = calendar.shopDate(now);
        Duration total = Duration.ZERO;
        for (TimeEntry entry : entries.findOverlapping(
                student.getId(), calendar.startOfDay(today), calendar.endOfDay(today))) {
            Instant end = entry.isOpen() ? now : entry.getSignedOutAt();
            total = total.plus(calendar.overlapWithDay(entry.getSignedInAt(), end, today));
        }
        return total;
    }
}
