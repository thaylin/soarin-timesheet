package org.soarin.timesheet.admin;

import java.nio.charset.StandardCharsets;
import java.security.Principal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.soarin.timesheet.qualification.QualificationCsv;
import org.soarin.timesheet.qualification.QualificationService;
import org.soarin.timesheet.season.SeasonException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The competition qualification report (issue #49) - see {@link QualificationService} for the rules.
 *
 * <table>
 *   <caption>Pages</caption>
 *   <tr><th>Request</th><th>What it does</th></tr>
 *   <tr><td>GET /admin/reports/qualification[?season=ID]</td><td>The report for one Competition season</td></tr>
 *   <tr><td>GET /admin/reports/qualification.csv?season=ID</td><td>The same as CSV (logged)</td></tr>
 *   <tr><td>POST /admin/reports/qualification/decision</td><td>Record or clear a "may compete" decision</td></tr>
 * </table>
 *
 * <p><b>Admins only.</b> Unlike most reports, this one is <em>not</em> in
 * {@code SecurityConfig.MENTOR_READABLE_PAGES}, so read-only mentors get "403 Forbidden": the
 * owner decided qualification results are for admins. It's never shown on the kiosk.
 *
 * <p>The decision form sends the season and student as <b>form fields</b> (POST body), not in the
 * URL, so no student id ends up in browser history or server access logs with a result next to it.
 */
@Controller
public class QualificationAdminController {

    private static final Logger log = LoggerFactory.getLogger(QualificationAdminController.class);

    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final QualificationService qualification;
    private final QualificationCsv csv;

    public QualificationAdminController(QualificationService qualification, QualificationCsv csv) {
        this.qualification = qualification;
        this.csv = csv;
    }

    /**
     * The report page.
     *
     * @param seasonId a Competition season ({@code ?season=12}); without it, the active one, else
     *                 the next one to start, else the most recent (see
     *                 {@link QualificationService#defaultCompetition()})
     */
    @GetMapping("/admin/reports/qualification")
    public String report(@RequestParam(name = "season", required = false) Long seasonId, Model model) {
        try {
            model.addAttribute("report", qualification.report(seasonId));
        } catch (SeasonException e) {
            model.addAttribute("noSeason", e.getMessage());
        }
        model.addAttribute("seasons", qualification.competitionSeasons());
        model.addAttribute("choices", QualificationService.Choice.values());
        return "admin/reports/qualification";
    }

    @GetMapping("/admin/reports/qualification.csv")
    public ResponseEntity<byte[]> reportCsv(@RequestParam(name = "season", required = false) Long seasonId,
                                            Principal admin) {
        QualificationService.Report report;
        try {
            report = qualification.report(seasonId);
        } catch (SeasonException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
        // FERPA: who downloaded which season - never the results themselves.
        log.info("Admin '{}' exported the competition qualification report for season {}",
                admin.getName(), report.competition().getId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"soarin-qualification-season-" + report.competition().getId() + ".csv\"")
                .contentType(CSV)
                .body(csv.write(report));
    }

    /**
     * Records an admin decision for one student, or clears it when {@code choice} is empty.
     *
     * @param choice the name of a {@link QualificationService.Choice}, or empty to clear. Read as a
     *               String (not the enum) so an unknown value gives a friendly message instead of
     *               an error page.
     */
    @PostMapping("/admin/reports/qualification/decision")
    public String decide(@RequestParam("seasonId") long seasonId, @RequestParam("studentId") long studentId,
                         @RequestParam(name = "choice", defaultValue = "") String choice,
                         Principal admin, RedirectAttributes redirect) {
        // RedirectAttributes.addAttribute puts ?season=ID on the redirect URL (a season id, not student data).
        redirect.addAttribute("season", seasonId);
        QualificationService.Choice picked;
        try {
            picked = choice.isBlank() ? null : QualificationService.Choice.valueOf(choice);
        } catch (IllegalArgumentException e) {
            redirect.addFlashAttribute("error", "Pick one of the choices in the list. Nothing was changed.");
            return "redirect:/admin/reports/qualification";
        }
        try {
            qualification.decide(seasonId, studentId, picked, admin.getName());
            redirect.addFlashAttribute("message", picked == null ? "Decision cleared." : "Decision saved.");
        } catch (SeasonException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        } catch (OptimisticLockingFailureException e) {
            redirect.addFlashAttribute("error",
                    "Someone else changed that decision at the same time. Check the report and try again.");
        }
        return "redirect:/admin/reports/qualification";
    }
}
