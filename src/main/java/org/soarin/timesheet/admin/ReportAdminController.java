package org.soarin.timesheet.admin;

import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.soarin.timesheet.reports.ReportCsv;
import org.soarin.timesheet.reports.ReportException;
import org.soarin.timesheet.reports.ReportRange;
import org.soarin.timesheet.reports.ReportService;
import org.soarin.timesheet.reports.ReportSort;
import org.soarin.timesheet.season.RequirementCsv;
import org.soarin.timesheet.season.SeasonException;
import org.soarin.timesheet.season.SeasonService;
import org.soarin.timesheet.student.PersonKind;
import org.soarin.timesheet.student.StudentService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

/**
 * The Reports pages and their CSV downloads.
 *
 * <table>
 *   <caption>Pages</caption>
 *   <tr><th>Request</th><th>What it shows</th></tr>
 *   <tr><td>GET /admin/reports</td><td>List of reports</td></tr>
 *   <tr><td>GET /admin/reports/team (.csv)</td><td>Every student's hours, days, visits in a date range</td></tr>
 *   <tr><td>GET /admin/reports/mentors (.csv)</td><td>Mentor time: the same for mentors who scan in</td></tr>
 *   <tr><td>GET /admin/reports/daily (.csv)</td><td>Students present and hours per day</td></tr>
 *   <tr><td>GET /admin/reports/roster (.csv)</td><td>The roster (active / inactive / all)</td></tr>
 *   <tr><td>GET /admin/reports/requirements (.csv)</td><td>Required shop time: season hours vs. requirement</td></tr>
 *   <tr><td>GET /admin/students/{id}/timesheet.csv</td><td>One student's entries (individual time)</td></tr>
 * </table>
 *
 * <p>Date ranges come from the query string: {@code ?preset=THIS_MONTH}, or {@code ?from=2026-11-01&to=2026-11-28}
 * (see {@link ReportRange#resolve}). The default is this month so far.
 *
 * <h2>Sorting (GitHub issue #43)</h2>
 * Every report table can be sorted by clicking a column heading: {@code ?sort=hours&dir=desc}. The
 * admin area deliberately has no JavaScript, so the heading is a plain link and the server sorts.
 * Each handler below:
 * <ol>
 *   <li>builds the report as usual (in {@link ReportService} / {@link SeasonService}),</li>
 *   <li>turns {@code sort}/{@code dir} into a {@link ReportSort} using the report's column list in
 *       {@link ReportColumns} (unknown values fall back to the default order),</li>
 *   <li>re-orders the rows, and</li>
 *   <li>for pages, puts the {@code sort} in the model so the template can draw heading links that keep
 *       the date range; for CSVs, writes the rows in that same order. The page's "Download CSV" link
 *       passes the current {@code sort}/{@code dir}, so the file matches what's on screen.</li>
 * </ol>
 * Daily attendance opens newest day first; the other reports open sorted by name.
 *
 * <p><b>FERPA:</b> CSV files contain student records. They're only reachable by signed-in admins (everything
 * under {@code /admin}), are sent with "don't cache", carry no student names in their file names, and each
 * download is logged with the admin's username (but no student data).
 */
@Controller
public class ReportAdminController {

    private static final Logger log = LoggerFactory.getLogger(ReportAdminController.class);

    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final ReportService reports;
    private final ReportCsv csv;
    private final SeasonService season;
    private final RequirementCsv requirementCsv;

    public ReportAdminController(ReportService reports, ReportCsv csv, SeasonService season,
                                 RequirementCsv requirementCsv) {
        this.reports = reports;
        this.csv = csv;
        this.season = season;
        this.requirementCsv = requirementCsv;
    }

    // ---- required shop time (season) ------------------------------------------------------

    /**
     * Each active student's season hours vs. their requirement (issue #48).
     *
     * @param seasonId which season ({@code ?season=12}); without it, the <b>active</b> season. When no
     *                 season is active (e.g. a summer gap) the page says so and lists the seasons to
     *                 pick from instead. The list is always shown, so any past season can be viewed.
     * @param sort     column to sort by (issue #43, see {@link ReportColumns#REQUIREMENTS}); default by name
     * @param dir      {@code asc} or {@code desc}
     */
    @GetMapping("/admin/reports/requirements")
    public String requirements(@RequestParam(name = "season", required = false) Long seasonId,
                               @RequestParam(required = false) String sort,
                               @RequestParam(required = false) String dir,
                               Model model) {
        ReportSort order = ReportColumns.REQUIREMENTS.resolve(sort, dir);
        // The heading links keep the picked season (a season id is not student data).
        model.addAttribute("sort", seasonId == null ? order : order.keeping(Map.of("season", seasonId)));
        try {
            model.addAttribute("report", sortedRequirements(season.requirementReport(seasonId), order));
        } catch (SeasonException noSeason) {
            model.addAttribute("noSeason", noSeason.getMessage());
        }
        model.addAttribute("seasons", season.all());
        return "admin/reports/requirements";
    }

