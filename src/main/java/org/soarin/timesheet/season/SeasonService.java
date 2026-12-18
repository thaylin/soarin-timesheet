package org.soarin.timesheet.season;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
 * Seasons and required shop time (issue #48).
 *
 * <h2>The rules</h2>
 * <ul>
 *   <li>Admins keep a <b>list of seasons</b> (Settings &rarr; Seasons). Each has a name, a
 *       {@link SeasonType type}, and start/end dates - at most {@value ReportRange#MAX_DAYS} days.
 *       <b>Seasons may not overlap</b>; gaps (e.g. the summer) are fine. A season is
 *       <b>active</b> when today is between its dates, so at most one is active.</li>
 *   <li>Each season has its own hours as "from year N and up" {@link HourRule rules}. A student's
 *       <b>requirement</b> is the rule with the highest N not above their years of service
 *       <em>for that season</em> - frozen per season by {@link SeasonYearsService}. Groups no
 *       longer carry hours: they only describe the team.</li>
 *   <li>A student whose years of service is "Not set" gets the separate status
 *       {@link Status#YEARS_NOT_SET} (not "No requirement"), so it gets noticed and fixed.</li>
 *   <li><b>Done</b> = all of the student's shop time from the season start up to today (or the
 *       season end, if it's over), counted exactly like everywhere else ({@link ReportService}).</li>
 *   <li><b>On track</b> compares "done" with where they'd be if they spread the requirement evenly
 *       over the season: halfway through the season, on track means at least half the hours.</li>
 * </ul>
 *
 * <h2>The kiosk line</h2>
 * {@link #kioskProgressFor} returns a student's progress for the kiosk only when an admin has
 * turned that on, a season is active, and the student has a requirement in it. Otherwise the kiosk
 * shows nothing extra.
 */
@Service
public class SeasonService {

    private static final Logger log = LoggerFactory.getLogger(SeasonService.class);

    /** Highest hours a rule may require (the database allows up to 1000 h). */
    public static final BigDecimal MAX_REQUIRED_HOURS = BigDecimal.valueOf(1000);

    /** Where a student stands against their requirement. */
    public enum Status {
        MET("Met"),
        ON_TRACK("On track"),
        BEHIND("Behind"),
        NOT_STARTED("Season not started"),
        YEARS_NOT_SET("Years of service not set"),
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
     * @param yearsOfService the years of service that count for this season (frozen), or null = Not set
     * @param required       zero means no requirement
     * @param expectedByNow  how much they'd have done by today at an even pace
     */
    public record RequirementRow(Student student, List<String> groupNames, Integer yearsOfService, Duration required,
                                 Duration done, Duration remaining, Duration expectedByNow, Status status) {

        /** True if there's a number to show in the Required / Remaining / Expected columns. */
        public boolean hasRequirement() {
            return !required.isZero();
        }
    }

    /** The required shop time report for one season (active students, sorted by last name). */
    public record RequirementReport(Season season, boolean active, LocalDate asOf, List<RequirementRow> rows) {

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

        public long yearsNotSetCount() {
            return count(Status.YEARS_NOT_SET);
        }
    }

    /** One row typed into the season's hours form (either part may be blank). */
    public record HourRuleInput(String fromYear, String hours) {
    }

    private final ShopSettingsRepository settingsRepository;
    private final SeasonRepository seasons;
    private final SeasonYearsService years;
    private final StudentRepository students;
    private final ReportService reports;
    private final ShopCalendar calendar;
    private final Clock clock;

    public SeasonService(ShopSettingsRepository settingsRepository, SeasonRepository seasons, SeasonYearsService years,
                         StudentRepository students, ReportService reports, ShopCalendar calendar, Clock clock) {
        this.settingsRepository = settingsRepository;
        this.seasons = seasons;
        this.years = years;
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

    // ---- the seasons list --------------------------------------------------------------------

    /** Every season, newest first. */
    @Transactional(readOnly = true)
    public List<Season> all() {
        return seasons.findAllByOrderByStartDateDesc();
    }

    @Transactional(readOnly = true)
    public Season get(long id) {
        return seasons.findById(id).orElseThrow(() -> new SeasonException("Season not found."));
    }

    /** The season that includes today, if any. */
    @Transactional(readOnly = true)
    public Optional<Season> active() {
        return seasons.findContaining(today());
    }

    /** Adds a season (checked: name, type, dates, at most a year, no overlap). */
    @Transactional
    public Season create(String name, SeasonType type, LocalDate start, LocalDate end, String actorUsername) {
        String clean = validate(null, name, type, start, end);
        Season season = seasons.save(new Season(clean, type, start, end));
        log.info("Admin '{}' added season {} ({} - {})", actorUsername, season.getId(), start, end);
        years.freeze(season); // in case it's already under way
        return season;
    }

    /** Changes a season's name, type or dates (same checks as {@link #create}). */
    @Transactional
    public Season update(long id, String name, SeasonType type, LocalDate start, LocalDate end, String actorUsername) {
        Season season = get(id);
        String clean = validate(id, name, type, start, end);
        season.update(clean, type, start, end);
        log.info("Admin '{}' edited season {} ({} - {})", actorUsername, id, start, end);
        years.freeze(season);
        return season;
    }

    /**
     * Deletes a season, with its hours and frozen years of service (the database cascades).
     * Nobody's time is deleted - shop time isn't stored per season.
     */
    @Transactional
    public void delete(long id, String actorUsername) {
        seasons.delete(get(id));
        log.info("Admin '{}' deleted season {}", actorUsername, id);
    }

    /**
     * Replaces a season's hours rules. Blank rows are skipped. Each row needs a "from year" (1-12,
     * no repeats) and hours (0-1000, e.g. 40 or 7.5).
     */
    @Transactional
    public Season setRules(long id, List<HourRuleInput> inputs, String actorUsername) {
        Season season = get(id);
        List<HourRule> rules = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (HourRuleInput in : inputs) {
            String rawYear = in.fromYear() == null ? "" : in.fromYear().strip();
            String rawHours = in.hours() == null ? "" : in.hours().strip();
            if (rawYear.isEmpty() && rawHours.isEmpty()) {
                continue;
            }
            int fromYear = parseFromYear(rawYear);
            if (!seen.add(fromYear)) {
                throw new SeasonException("Year " + fromYear + " appears twice. Each row needs a different year.");
            }
            rules.add(new HourRule(fromYear, toMinutes(rawHours)));
        }
        season.replaceRules(rules);
        log.info("Admin '{}' set {} hours rules for season {}", actorUsername, rules.size(), id);
        return season;
    }

    /**
     * Copies the hours rules from the most recent <em>other</em> season of the same type (the one
     * that starts latest before this one; if there's none before it, the latest after it).
     *
     * @return the season the hours were copied from
     */
    @Transactional
    public Season copyRulesFromLastOfSameType(long id, String actorUsername) {
        Season season = get(id);
        if (season.getType() == SeasonType.NOT_SET) {
            throw new SeasonException("Choose this season's type (Off-season or Competition) first.");
        }
        List<Season> sameType = seasons.findByTypeOrderByStartDateDesc(season.getType()).stream()
                .filter(s -> !s.getId().equals(season.getId()))
                .toList();
        Season source = sameType.stream()
                .filter(s -> s.getStartDate().isBefore(season.getStartDate()))
                .findFirst()
                .or(() -> sameType.stream().findFirst())
                .orElseThrow(() -> new SeasonException("There is no other " + season.getType().label().toLowerCase(Locale.ROOT)
                        + " season to copy from."));
        if (!source.hasRules()) {
            throw new SeasonException("\"" + source.getName() + "\" has no hours to copy.");
        }
        season.replaceRules(source.getRules().stream().map(r -> new HourRule(r.getFromYear(), r.getRequiredMinutes())).toList());
        log.info("Admin '{}' copied hours from season {} to season {}", actorUsername, source.getId(), id);
        return source;
    }

    // ---- requirements -----------------------------------------------------------------------

    /**
     * The student's season progress for the kiosk, or empty if the kiosk shouldn't show it: the
     * setting is off, no season is active today, the student is a mentor, or they have no
     * requirement (including "years of service not set" - the kiosk never says that, it's for admins).
     */
    @Transactional(readOnly = true)
    public Optional<SeasonProgress> kioskProgressFor(Student student) {
        ShopSettings settings = load();
        if (!settings.isKioskShowsSeasonProgress() || student.isMentor()) {
            return Optional.empty();
        }
        LocalDate today = today();
        Optional<Season> active = seasons.findContaining(today);
        if (active.isEmpty()) {
            return Optional.empty();
        }
        Season season = active.get();
        Integer y = years.yearsFor(season, student);
        Duration required = y == null ? Duration.ZERO : season.requirementFor(y);
        if (required.isZero()) {
            return Optional.empty();
        }
        Duration done = reports.studentEntries(student.getId(), new ReportRange(season.getStartDate(), today))
                .stream()
                .map(ReportService.EntryLine::counted)
                .reduce(Duration.ZERO, Duration::plus);
        return Optional.of(new SeasonProgress(season.getName(), done, required, remaining(required, done)));
    }

    /**
     * The required shop time report for every active student.
     *
     * @param seasonId the season to show, or {@code null} for the active one
     * @throws SeasonException if {@code seasonId} is null and no season is active (the message says
     *                         so, and the page offers a list of seasons to pick from instead)
     */
    @Transactional
    public RequirementReport requirementReport(Long seasonId) {
        LocalDate today = today();
        Season season;
        if (seasonId == null) {
            season = seasons.findContaining(today).orElseThrow(() -> new SeasonException(seasons.count() == 0
                    ? "No seasons have been set up yet."
                    : "No season is active right now."));
        } else {
            season = get(seasonId);
        }
        // Opening the report is one of the moments years of service get recorded for the active
        // season (it does nothing for other seasons) - see SeasonYearsService.
        years.freeze(season);
        Map<Long, SeasonStudentYears> frozen = years.frozenRows(season);

        LocalDate start = season.getStartDate();
        LocalDate end = season.getEndDate();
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
            Integer y = SeasonYearsService.yearsFor(frozen, s);
            Duration required = y == null ? Duration.ZERO : season.requirementFor(y);
            Duration done = doneById.getOrDefault(s.getId(), Duration.ZERO);
            Duration expected = required.multipliedBy(elapsedDays).dividedBy(seasonDays);
            List<String> groupNames = s.getGroups().stream()
                    .map(StudentGroup::getName)
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .toList();
            Status status = y == null && season.hasRules()
                    ? Status.YEARS_NOT_SET
                    : status(required, done, expected, started);
            rows.add(new RequirementRow(s, groupNames, y, required, done, remaining(required, done), expected, status));
        }
        rows.sort(Comparator.comparing((RequirementRow r) -> r.student().getLastName().toLowerCase(Locale.ROOT))
                .thenComparing(r -> r.student().getFirstName().toLowerCase(Locale.ROOT)));
        return new RequirementReport(season, season.contains(today), countUntil, rows);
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

    // ---- helpers ----------------------------------------------------------------------------

    private String validate(Long id, String name, SeasonType type, LocalDate start, LocalDate end) {
        String clean = name == null ? "" : name.strip();
        if (clean.isEmpty() || clean.length() > 60) {
            throw new SeasonException("Please enter a season name (up to 60 characters).");
        }
        if (type == null) {
            throw new SeasonException("Please choose the season type.");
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
        for (Season other : seasons.findOverlapping(start, end)) {
            if (!other.getId().equals(id)) {
                throw new SeasonException("Those dates overlap \"" + other.getName() + "\" ("
                        + other.getStartDate() + " to " + other.getEndDate() + "). Seasons can't share any days.");
            }
        }
        return clean;
    }

    private static int parseFromYear(String raw) {
        try {
            int y = Integer.parseInt(raw);
            if (y >= Student.MIN_YEARS_OF_SERVICE && y <= Student.MAX_YEARS_OF_SERVICE) {
                return y;
            }
        } catch (NumberFormatException e) {
            // fall through to the message below
        }
        throw new SeasonException("\"From year\" must be a whole number from 1 to 12 on every row with hours.");
    }

    /** Hours text (e.g. "7.5") to whole minutes, after checking the range. */
    static int toMinutes(String rawHours) {
        BigDecimal hours;
        try {
            hours = new BigDecimal(rawHours);
        } catch (NumberFormatException e) {
            throw new SeasonException("Hours must be a number, like 40 or 7.5, on every row with a year.");
        }
        if (hours.signum() < 0 || hours.compareTo(MAX_REQUIRED_HOURS) > 0) {
            throw new SeasonException("Hours must be between 0 and " + MAX_REQUIRED_HOURS + ".");
        }
        return hours.multiply(BigDecimal.valueOf(60)).setScale(0, RoundingMode.HALF_UP).intValueExact();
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
