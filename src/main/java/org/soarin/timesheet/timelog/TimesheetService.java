package org.soarin.timesheet.timelog;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentRepository;
import org.soarin.timesheet.time.ShopCalendar;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only views of the time log for the admin area: a student's timesheet by day, entries
 * waiting for review, who's signed in right now, and change history. (Changes go through
 * {@link TimesheetCorrectionService}.)
 *
 * <p>All day maths uses {@link ShopCalendar}, exactly like the kiosk's "today's hours", so the
 * numbers on the admin pages always match what students see.
 */
@Service
public class TimesheetService {

    /** Longest date range one timesheet page shows (keeps pages fast on the Pi). */
    public static final int MAX_RANGE_DAYS = 92;

    /** How many days a student's timesheet shows when no range is chosen. */
    public static final int DEFAULT_RANGE_DAYS = 14;

    /**
     * One entry as shown in a timesheet.
     *
     * @param signedOutAt     null while the student is still signed in
     * @param length          sign-in to sign-out (or to "now" if still signed in)
     * @param signedInByName  they typed their name at the kiosk to sign in (not badge/ID)
     * @param signedOutByName ...and/or to sign out
     */
    public record EntryRow(Long id, Instant signedInAt, Instant signedOutAt, CloseReason closeReason,
                           boolean needsReview, Duration length, boolean signedInByName, boolean signedOutByName) {

        public boolean open() {
            return signedOutAt == null;
        }
    }

    /**
     * One shop day of a timesheet.
     *
     * @param entries entries that <em>started</em> on this day
     * @param total   time counted for this day - entries crossing midnight are split between days,
     *                exactly like the kiosk's "today's hours"
     */
    public record Day(LocalDate date, List<EntryRow> entries, Duration total) {
    }

    /**
     * A student's timesheet for a date range. Days are newest first; days with no time are left
     * out.
     */
    public record StudentTimesheet(Student student, LocalDate from, LocalDate to, List<Day> days, Duration total) {
    }

    private final TimeEntryRepository entries;
    private final TimeEntryAuditRepository audits;
    private final StudentRepository students;
    private final ShopCalendar calendar;
    private final Clock clock;

    public TimesheetService(TimeEntryRepository entries, TimeEntryAuditRepository audits,
                            StudentRepository students, ShopCalendar calendar, Clock clock) {
        this.entries = entries;
        this.audits = audits;
        this.students = students;
        this.calendar = calendar;
        this.clock = clock;
    }

    /** Today's date in the shop's time zone (used for default ranges and form defaults). */
    public LocalDate today() {
        return calendar.shopDate(clock.instant());
    }

    /**
     * Builds a student's timesheet.
     *
     * @param from first shop day to include, or null for {@value #DEFAULT_RANGE_DAYS} days ago
     * @param to   last shop day to include, or null for today
     * @throws TimesheetException if the student doesn't exist or the range is backwards / too long
     */
    @Transactional(readOnly = true)
    public StudentTimesheet forStudent(long studentId, LocalDate from, LocalDate to) {
        Student student = students.findById(studentId)
                .orElseThrow(() -> new TimesheetException("Student not found."));
        LocalDate last = to != null ? to : today();
        LocalDate first = from != null ? from : last.minusDays(DEFAULT_RANGE_DAYS - 1);
        if (first.isAfter(last)) {
            throw new TimesheetException("The start date must be on or before the end date.");
        }
        if (ChronoUnit.DAYS.between(first, last) + 1 > MAX_RANGE_DAYS) {
            throw new TimesheetException("Please choose a range of at most " + MAX_RANGE_DAYS + " days.");
        }

        Instant now = clock.instant();
        List<TimeEntry> found = entries.findOverlapping(studentId, calendar.startOfDay(first), calendar.endOfDay(last));

        // Group entries under the day they started (entries that started before the range go
        // under its first day), and add up how much of each entry falls on each day.
        Map<LocalDate, List<EntryRow>> rowsByDay = new TreeMap<>(Comparator.reverseOrder());
        Map<LocalDate, Duration> totalByDay = new TreeMap<>(Comparator.reverseOrder());
        for (TimeEntry entry : found) {
            Instant end = entry.isOpen() ? now : entry.getSignedOutAt();
            LocalDate startDay = calendar.shopDate(entry.getSignedInAt());
            LocalDate groupDay = startDay.isBefore(first) ? first : startDay;
            rowsByDay.computeIfAbsent(groupDay, d -> new ArrayList<>()).add(new EntryRow(
                    entry.getId(), entry.getSignedInAt(), entry.getSignedOutAt(), entry.getCloseReason(),
                    entry.isNeedsReview(), Duration.between(entry.getSignedInAt(), end),
                    entry.isSignedInByName(), entry.isSignedOutByName()));
            for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
                Duration part = calendar.overlapWithDay(entry.getSignedInAt(), end, day);
                if (!part.isZero()) {
                    totalByDay.merge(day, part, Duration::plus);
                    rowsByDay.computeIfAbsent(day, d -> new ArrayList<>());
                }
            }
        }

        List<Day> days = new ArrayList<>();
        Duration total = Duration.ZERO;
        for (Map.Entry<LocalDate, List<EntryRow>> day : rowsByDay.entrySet()) {
            List<EntryRow> rows = day.getValue();
            rows.sort(Comparator.comparing(EntryRow::signedInAt));
            Duration dayTotal = totalByDay.getOrDefault(day.getKey(), Duration.ZERO);
            days.add(new Day(day.getKey(), rows, dayTotal));
            total = total.plus(dayTotal);
        }
        return new StudentTimesheet(student, first, last, days, total);
    }

    /** Entries flagged for review (e.g. midnight auto sign-outs), oldest first, students loaded. */
    @Transactional(readOnly = true)
    public List<TimeEntry> needingReview() {
        return entries.findNeedingReview();
    }

    /** Everyone currently signed in, students loaded. */
    @Transactional(readOnly = true)
    public List<TimeEntry> signedInNow() {
        return entries.findOpenWithStudents();
    }

    /** One entry with its student loaded (for the edit page). */
    @Transactional(readOnly = true)
    public TimeEntry entry(long entryId) {
        TimeEntry entry = entries.findById(entryId)
                .orElseThrow(() -> new TimesheetException("Time entry not found."));
        entry.getStudent().getFirstName(); // load the student while the transaction is open
        return entry;
    }

    /** History of one entry, newest first. */
    @Transactional(readOnly = true)
    public List<TimeEntryAudit> historyOfEntry(long entryId) {
        return audits.findByTimeEntryIdOrderByCreatedAtDescIdDesc(entryId);
    }

    /** The latest changes to any of a student's entries, newest first. */
    @Transactional(readOnly = true)
    public List<TimeEntryAudit> historyOfStudent(long studentId) {
        return audits.findTop50ByStudentIdOrderByCreatedAtDescIdDesc(studentId);
    }
}
