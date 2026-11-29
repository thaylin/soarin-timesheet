package org.soarin.timesheet.admin;

import java.security.Principal;
import org.soarin.timesheet.season.SeasonException;
import org.soarin.timesheet.season.SeasonService;
import org.soarin.timesheet.season.ShopSettings;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The admin Settings page ({@code /admin/settings}, admins only): the season dates, and whether
 * the kiosk shows students their season progress.
 */
@Controller
public class SettingsAdminController {

    private final SeasonService season;

    public SettingsAdminController(SeasonService season) {
        this.season = season;
    }

    @GetMapping("/admin/settings")
    public String settings(Model model) {
        ShopSettings settings = season.settings();
        SeasonForm form = new SeasonForm();
        form.setName(settings.getSeasonName());
        form.setStart(settings.getSeasonStart());
        form.setEnd(settings.getSeasonEnd());
        model.addAttribute("form", form);
        model.addAttribute("settings", settings);
        return "admin/settings";
    }

    @PostMapping("/admin/settings/season")
    public String saveSeason(@ModelAttribute("form") SeasonForm form, Principal admin, Model model,
                             RedirectAttributes redirect) {
        try {
            season.updateSeason(form.getName(), form.getStart(), form.getEnd(), admin.getName());
            redirect.addFlashAttribute("message", "Season saved.");
            return "redirect:/admin/settings";
        } catch (SeasonException e) {
            model.addAttribute("error", e.getMessage());
            model.addAttribute("settings", season.settings());
            return "admin/settings";
        }
    }

    /** Turns the kiosk's season-progress line on ({@code show=true}) or off. */
    @PostMapping("/admin/settings/kiosk")
    public String saveKiosk(@RequestParam boolean show, Principal admin, RedirectAttributes redirect) {
        season.setKioskShowsSeasonProgress(show, admin.getName());
        redirect.addFlashAttribute("message", show
                ? "The kiosk now shows students their season progress."
                : "The kiosk no longer shows season progress.");
        return "redirect:/admin/settings";
    }

    /** Allows ({@code allowed=true}) or stops signing in by typing a full name at the kiosk. */
    @PostMapping("/admin/settings/kiosk-names")
    public String saveNameEntry(@RequestParam boolean allowed, Principal admin, RedirectAttributes redirect) {
        season.setKioskNameEntry(allowed, admin.getName());
        redirect.addFlashAttribute("message", allowed
                ? "People can now sign in at the kiosk by typing their full name."
                : "Signing in by name is now turned off - badge or ID only.");
        return "redirect:/admin/settings";
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public String concurrentChange(RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", "Someone else changed the settings at the same moment. Please check and try again.");
        return "redirect:/admin/settings";
    }
}
