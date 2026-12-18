package org.soarin.timesheet.qualification;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.soarin.timesheet.reports.ReportRange;
import org.soarin.timesheet.reports.ReportService;
import org.soarin.timesheet.season.Season;
import org.soarin.timesheet.season.SeasonException;
import org.soarin.timesheet.season.SeasonService;
import org.soarin.timesheet.season.SeasonStudentYears;
import org.soarin.timesheet.season.SeasonType;
import org.soarin.timesheet.season.SeasonYearsService;
import org.soarin.timesheet.student.PersonKind;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentRepository;
import org.soarin.timesheet.time.ShopCalendar;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The competition qualification report (issue #49): did each student meet the <b>off-season</b>
 * hours that let them take part in the following <b>competition season</b>?
 *
 * <h2>The rules</h2>
 * <ul>
 *   <li><b>Pairing:</b> a Competition season is paired with the most recent <em>Off-season</em> that
 *       ends before the competition season starts (seasons of type "Not set" are ignored). No admin
 *       setup is needed beyond giving seasons their types.</li>
 *   <li><b>Requirement:</b> the off-season's hours for the student's years of service <em>in that
 *       off-season</em> (frozen - see {@link SeasonYearsService}), so pressing "Advance years of
 *       service" in between doesn't change the result.</li>
 *   <li><b>Results</b> (every one has a word, not only a colour, so it works printed in black and
 *       white and for colour-blind readers):
 *     <ul>
 *       <li>{@link Status#QUALIFIED} (green) - met the off-season hours, or the off-season had no
 *           requirement for them.</li>
 *       <li>{@link Status#IN_PROGRESS} (amber) - hours not met yet, but the off-season isn't over.</li>
 *       <li>{@link Status#NOT_QUALIFIED} (red) - the off-season is over and the hours weren't met.</li>
 *       <li>{@link Status#NEW_MEMBER} (grey) - added to the roster <em>after</em> the off-season ended,
 *           so they never had the chance. An admin decides.</li>
 *       <li>{@link Status#YEARS_NOT_SET} and {@link Status#NO_OFF_SEASON} (grey) - can't be worked out.</li>
 *     </ul></li>
 *   <li><b>Admin decisions</b> ({@link CompeteDecision}) override the calculation for one student and
 *       one competition season: "may compete" shows green, "not eligible" red, always with who decided,
 *       when, and a fixed reason. Any student can get one (for new members, illness, ...).</li>
 * </ul>
 *
 * <p><b>Privacy (FERPA):</b> a result is a judgement about a student, part of their education
 * record. The report is <b>admins only</b> (not even read-only mentors - see {@code SecurityConfig}),
 * it never appears on the kiosk, and logs never contain results, names or student IDs.
 */
@Service
public class QualificationService {

    private static final Logger log = LoggerFactory.getLogger(QualificationService.class);

    /** One result. {@code css} is the class the page uses for its colour. */
    public enum Status {
        QUALIFIED("Qualified", "qualified"),
        NOT_QUALIFIED("Not qualified", "not-qualified"),
        IN_PROGRESS("In progress", "in-progress"),
        NEW_MEMBER("New member: needs a decision", "new-member"),
        YEARS_NOT_SET("Years of service not set", "new-member"),
        NO_OFF_SEASON("No off-season to check", "new-member");

        private final String label;
        private final String css;

        Status(String label, String css) {
            this.label = label;
            this.css = css;
        }

        public String label() {
            return label;
        }

        public String css() {
            return css;
        }
    }

    /** What an admin can choose for one student (the form's drop-down). */
    public enum Choice {
        MAY_COMPETE_JOINED_LATE(true, CompeteReason.JOINED_DURING_COMPETITION, "May compete: joined during competition season"),
        MAY_COMPETE_ADMIN(true, CompeteReason.ADMIN_DECISION, "May compete: admin decision"),
        NOT_ELIGIBLE(false, CompeteReason.ADMIN_DECISION, "Not eligible: admin decision");

        private final boolean mayCompete;
        private final CompeteReason reason;
        private final String label;

        Choice(boolean mayCompete, CompeteReason reason, String label) {
            this.mayCompete = mayCompete;
            this.reason = reason;
            this.label = label;
        }

        public String label() {
            return label;
        }

        /** The choice matching a saved decision (for pre-selecting the drop-down). */
        static Choice of(CompeteDecision d) {
            if (!d.isMayCompete()) {
                return NOT_ELIGIBLE;
            }
            return d.getReason() == CompeteReason.JOINED_DURING_COMPETITION ? MAY_COMPETE_JOINED_LATE : MAY_COMPETE_ADMIN;
        }
    }

    /**
     * One student's line.
     *
     * @param yearsOfService years of service in the off-season (null = Not set)
     * @param required       off-season hours required (zero = none)
     * @param stillNeeded    hours still needed (zero once met)
     * @param calculated     the result from hours alone
     * @param decision       an admin decision, or null
     * @param shown          what the report shows: the decision if there is one, otherwise {@code calculated}
     */
    public record Row(Student student, Integer yearsOfService, Duration required, Duration done, Duration stillNeeded,
                      boolean newMember, Status calculated, CompeteDecision decision, Status shown) {

        /** The decision as a drop-down choice, or null. */
        public Choice choice() {
            return decision == null ? null : Choice.of(decision);
        }
    }

    /**
     * The report for one competition season.
     *
     * @param offSeason          the paired off-season, or null if none ends before it
     * @param offSeasonRunning   true while the paired off-season hasn't ended yet
     */
    public record Report(Season competition, Season offSeason, boolean offSeasonRunning, List<Row> rows) {

        public long count(Status status) {
            return rows.stream().filter(r -> r.shown() == status).count();
        }

        public long qualifiedCount() {
            return count(Status.QUALIFIED);
        }

        public long notQualifiedCount() {
            return count(Status.NOT_QUALIFIED);
        }

        public long inProgressCount() {
            return count(Status.IN_PROGRESS);
        }

        public long newMemberCount() {
            return count(Status.NEW_MEMBER);
        }
    }

    private final SeasonService seasons;
    private final SeasonYearsService years;
    private final CompeteDecisionRepository decisions;
    private final StudentRepository students;
    private final ReportService reports;
    private final ShopCalendar calendar;
    private final Clock clock;

    public QualificationService(SeasonService seasons, SeasonYearsService years, CompeteDecisionRepository decisions,
                                StudentRepository students, ReportService reports, ShopCalendar calendar, Clock clock) {
        this.seasons = seasons;
        this.years = years;
        this.decisions = decisions;
        this.students = students;
        this.reports = reports;
        this.calendar = calendar;
        this.clock = clock;
    }

    /** Every Competition season, newest first (the report's picker). */
    @Transactional(readOnly = true)
    public List<Season> competitionSeasons() {
        return seasons.all().stream().filter(s -> s.getType() == SeasonType.COMPETITION).toList();
    }

    /**
     * The competition season to show when none was picked: the active one; otherwise the next one
     * to start (the usual case during an off-season); otherwise the most recent one.
     */
    @Transactional(readOnly = true)
    public Optional<Season> defaultCompetition() {
        LocalDate today = today();
        List<Season> all = competitionSeasons();
        return all.stream().filter(s -> s.contains(today)).findFirst()
                .or(() -> all.stream().filter(s -> s.getStartDate().isAfter(today))
                        .min(Comparator.comparing(Season::getStartDate)))
                .or(() -> all.stream().findFirst());
    }

    /** The most recent Off-season that ends before {@code competition} starts, if any. */
    @Transactional(readOnly = true)
    public Optional<Season> pairedOffSeason(Season competition) {
        return seasons.all().stream()   // newest first
                .filter(s -> s.getType() == SeasonType.OFF_SEASON)
                .filter(s -> s.getEndDate().isBefore(competition.getStartDate()))
                .findFirst();
    }

    /**
     * The report for one competition season.
     *
     * @param competitionId a Competition season's id, or null for {@link #defaultCompetition()}
     * @throws SeasonException if there is no such competition season
     */
    @Transactional(readOnly = true)
    public Report report(Long competitionId) {
        Season competition = competitionId == null
                ? defaultCompetition().orElseThrow(() -> new SeasonException(
                        "Add a Competition season first (Settings → Seasons)."))
                : requireCompetition(competitionId);
        LocalDate today = today();
        Season off = pairedOffSeason(competition).orElse(null);

        Map<Long, CompeteDecision> decided = new HashMap<>();
        for (CompeteDecision d : decisions.findBySeasonId(competition.getId())) {
            decided.put(d.getStudentId(), d);
        }

        Map<Long, Duration> doneById = new HashMap<>();
        Map<Long, SeasonStudentYears> frozen = Map.of();
        boolean running = false;
        Instant newMemberFrom = null;
        if (off != null) {
            frozen = years.frozenRows(off);
            running = !today.isAfter(off.getEndDate());
            // Added on or after the day after the off-season ended = a new member.
            newMemberFrom = off.getEndDate().plusDays(1).atStartOfDay(calendar.zone()).toInstant();
            if (!today.isBefore(off.getStartDate())) {
                LocalDate until = running ? today : off.getEndDate();
                for (ReportService.StudentTotals t : reports.teamTime(new ReportRange(off.getStartDate(), until)).rows()) {
                    doneById.put(t.student().getId(), t.total());
                }
            }
        }

        List<Row> rows = new ArrayList<>();
        for (Student s : students.findByActiveTrueAndKind(PersonKind.STUDENT)) {
            Integer y = off == null ? null : SeasonYearsService.yearsFor(frozen, s);
            Duration required = off == null || y == null ? Duration.ZERO : off.requirementFor(y);
            Duration done = doneById.getOrDefault(s.getId(), Duration.ZERO);
            Duration stillNeeded = required.minus(done).isNegative() ? Duration.ZERO : required.minus(done);
            boolean newMember = newMemberFrom != null && s.getCreatedAt() != null && !s.getCreatedAt().isBefore(newMemberFrom);

            Status calculated;
            if (off == null) {
                calculated = Status.NO_OFF_SEASON;
            } else if (newMember) {
                calculated = Status.NEW_MEMBER;
            } else if (y == null && off.hasRules()) {
                calculated = Status.YEARS_NOT_SET;
            } else if (stillNeeded.isZero()) {
                calculated = Status.QUALIFIED;
            } else {
                calculated = running ? Status.IN_PROGRESS : Status.NOT_QUALIFIED;
            }
            CompeteDecision d = decided.get(s.getId());
            Status shown = d == null ? calculated : (d.isMayCompete() ? Status.QUALIFIED : Status.NOT_QUALIFIED);
            rows.add(new Row(s, y, required, done, stillNeeded, newMember, calculated, d, shown));
        }
        rows.sort(Comparator.comparing((Row r) -> r.student().getLastName().toLowerCase(Locale.ROOT))
                .thenComparing(r -> r.student().getFirstName().toLowerCase(Locale.ROOT)));
        return new Report(competition, off, running, rows);
    }

    /**
     * Records (or with {@code choice == null}, removes) an admin's decision for one student and one
     * competition season.
     */
    @Transactional
    public void decide(long competitionId, long studentId, Choice choice, String actorUsername) {
        Season competition = requireCompetition(competitionId);
        Student student = students.findById(studentId)
                .filter(s -> !s.isMentor())
                .orElseThrow(() -> new SeasonException("Student not found."));
        Optional<CompeteDecision> existing = decisions.findBySeasonIdAndStudentId(competition.getId(), student.getId());
        if (choice == null) {
            existing.ifPresent(decisions::delete);
        } else {
            CompeteDecision d = existing.orElseGet(() -> new CompeteDecision(competition.getId(), student.getId()));
            d.decide(choice.mayCompete, choice.reason, actorUsername, clock.instant());
            decisions.save(d);
        }
        // FERPA: no result, name or student ID in the log - just who acted and internal ids.
        log.info("Admin '{}' {} a compete decision (season {}, student id {})", actorUsername,
                choice == null ? "cleared" : "recorded", competition.getId(), student.getId());
    }

    private Season requireCompetition(long id) {
        Season season = seasons.get(id);
        if (season.getType() != SeasonType.COMPETITION) {
            throw new SeasonException("That season isn't a Competition season.");
        }
        return season;
    }

    private LocalDate today() {
        return calendar.shopDate(clock.instant());
    }
}
