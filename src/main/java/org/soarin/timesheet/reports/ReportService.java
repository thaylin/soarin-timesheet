package org.soarin.timesheet.reports;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.PersonKind;
import org.soarin.timesheet.student.StudentRepository;
import org.soarin.timesheet.student.StudentService;
import org.soarin.timesheet.time.ShopCalendar;
import org.soarin.timesheet.timelog.CloseReason;
import org.soarin.timesheet.timelog.TimeEntry;
import org.soarin.timesheet.timelog.TimeEntryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Builds the admin reports: team time, daily attendance, roster, and one student's entries.
 *
 * <h2>How time is counted (the same everywhere in the app)</h2>
 * <ul>
 *   <li>Each entry's time is split into shop days (midnight to midnight, America/New_York) with
 *       {@link ShopCalendar#overlapWithDay}, so a late session crossing midnight counts partly on each
 *       day - exactly like the kiosk's "today's hours" and the admin timesheet.</li>
 *   <li>Only the part inside the report's range counts.</li>
 *   <li>An entry that is still open counts up to "now".</li>
 * </ul>
 *
 * <p>Everything here is read-only ({@code @Transactional(readOnly = true)}). Required shop time and
 * mentor time aren't here yet: they need hour requirements/groups and mentor records first (see
 * {@code docs/ARCHITECTURE.md}).
 */
@Service
public class ReportService {

    /**
     * One student's line in the team time report.
     *
     * @param total       time in the range
     * @param daysPresent shop days in the range with any time
     * @param visits      entries overlapping the range
     * @param needsReview of those, how many still need admin review (so the total may be off)
     * @param lastSignIn  most recent sign-in in the range, or null
     */
    public record StudentTotals(Student student, Duration total, int daysPresent, int visits,
                                int needsReview, Instant lastSignIn) {
    }

    /**
     * The team time report. Rows: every active student (even with no time - that's useful to see),
     * plus any inactive student who has time in the range; sorted by last name, first name.
     */
    public record TeamTimeReport(ReportRange range, List<StudentTotals> rows, Duration total,
                                 int studentsWithTime, int visits, int needsReview) {

        /** Average time per student who came at least once (zero if nobody came). */
        public Duration averagePerAttendingStudent() {
            return studentsWithTime == 0 ? Duration.ZERO : total.dividedBy(studentsWithTime);
        }
    }

    /**
     * One day of the daily attendance report.
     *
     * @param date            the shop day
     * @param studentsPresent how many different students had time that day
     * @param total           everyone's time added up for that day
     * @param present         who came, sorted by last name then first name (the page links each name
     *                        to that student's timesheet for the day - GitHub issue #32). Same size as
     *                        {@code studentsPresent}.
     */
    public record DailyTotal(LocalDate date, int studentsPresent, Duration total, List<Student> present) {

        /** Makes the list read-only, so a template or caller can't change the report by accident. */
        public DailyTotal {
            present = List.copyOf(present);
        }
    }

    /**
     * Daily attendance: every day in the range (including empty days), oldest first. The admin page
     * and CSV re-sort these (newest first by default, see {@code ReportColumns.DAILY}).
     */
    public record DailyReport(ReportRange range, List<DailyTotal> days, Duration total, int busiestDayStudents) {
    }

    /** One entry for a student's individual time export. */
    public record EntryLine(LocalDate date, Instant signedInAt, Instant signedOutAt, Duration counted,
                            CloseReason closeReason, boolean needsReview) {
    }

    /** Last name, then first name, ignoring upper/lower case - the usual order for people in reports. */
    public static final Comparator<Student> BY_NAME =
            Comparator.comparing((Student s) -> s.getLastName().toLowerCase(Locale.ROOT))
                    .thenComparing(s -> s.getFirstName().toLowerCase(Locale.ROOT));

    private final TimeEntryRepository entries;
    private final StudentRepository students;
    private final StudentService studentService;
    private final ShopCalendar calendar;
    private final Clock clock;