    @GetMapping("/admin/reports/requirements.csv")
    public ResponseEntity<byte[]> requirementsCsv(@RequestParam(name = "season", required = false) Long seasonId,
                                                  @RequestParam(required = false) String sort,
                                                  @RequestParam(required = false) String dir,
                                                  Principal admin) {
        SeasonService.RequirementReport report;
        try {
            report = sortedRequirements(season.requirementReport(seasonId), ReportColumns.REQUIREMENTS.resolve(sort, dir));
        } catch (SeasonException noSeason) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, noSeason.getMessage());
        }
        log.info("Admin '{}' exported the required shop time report for season {} (as of {})",
                admin.getName(), report.season().getId(), report.asOf());
        return download("soarin-required-time-" + report.asOf() + ".csv", requirementCsv.write(report));
    }

    @GetMapping("/admin/reports")
    public String index() {
        return "admin/reports/index";
    }

    // ---- team time ------------------------------------------------------------------------

    @GetMapping("/admin/reports/team")
    public String team(@RequestParam(required = false) ReportRange.Preset preset,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                       @RequestParam(required = false) String sort,
                       @RequestParam(required = false) String dir,
                       Model model) {
        ReportRange range = rangeForPage(preset, from, to, model);
        ReportSort order = ReportColumns.TEAM.resolve(sort, dir);
        model.addAttribute("report", sortedTeam(reports.teamTime(range), order));
        model.addAttribute("sort", order.keeping(rangeParams(range)));
        return "admin/reports/team";
    }

    @GetMapping("/admin/reports/team.csv")
    public ResponseEntity<byte[]> teamCsv(@RequestParam(required = false) ReportRange.Preset preset,
                                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                          @RequestParam(required = false) String sort,
                                          @RequestParam(required = false) String dir,
                                          Principal admin) {
        ReportRange range = rangeForDownload(preset, from, to);
        logExport(admin, "team time", range);
        ReportSort order = ReportColumns.TEAM.resolve(sort, dir);
        return download("soarin-team-time-" + range.fileLabel() + ".csv",
                csv.teamTime(sortedTeam(reports.teamTime(range), order)));
    }

    // ---- mentor time ----------------------------------------------------------------------

    /** Like team time, but for mentors who scan in (students are never included). */
    @GetMapping("/admin/reports/mentors")
    public String mentors(@RequestParam(required = false) ReportRange.Preset preset,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                          @RequestParam(required = false) String sort,
                          @RequestParam(required = false) String dir,
                          Model model) {
        ReportRange range = rangeForPage(preset, from, to, model);
        ReportSort order = ReportColumns.TEAM.resolve(sort, dir);
        model.addAttribute("report", sortedTeam(reports.teamTime(range, PersonKind.MENTOR), order));
        model.addAttribute("sort", order.keeping(rangeParams(range)));
        return "admin/reports/mentors";
    }

    @GetMapping("/admin/reports/mentors.csv")
    public ResponseEntity<byte[]> mentorsCsv(@RequestParam(required = false) ReportRange.Preset preset,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                             @RequestParam(required = false) String sort,
                                             @RequestParam(required = false) String dir,
                                             Principal admin) {
        ReportRange range = rangeForDownload(preset, from, to);
        logExport(admin, "mentor time", range);
        ReportSort order = ReportColumns.TEAM.resolve(sort, dir);
        return download("soarin-mentor-time-" + range.fileLabel() + ".csv",
                csv.teamTime(sortedTeam(reports.teamTime(range, PersonKind.MENTOR), order)));
    }

    // ---- daily attendance -----------------------------------------------------------------

    @GetMapping("/admin/reports/daily")
    public String daily(@RequestParam(required = false) ReportRange.Preset preset,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                        @RequestParam(required = false) String sort,
                        @RequestParam(required = false) String dir,
                        Model model) {
        ReportRange range = rangeForPage(preset, from, to, model);
        ReportSort order = ReportColumns.DAILY.resolve(sort, dir);
        model.addAttribute("report", sortedDaily(reports.daily(range), order));
        model.addAttribute("sort", order.keeping(rangeParams(range)));
        return "admin/reports/daily";
    }

    @GetMapping("/admin/reports/daily.csv")
    public ResponseEntity<byte[]> dailyCsv(@RequestParam(required = false) ReportRange.Preset preset,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                           @RequestParam(required = false) String sort,
                                           @RequestParam(required = false) String dir,
                                           Principal admin) {
        ReportRange range = rangeForDownload(preset, from, to);
        logExport(admin, "daily attendance", range);
        ReportSort order = ReportColumns.DAILY.resolve(sort, dir);
        return download("soarin-daily-attendance-" + range.fileLabel() + ".csv",
                csv.daily(sortedDaily(reports.daily(range), order)));
    }

    // ---- roster ---------------------------------------------------------------------------

    @GetMapping("/admin/reports/roster")
    public String roster(@RequestParam(name = "show", defaultValue = "ACTIVE") StudentService.Filter show,
                         @RequestParam(required = false) String sort,
                         @RequestParam(required = false) String dir,
                         Model model) {
        ReportSort order = ReportColumns.ROSTER.resolve(sort, dir);
        model.addAttribute("students", ReportColumns.ROSTER.sorted(reports.roster(show), order));
        model.addAttribute("show", show);
        model.addAttribute("sort", order.keeping(Map.of("show", show.name())));
        return "admin/reports/roster";
    }

    @GetMapping("/admin/reports/roster.csv")
    public ResponseEntity<byte[]> rosterCsv(@RequestParam(name = "show", defaultValue = "ACTIVE") StudentService.Filter show,
                                            @RequestParam(required = false) String sort,
                                            @RequestParam(required = false) String dir,
                                            Principal admin) {
        log.info("Admin '{}' exported the roster ({})", admin.getName(), show);
        ReportSort order = ReportColumns.ROSTER.resolve(sort, dir);
        return download("soarin-roster-" + show.name().toLowerCase() + "-" + reports.today() + ".csv",
                csv.roster(ReportColumns.ROSTER.sorted(reports.roster(show), order)));
    }

    // ---- individual time ------------------------------------------------------------------

    /**
     * One student's entries as CSV. The file name uses the internal id, not the student's name.
     * Without dates it covers the same default range as the timesheet page (last 14 days).
     *
     * <p>Rows come out in the timesheet page's order: newest day first, and within a day in the
     * order they happened. (The timesheet isn't a sortable table - it's grouped by day.)
     */
    @GetMapping("/admin/students/{studentId}/timesheet.csv")
    public ResponseEntity<byte[]> studentCsv(@PathVariable long studentId,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                             Principal admin) {
        LocalDate last = to != null ? to : reports.today();
        ReportRange range = rangeForDownload(null, from != null ? from : last.minusDays(13), last);
        byte[] body;
        try {
            body = csv.studentEntries(newestDayFirst(reports.studentEntries(studentId, range)));
        } catch (ReportException notFound) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        log.info("Admin '{}' exported individual time for student id {} ({} to {})",
                admin.getName(), studentId, range.from(), range.to());
        return download("soarin-timesheet-student-" + studentId + "-" + range.fileLabel() + ".csv", body);
    }

    // ---- helpers --------------------------------------------------------------------------

    /**
     * The query parameters a dated report's heading links must keep: the resolved range as plain
     * dates. (A "?preset=THIS_WEEK" link becomes fixed dates after the first click - that's fine,
     * and it means a bookmarked sorted report always shows the same days.)
     */
    private static Map<String, Object> rangeParams(ReportRange range) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("from", range.from());
        params.put("to", range.to());
        return params;
    }

    /** The team / mentor report with its rows re-ordered (totals don't depend on order). */
    private static ReportService.TeamTimeReport sortedTeam(ReportService.TeamTimeReport report, ReportSort order) {
        return new ReportService.TeamTimeReport(report.range(), ReportColumns.TEAM.sorted(report.rows(), order),
                report.total(), report.studentsWithTime(), report.visits(), report.needsReview());
    }

    private static ReportService.DailyReport sortedDaily(ReportService.DailyReport report, ReportSort order) {
        return new ReportService.DailyReport(report.range(), ReportColumns.DAILY.sorted(report.days(), order),
                report.total(), report.busiestDayStudents());
    }

    private static SeasonService.RequirementReport sortedRequirements(SeasonService.RequirementReport report,
                                                                      ReportSort order) {
        return new SeasonService.RequirementReport(report.season(), report.active(), report.asOf(),
                ReportColumns.REQUIREMENTS.sorted(report.rows(), order));
    }

    /** Newest shop day first; entries within one day in the order they started (like the timesheet page). */
    private static List<ReportService.EntryLine> newestDayFirst(List<ReportService.EntryLine> lines) {
        return lines.stream()
                .sorted(Comparator.comparing(ReportService.EntryLine::date).reversed()
                        .thenComparing(ReportService.EntryLine::signedInAt))
                .toList();
    }

    /** For pages: a bad range shows a message and falls back to this month. */
    private ReportRange rangeForPage(ReportRange.Preset preset, LocalDate from, LocalDate to, Model model) {
        ReportRange range;
        try {
            range = ReportRange.resolve(preset, from, to, reports.today());
        } catch (ReportException e) {
            model.addAttribute("error", e.getMessage());
            range = ReportRange.Preset.THIS_MONTH.on(reports.today());
        }
        model.addAttribute("range", range);
        model.addAttribute("presets", ReportRange.Preset.values());
        return range;
    }

    /** For downloads: a bad range is a "400 Bad Request" (the page's links always send valid ones). */
    private ReportRange rangeForDownload(ReportRange.Preset preset, LocalDate from, LocalDate to) {
        try {
            return ReportRange.resolve(preset, from, to, reports.today());
        } catch (ReportException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    private static void logExport(Principal admin, String report, ReportRange range) {
        log.info("Admin '{}' exported the {} report ({} to {})", admin.getName(), report, range.from(), range.to());
    }

    /** Sends bytes as a file download ("attachment") rather than showing them in the browser. */
    private static ResponseEntity<byte[]> download(String fileName, byte[] body) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                .contentType(CSV)
                .body(body);
    }
}
