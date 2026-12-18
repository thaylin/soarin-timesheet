package org.soarin.timesheet.admin;

import java.security.Principal;
import org.soarin.timesheet.student.StudentException;
import org.soarin.timesheet.student.YearsOfServiceService;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The yearly "Advance years of service" page (issue #47). Admin only: it is under
 * {@code /admin/**} and deliberately <em>not</em> in {@code SecurityConfig.MENTOR_READABLE_PAGES}.
 *
 * <table>
 *   <caption>Pages</caption>
 *   <tr><th>Request</th><th>What it does</th></tr>
 *   <tr><td>GET  /admin/students/advance-years</td><td>The confirmation page: what will change, when it was
 *       last pressed and by whom, a warning if that was recent, and Undo</td></tr>
 *   <tr><td>POST /admin/students/advance-years</td><td>Advance (needs the "I understand" tick box)</td></tr>
 *   <tr><td>POST /admin/students/advance-years/undo</td><td>Undo the most recent advance</td></tr>
 * </table>
 *
 * <p>The page itself is the confirmation step: the Students list only links here, and nothing
 * changes until the admin ticks the box and presses the button. The rules (who changes, the
 * double-press protection) live in {@link YearsOfServiceService}.
 */
@Controller
@RequestMapping("/admin/students/advance-years")
public class YearsOfServiceAdminController {

    private static final String PAGE = "redirect:/admin/students/advance-years";

    private final YearsOfServiceService years;

    public YearsOfServiceAdminController(YearsOfServiceService years) {
        this.years = years;
    }

    @GetMapping
    public String page(Model model) {
        YearsOfServiceService.Status status = years.status();
        model.addAttribute("status", status);
        // Unwrapped here: templates shouldn't call methods on java.util.Optional (Thymeleaf 3.1
        // restricts method calls on many java.* classes). null = never pressed.
        model.addAttribute("last", status.last().orElse(null));
        model.addAttribute("recentMonths", YearsOfServiceService.RECENT_MONTHS);
        return "admin/students/advance-years";
    }

    /**
     * @param expectedLastId the last press the page showed (a hidden field; empty if never pressed).
     *                       If it's out of date, nothing happens - see {@link YearsOfServiceService}.
     * @param confirmed      the "I understand" tick box. A browser won't submit without it (the box is
     *                       {@code required}), but we check again here in case of a hand-made request.
     */
    @PostMapping
    public String advance(@RequestParam(name = "expectedLastId", required = false) Long expectedLastId,
                          @RequestParam(name = "confirm", defaultValue = "false") boolean confirmed,
                          Principal admin, RedirectAttributes redirect) {
        if (!confirmed) {
            redirect.addFlashAttribute("error", "Tick the box to confirm first. Nothing was changed.");
            return PAGE;
        }
        YearsOfServiceService.Outcome outcome = years.advance(expectedLastId, admin.getName());
        redirect.addFlashAttribute("message", outcome.changed() == 1
                ? "Years of service advanced for 1 student."
                : "Years of service advanced for " + outcome.changed() + " students.");
        return PAGE;
    }

    @PostMapping("/undo")
    public String undo(@RequestParam(name = "advanceId", required = false) Long advanceId,
                       Principal admin, RedirectAttributes redirect) {
        YearsOfServiceService.Outcome outcome = years.undoLast(advanceId, admin.getName());
        redirect.addFlashAttribute("message", "The last advance was undone: "
                + (outcome.changed() == 1 ? "1 student was" : outcome.changed() + " students were")
                + " changed back.");
        return PAGE;
    }

    /** A rule in the service said no (e.g. someone else pressed it first). Nothing was changed. */
    @ExceptionHandler(StudentException.class)
    public String refused(StudentException e, RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", e.getMessage());
        return PAGE;
    }

    /**
     * An admin saved one of the affected students at the very same moment. The optimistic lock
     * ({@code @Version} on {@code Student}) made the whole advance fail, and its transaction rolled
     * back, so nothing was changed.
     */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public String concurrentChange(RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", "A student was changed at the same moment, so nothing was changed. "
                + "Please try again.");
        return PAGE;
    }
}