    public ReportService(TimeEntryRepository entries, StudentRepository students, StudentService studentService,
                         ShopCalendar calendar, Clock clock) {
        this.entries = entries;
        this.students = students;
        this.studentService = studentService;
        this.calendar = calendar;
        this.clock = clock;
    }

    /** Today's shop date (for default ranges and presets). */
    public LocalDate today() {
        return calendar.shopDate(clock.instant());
    }

    // ---- team time --------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public TeamTimeReport teamTime(ReportRange range) {
        return teamTime(range, PersonKind.STUDENT);
    }

    /**
     * Team time for students or for mentors ("Mentor time"). Rows: every active person of that kind
     * (even with no time) plus inactive ones who have time in the range.
     */
    @Transactional(readOnly = true)
    public TeamTimeReport teamTime(ReportRange range, PersonKind kind) {
        Map<Long, Accumulator> byStudent = new HashMap<>();
        Map<Long, Student> studentsById = new HashMap<>();
        for (Student s : studentService.search("", StudentService.Filter.ACTIVE, kind)) {
            studentsById.put(s.getId(), s);
            byStudent.put(s.getId(), new Accumulator());
        }

        forEachEntryDay(range, kind, (entry, day, part) -> {
            Student s = entry.getStudent();
            studentsById.putIfAbsent(s.getId(), s);
            byStudent.computeIfAbsent(s.getId(), id -> new Accumulator()).addTime(day, part);
        }, entry -> {
            Student s = entry.getStudent();
            studentsById.putIfAbsent(s.getId(), s);
            byStudent.computeIfAbsent(s.getId(), id -> new Accumulator()).addVisit(entry);
        });

        List<StudentTotals> rows = new ArrayList<>();
        Duration total = Duration.ZERO;
        int withTime = 0;
        int visits = 0;
        int needsReview = 0;
        for (Map.Entry<Long, Accumulator> e : byStudent.entrySet()) {
            Accumulator a = e.getValue();
            rows.add(new StudentTotals(studentsById.get(e.getKey()), a.total, a.days.size(), a.visits,
                    a.needsReview, a.lastSignIn));
            total = total.plus(a.total);
            withTime += a.total.isZero() ? 0 : 1;
            visits += a.visits;
            needsReview += a.needsReview;
        }
        rows.sort(Comparator.comparing(StudentTotals::student, BY_NAME));
        return new TeamTimeReport(range, rows, total, withTime, visits, needsReview);
    }

    // ---- daily attendance -------------------------------------------------------------------

    @Transactional(readOnly = true)
    public DailyReport daily(ReportRange range) {
        // For each day: the students present, keyed by internal id so someone with two visits on
        // one day is only counted (and listed) once.
        Map<LocalDate, Map<Long, Student>> present = new TreeMap<>();
        Map<LocalDate, Duration> totals = new TreeMap<>();
        forEachEntryDay(range, PersonKind.STUDENT, (entry, day, part) -> {
            present.computeIfAbsent(day, d -> new HashMap<>()).putIfAbsent(entry.getStudent().getId(), entry.getStudent());
            totals.merge(day, part, Duration::plus);
        }, entry -> { });

        List<DailyTotal> days = new ArrayList<>();
        Duration total = Duration.ZERO;
        int busiest = 0;
        for (LocalDate day = range.from(); !day.isAfter(range.to()); day = day.plusDays(1)) {
            List<Student> who = new ArrayList<>(present.getOrDefault(day, Map.of()).values());
            who.sort(BY_NAME);
            int count = who.size();
            Duration dayTotal = totals.getOrDefault(day, Duration.ZERO);
            days.add(new DailyTotal(day, count, dayTotal, who));
            total = total.plus(dayTotal);
            busiest = Math.max(busiest, count);
        }
        return new DailyReport(range, days, total, busiest);
    }

    // ---- roster -----------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<Student> roster(StudentService.Filter filter) {
        return studentService.search("", filter);
    }

    // ---- one student ------------------------------------------------------------------------

    /**
     * A student's entries overlapping the range, oldest first, each with the time counted inside the
     * range. {@code date} is the shop day the entry started.
     */
    @Transactional(readOnly = true)
    public List<EntryLine> studentEntries(long studentId, ReportRange range) {
        students.findById(studentId).orElseThrow(() -> new ReportException("Student not found."));
        Instant now = clock.instant();
        Instant rangeStart = calendar.startOfDay(range.from());
        Instant rangeEnd = calendar.endOfDay(range.to());
        List<EntryLine> lines = new ArrayList<>();
        for (TimeEntry entry : entries.findOverlapping(studentId, rangeStart, rangeEnd)) {
            Instant end = entry.isOpen() ? now : entry.getSignedOutAt();
            Instant from = entry.getSignedInAt().isAfter(rangeStart) ? entry.getSignedInAt() : rangeStart;
            Instant to = end.isBefore(rangeEnd) ? end : rangeEnd;
            Duration counted = to.isAfter(from) ? Duration.between(from, to) : Duration.ZERO;
            lines.add(new EntryLine(calendar.shopDate(entry.getSignedInAt()), entry.getSignedInAt(),
                    entry.getSignedOutAt(), counted, entry.getCloseReason(), entry.isNeedsReview()));
        }
        lines.sort(Comparator.comparing(EntryLine::signedInAt));
        return lines;
    }

    // ---- shared counting --------------------------------------------------------------------

    /** Receives one entry's time on one shop day (only days inside the range, only non-zero parts). */
    @FunctionalInterface
    private interface DayPart {
        void accept(TimeEntry entry, LocalDate day, Duration part);
    }

    @FunctionalInterface
    private interface EntryVisit {
        void accept(TimeEntry entry);
    }

    /**
     * Loads every entry overlapping the range (students included, one query) and reports, for each,
     * the visit and each day's share of its time inside the range. Only the days an entry actually
     * spans are looked at, so long ranges stay fast.
     */
    private void forEachEntryDay(ReportRange range, PersonKind kind, DayPart onDayPart, EntryVisit onVisit) {
        Instant now = clock.instant();
        Instant rangeStart = calendar.startOfDay(range.from());
        Instant rangeEnd = calendar.endOfDay(range.to());
        for (TimeEntry entry : entries.findAllOverlappingWithStudents(rangeStart, rangeEnd)) {
            if (entry.getStudent().getKind() != kind) {
                continue; // students and mentors are always counted separately
            }
            onVisit.accept(entry);
            Instant end = entry.isOpen() ? now : entry.getSignedOutAt();
            LocalDate firstDay = max(calendar.shopDate(entry.getSignedInAt()), range.from());
            LocalDate lastDay = min(calendar.shopDate(end), range.to());
            for (LocalDate day = firstDay; !day.isAfter(lastDay); day = day.plusDays(1)) {
                Duration part = calendar.overlapWithDay(entry.getSignedInAt(), end, day);
                if (!part.isZero()) {
                    onDayPart.accept(entry, day, part);
                }
            }
        }
    }

    private static LocalDate max(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }

    /** Running totals for one student while building the team report. */
    private static final class Accumulator {
        private Duration total = Duration.ZERO;
        private final Set<LocalDate> days = new HashSet<>();
        private int visits;
        private int needsReview;
        private Instant lastSignIn;

        void addTime(LocalDate day, Duration part) {
            total = total.plus(part);
            days.add(day);
        }

        void addVisit(TimeEntry entry) {
            visits++;
            if (entry.isNeedsReview()) {
                needsReview++;
            }
            if (lastSignIn == null || entry.getSignedInAt().isAfter(lastSignIn)) {
                lastSignIn = entry.getSignedInAt();
            }
        }
    }
}
