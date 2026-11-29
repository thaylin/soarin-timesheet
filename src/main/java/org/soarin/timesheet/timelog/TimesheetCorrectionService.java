package org.soarin.timesheet.timelog;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentRepository;
import org.soarin.timesheet.time.ShopCalendar;
import org.soarin.timesheet.timelog.TimeEntryAudit.Times;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin corrections to the time log: add a missed entry, fix an entry's times, delete a mistaken
 * entry, or confirm a flagged entry as-is. <b>This is the only way the admin area changes time
 * entries</b>, so every rule and the audit trail live here.
 *
 * <h2>Rules</h2>
 * <ul>
 *   <li>A <b>reason</b> (3-500 characters) is required for every change except a plain confirm.</li>
 *   <li>Times are typed in <b>shop-local time</b> (America/New_York) and converted with
 *       {@link ShopCalendar#atShopTime} (which also settles daylight-saving edge cases).</li>
 *   <li>Sign-out must be <b>after</b> sign-in; neither may be in the <b>future</b>; one entry can't be
 *       longer than {@link #MAX_ENTRY_LENGTH} (split longer stretches into separate entries).</li>
 *   <li>Entries for a student may <b>not overlap</b> - otherwise time would be counted twice.</li>
 *   <li>An entry may be left <b>open</b> (still signed in) only if it is the student's current entry
 *       and started today. New entries added by hand are always complete.</li>
 * </ul>
 *
 * <h2>Audit trail</h2>
 * Every change writes one {@link TimeEntryAudit} row (before/after times, reason, admin, time)
 * in the same transaction - so either both the change and its history are saved, or neither.
 *
 * <h2>Concurrency</h2>
 * Each method row-locks the student first ({@link StudentRepository#findByIdForUpdate}), the
 * same lock the kiosk takes. So a correction and a kiosk scan for the same student wait for each
 * other instead of interleaving. {@code TimeEntry}'s optimistic lock is a second safety net.
 * Edits and deletes also carry the entry's version from when the admin opened the page, so a save
 * from an out-of-date page is refused ({@link StaleEntryException}) instead of overwriting a change
 * someone else made in the meantime.
 *
 * <p>Log lines name the admin and internal ids only - never student names or student IDs.
 */
@Service
public class TimesheetCorrectionService {

    private static final Logger log = LoggerFactory.getLogger(TimesheetCorrectionService.class);

    /** The longest a single entry may be. Anything longer is almost certainly a typo. */
    public static final Duration MAX_ENTRY_LENGTH = Duration.ofHours(24);

    public static final int MIN_REASON_LENGTH = 3;
    public static final int MAX_REASON_LENGTH = 500;

    /** Reason recorded for a confirm when the admin didn't type a note. */
    static final String DEFAULT_CONFIRM_REASON = "Confirmed as recorded";

    private final TimeEntryRepository entries;
    private final TimeEntryAuditRepository audits;
    private final StudentRepository students;
    private final ShopCalendar calendar;
    private final Clock clock;

    public TimesheetCorrectionService(TimeEntryRepository entries, TimeEntryAuditRepository audits,
                                      StudentRepository students, ShopCalendar calendar, Clock clock) {
        this.entries = entries;
        this.audits = audits;
        this.students = students;
        this.calendar = calendar;
        this.clock = clock;
    }

    /**
     * Adds an entry the student never scanned for (e.g. their badge was at home).
     *
     * @param signedIn  shop-local sign-in time (required)
     * @param signedOut shop-local sign-out time (required - hand-added entries are always complete)
     */
    @Transactional
    public TimeEntry addEntry(long studentId, LocalDateTime signedIn, LocalDateTime signedOut,
                              String reason, String actorUsername) {
        String why = requireReason(reason);
        if (signedIn == null || signedOut == null) {
            throw new TimesheetException("Enter both a sign-in and a sign-out time.");
        }
        Student student = lockStudent(studentId);
        Instant now = clock.instant();
        Instant in = calendar.atShopTime(signedIn);
        Instant out = calendar.atShopTime(signedOut);
        checkCompleteEntry(in, out, now);
        checkNoOverlap(student, -1L, in, out);

        TimeEntry entry = entries.save(TimeEntry.manual(student, in, out));
        record(entry, AuditAction.ADDED, null, Times.of(entry), why, actorUsername, now);
        log.info("Admin '{}' added time entry {} for student id {}", actorUsername, entry.getId(), student.getId());
        return entry;
    }

    /**
     * Changes an entry's times (e.g. sets the real sign-out time of a midnight auto sign-out).
     *
     * @param expectedVersion the entry's {@link TimeEntry#getVersion() version} when the admin opened
     *                        the edit page; if it has changed since, the edit is refused with
     *                        {@link StaleEntryException} instead of overwriting someone else's change
     * @param signedOut       the new sign-out time, or {@code null} to leave the entry open - allowed
     *                        only for the student's current entry that started today
     */
    @Transactional
    public TimeEntry editEntry(long entryId, int expectedVersion, LocalDateTime signedIn, LocalDateTime signedOut,
                               String reason, String actorUsername) {
        String why = requireReason(reason);
        if (signedIn == null) {
            throw new TimesheetException("Enter a sign-in time.");
        }
        TimeEntry entry = lockAndLoad(entryId);
        requireUnchangedSince(entry, expectedVersion);
        Instant now = clock.instant();
        Instant in = calendar.atShopTime(signedIn);
        Instant out = signedOut == null ? null : calendar.atShopTime(signedOut);

        if (out == null) {
            checkCanStayOpen(entry, in, now);
        } else {
            checkCompleteEntry(in, out, now);
        }
        // An open entry runs "until now" for the purpose of overlap checks.
        checkNoOverlap(entry.getStudent(), entry.getId(), in, out == null ? now : out);

        Times before = Times.of(entry);
        Times after = new Times(in, out);
        // The form shows times to the minute, so compare to the minute: re-saving an unchanged
        // form shouldn't count as an edit just because the original had seconds.
        if (sameMinute(before.signedInAt(), in) && sameMinute(before.signedOutAt(), out)) {
            throw new TimesheetException(entry.isNeedsReview()
                    ? "The times haven't changed. To accept them as they are, use \"Confirm\" instead."
                    : "The times haven't changed - nothing to save.");
        }
        entry.correct(in, out);
        record(entry, AuditAction.EDITED, before, after, why, actorUsername, now);
        log.info("Admin '{}' edited time entry {} (student id {})", actorUsername, entry.getId(),
                entry.getStudent().getId());
        return entry;
    }

    /**
     * Removes an entry recorded by mistake. Its history (including what it was) is kept.
     *
     * @param expectedVersion as for {@link #editEntry}: refuses to delete an entry someone else
     *                        changed after the page was opened
     */
    @Transactional
    public void deleteEntry(long entryId, int expectedVersion, String reason, String actorUsername) {
        String why = requireReason(reason);
        TimeEntry entry = lockAndLoad(entryId);
        requireUnchangedSince(entry, expectedVersion);
        record(entry, AuditAction.DELETED, Times.of(entry), null, why, actorUsername, clock.instant());
        entries.delete(entry);
        log.info("Admin '{}' deleted time entry {} (student id {})", actorUsername, entryId,
                entry.getStudent().getId());
    }

    /**
     * Accepts a flagged entry (e.g. a midnight auto sign-out) as recorded, without changing its
     * times. The note is optional.
     */
    @Transactional
    public void confirmEntry(long entryId, String note, String actorUsername) {
        String why = note == null || note.isBlank() ? DEFAULT_CONFIRM_REASON : requireReason(note);
        TimeEntry entry = lockAndLoad(entryId);
        if (!entry.isNeedsReview()) {
            throw new TimesheetException("This entry doesn't need review.");
        }
        Times times = Times.of(entry);
        entry.markReviewed();
        record(entry, AuditAction.CONFIRMED, times, times, why, actorUsername, clock.instant());
        log.info("Admin '{}' confirmed time entry {} (student id {})", actorUsername, entryId,
                entry.getStudent().getId());
    }

    // ---- rules -----------------------------------------------------------------------------

    /**
     * Refuses a change made from a page that is out of date.
     *
     * <p>Why this is needed on top of the row lock and {@code @Version}: those protect against two
     * saves happening <em>at the same moment</em>. But if admin A and admin B both open the edit page,
     * A saves, and B saves a minute later, B's request loads the entry fresh (already including A's
     * change), so neither protection notices - B would silently overwrite A. The edit page therefore
     * sends back the version it showed; after taking the lock we compare it with the current one.
     */
    private static void requireUnchangedSince(TimeEntry entry, int expectedVersion) {
        if (entry.getVersion() != expectedVersion) {
            throw new StaleEntryException();
        }
    }

    private void checkCompleteEntry(Instant in, Instant out, Instant now) {
        if (!out.isAfter(in)) {
            throw new TimesheetException("The sign-out time must be after the sign-in time.");
        }
        if (out.isAfter(now)) {
            throw new TimesheetException("Times can't be in the future.");
        }
        if (Duration.between(in, out).compareTo(MAX_ENTRY_LENGTH) > 0) {
            throw new TimesheetException("One entry can't be longer than 24 hours. Check the dates, "
                    + "or add separate entries for separate days.");
        }
    }

    private void checkCanStayOpen(TimeEntry entry, Instant in, Instant now) {
        if (!entry.isOpen()) {
            throw new TimesheetException("Please enter a sign-out time.");
        }
        if (in.isAfter(now)) {
            throw new TimesheetException("Times can't be in the future.");
        }
        if (!calendar.shopDate(in).equals(calendar.shopDate(now))) {
            throw new TimesheetException("Only an entry that started today can be left without a sign-out "
                    + "time. Please enter when they left.");
        }
    }

    private void checkNoOverlap(Student student, Long excludeEntryId, Instant from, Instant to) {
        if (entries.existsOtherOverlapping(student.getId(), excludeEntryId, from, to)) {
            throw new TimesheetException("These times overlap another entry for this student. "
                    + "Change or delete the other entry first.");
        }
    }

    private static boolean sameMinute(Instant a, Instant b) {
        if (a == null || b == null) {
            return a == b;
        }
        return a.truncatedTo(ChronoUnit.MINUTES).equals(b.truncatedTo(ChronoUnit.MINUTES));
    }

    private static String requireReason(String reason) {
        String why = reason == null ? "" : reason.strip();
        if (why.length() < MIN_REASON_LENGTH || why.length() > MAX_REASON_LENGTH) {
            throw new TimesheetException("Please give a short reason (" + MIN_REASON_LENGTH + "-"
                    + MAX_REASON_LENGTH + " characters), e.g. \"Forgot to scan out, left at 8 pm\".");
        }
        return why;
    }

    // ---- loading and locking ----------------------------------------------------------------

    private Student lockStudent(long studentId) {
        return students.findByIdForUpdate(studentId)
                .orElseThrow(() -> new TimesheetException("Student not found."));
    }

    /**
     * Locks the entry's student, <em>then</em> loads the entry. The order matters: loading the
     * entry after the lock means we see any change a kiosk scan committed while we waited.
     */
    private TimeEntry lockAndLoad(long entryId) {
        Long studentId = entries.findStudentIdOf(entryId)
                .orElseThrow(() -> new TimesheetException("Time entry not found."));
        lockStudent(studentId);
        return entries.findById(entryId)
                .orElseThrow(() -> new TimesheetException("Time entry not found."));
    }

    private void record(TimeEntry entry, AuditAction action, Times before, Times after,
                        String reason, String actorUsername, Instant at) {
        audits.save(new TimeEntryAudit(entry.getId(), entry.getStudent().getId(), action,
                before, after, reason, actorUsername, at));
    }
}
