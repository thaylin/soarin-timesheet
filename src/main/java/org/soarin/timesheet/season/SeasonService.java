package org.soarin.timesheet.season;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.soarin.timesheet.groups.StudentGroup;
import org.soarin.timesheet.reports.ReportRange;
import org.soarin.timesheet.reports.ReportService;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentRepository;
import org.soarin.timesheet.time.ShopCalendar;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The season and required shop time.
 *
 * <h2>The rules</h2>
 * <ul>
 *   <li>There is <b>one season for everyone</b>: a start and end date set on the Settings page
 *       (at most {@value ReportRange#MAX_DAYS} days long).</li>
 *   <li>A student's <b>requirement</b> is the <b>highest</b> required hours of the groups they're in.
 *       Being in two groups never adds up to more than the strictest one. No groups (or only
 *       0-hour groups) = no requirement.</li>
 *   <li><b>Done</b> = their shop time from the season start up to today (or the season end, if
 *       it's over), counted exactly like everywhere else ({@link ReportService}).</li>
 *   <li><b>On track</b> compares "done" with where they'd be if they spread the requirement evenly
 *       over the season: halfway through the season, on track means at least half the hours.</li>
 * </ul>
 *
 * <h2>The kiosk line</h2>
 * {@link #kioskProgressFor} returns a student's progress for the kiosk only when an admin has
 * turned that on, the season is under way, and the student has a requirement. Otherwise the kiosk
 * shows nothing extra.
 */
@Service
public class SeasonService {

    private static final Logger log = LoggerFactory.getLogger(SeasonService.class);

    /** Where a student stands against their requirement. */
    public enum Status {
        MET("Met"),
        ON_TRACK("On track"),
        BEHIND("Behind"),
        NOT_STARTED("Season not started"),
        NO_REQUIREMENT("No requirement");

        private final String label;

        Status(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** One student's progress, as shown on the kiosk. */
    public record SeasonProgress(String seasonName, Duration done, Duration required, Duration remaining) {

        public boolean met() {
            return remaining.isZero();
        }
    }

    /**
     * One student's line in the required shop time report.
     *
     * @param required      zero means no requirement
     * @param expectedByNow how much they'd have done by today at an even pace
     */
    public record RequirementRow(Student student, List<String> groupNames, Duration required, Duration done,
                                 Duration remaining, Duration expectedByNow, Status status) {
    }

    /** The required shop time report (active students, sorted by last name). */
    public record RequirementReport(ShopSettings season, LocalDate asOf, List<RequirementRow> rows) {

        public long count(Status status) {
            return rows.stream().filter(r -> r.status() == status).count();
        }

        // Convenience counts for the template (Thymeleaf can't easily name enum constants).
        public long metCount() {
            return count(Status.MET);
        }

        public long onTrackCount() {
            return count(Status.ON_TRACK);
        }

        public long behindCount() {
            return count(Status.BEHIND);
        }
    }

    private final ShopSettingsRepository settingsRepository;
    private final StudentRepository students;
    private final ReportService reports;
    private final ShopCalendar calendar;
    private final Clock clock;

    public SeasonService(ShopSettingsRepository settingsRepository, StudentRepository students,
                         ReportService reports, ShopCalendar calendar, Clock clock) {
        this.settingsRepository = settingsRepository;
        this.students = students;
        this.reports = reports;
        this.calendar = calendar;
        this.clock = clock;
    }

    // ---- settings ---------------------------------------------------------------------------

    /** The one settings row (created by migration V5). */
    @Transactional(readOnly = true)
    public ShopSettings settings() {
        return load();
    }

    /** Sets the season name and dates. Both dates are required; at most a year long. */
    @Transactional
    public void updateSeason(String name, LocalDate start, LocalDate end, String actorUsername) {
        String cleanName = name == null || name.isBlank() ? null : name.strip();
        if (cleanName != null && cleanName.length() > 60) {
            throw new SeasonException("The season name can be at most 60 characters.");
        }
        if (start == null || end == null) {
            throw new SeasonException("Please enter both the season start and end dates.");
        }
        if (end.isBefore(start)) {
            throw new SeasonException("The season end must be on or after its start.");
        }
        if (ChronoUnit.DAYS.between(start, end) + 1 > ReportRange.MAX_DAYS) {
            throw new SeasonException("A season can be at most " + ReportRange.MAX_DAYS + " days long.");
        }
        load().setSeason(cleanName, start, end);
        log.info("Admin '{}' set the season to {} - {}", actorUsername, start, end);
    }

    /** Turns the kiosk's season-progress line on or off. */
    @Transactional
    public void setKioskShowsSeasonProgress(boolean show, String actorUsername) {
        load().setKioskShowsSeasonProgress(show);
        log.info("Admin '{}' turned the kiosk season progress {}", actorUsername, show ? "on" : "off");
    }

    /** Allows or stops signing in by typing a full name at the kiosk (see KioskService). */
    @Transactional
    public void setKioskNameEntry(boolean allowed, String actorUsername) {
        load().setKioskNameEntry(allowed);
        log.info("Admin '{}' turned kiosk name entry {}", actorUsername, allowed ? "on" : "off");
    }

    /** True if people may type their full name at the kiosk. */
    @Transactional(readOnly = true)
    public boolean kioskNameEntryAllowed() {
        return load().isKioskNameEntry();
    }

    // ---- requirements -----------------------------------------------------------------------

    /**
     * The highest required time of the student's groups (zero = no requirement).
     *
     * <p>Mentors always get zero, even when they're assigned to groups as group mentors (issue #46):
     * "their time doesn't count toward the group". Checking here, in the one place requirements are
     * worked out, covers the kiosk's season line and the required shop time report alike.
     */
    public static Duration requirementFor(Student student) {
        if (student.isMentor()) {
            return Duration.ZERO;
        }
        return student.getGroups().stream()
                .map(StudentGroup::requiredTime)
                .max(Comparator.naturalOrder())
                .orElse(Duration.ZERO);
    }

    /**
     * The student's season progress for the kiosk, or empty if the kiosk shouldn't show it: the
     * setting is off, no season is set, today is outside the season, or they have no requirement.
     * Must be called inside a transaction (it reads the student's groups).
     */
    @Transactional(readOnly = true)
    public Optional<SeasonProgress> kioskProgressFor(Student student) {
        ShopSettings settings = load();
        if (!settings.isKioskShowsSeasonProgress() || !settings.hasSeason()) {
            return Optional.empty();
        }
        LocalDate today = today();
        if (today.isBefore(settings.getSeasonStart()) || today.isAfter(settings.getSeasonEnd())) {
            return Optional.empty();
        }
        Duration required = requirementFor(student);
        if (required.isZero()) {
            return Optional.empty();
        }
        Duration done = reports.studentEntries(student.getId(), new ReportRange(settings.getSeasonStart(), today))
                .stream()
                .map(ReportService.EntryLine::counted)
                .reduce(Duration.ZERO, Duration::plus);
        return Optional.of(new SeasonProgress(settings.seasonLabel(), done, required, remaining(required, done)));
    }

    /**
     * The required shop time report for every active student.
     *
     * @throws SeasonException if no season has been set yet
     */
    @Transactional(readOnly = true)
    public RequirementReport requirementReport() {
        ShopSettings season = load();
        if (!season.hasSeason()) {
            throw new SeasonException("Set the season dates on the Settings page first.");
        }
        LocalDate today = today();
        LocalDate start = season.getSeasonStart();
        LocalDate end = season.getSeasonEnd();
        boolean started = !today.isBefore(start);
        LocalDate countUntil = today.isAfter(end) ? end : today;

        // Everyone's time so far this season, in one pass (same counting as the team time report).
        Map<Long, Duration> doneById = new HashMap<>();
        if (started) {
            for (ReportService.StudentTotals totals : reports.teamTime(new ReportRange(start, countUntil)).rows()) {
                doneById.put(totals.student().getId(), totals.total());
            }
        }

        long seasonDays = ChronoUnit.DAYS.between(start, end) + 1;
        long elapsedDays = started ? ChronoUnit.DAYS.between(start, countUntil) + 1 : 0;

        List<RequirementRow> rows = new ArrayList<>();
        for (Student s : students.findActiveWithGroups()) {
            Duration required = requirementFor(s);
            Duration done = doneById.getOrDefault(s.getId(), Duration.ZERO);
            Duration expected = required.multipliedBy(elapsedDays).dividedBy(seasonDays);
            List<String> groupNames = s.getGroups().stream()
                    .map(StudentGroup::getName)
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .toList();
            rows.add(new RequirementRow(s, groupNames, required, done, remaining(required, done), expected,
                    status(required, done, expected, started)));
        }
        rows.sort(Comparator.comparing((RequirementRow r) -> r.student().getLastName().toLowerCase(Locale.ROOT))
                .thenComparing(r -> r.student().getFirstName().toLowerCase(Locale.ROOT)));
        return new RequirementReport(season, countUntil, rows);
    }

    static Status status(Duration required, Duration done, Duration expected, boolean started) {
        if (required.isZero()) {
            return Status.NO_REQUIREMENT;
        }
        if (done.compareTo(required) >= 0) {
            return Status.MET;
        }
        if (!started) {
            return Status.NOT_STARTED;
        }
        return done.compareTo(expected) >= 0 ? Status.ON_TRACK : Status.BEHIND;
    }

    private static Duration remaining(Duration required, Duration done) {
        Duration left = required.minus(done);
        return left.isNegative() ? Duration.ZERO : left;
    }

    private LocalDate today() {
        return calendar.shopDate(clock.instant());
    }

    private ShopSettings load() {
        return settingsRepository.findById(ShopSettings.ID)
                .orElseThrow(() -> new IllegalStateException("shop_settings row missing - did migration V5 run?"));
    }
}
