package org.soarin.timesheet.admin;

import java.io.IOException;
import java.security.Principal;
import org.soarin.timesheet.branding.BannerColours;
import org.soarin.timesheet.branding.BrandingException;
import org.soarin.timesheet.branding.BrandingService;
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
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The admin Settings page ({@code /admin/settings}, admins only - everything under {@code /admin}
 * that isn't in {@code SecurityConfig.MENTOR_READABLE_PAGES} needs the ADMIN role):
 *
 * <ul>
 *   <li><b>Team and banner</b> ({@link BrandingService}): team name and FIRST team number (#35),
 *       banner colours (#45) and the team logo (#44).</li>
 *   <li><b>Season</b> dates, and the two kiosk switches (season progress, signing in by name).</li>
 * </ul>
 *
 * <p>Each form posts to its own URL and then redirects back to {@code GET /admin/settings}
 * ("Post/Redirect/Get"), so refreshing the page never re-submits a form. The message for the next
 * page is carried in a "flash attribute", which Spring keeps in the session for exactly one request.
 */
@Controller
public class SettingsAdminController {

    private final BrandingService branding;
    private final SeasonService season;

    public SettingsAdminController(BrandingService branding, SeasonService season) {
        this.branding = branding;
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
        addBranding(model);
        return "admin/settings";
    }

    /** What the "Team and banner" section shows: the current branding and the suggested colours. */
    private void addBranding(Model model) {
        model.addAttribute("branding", branding.current());
        model.addAttribute("colourPresets", BannerColours.PRESETS);
    }

    // ---- team and banner (BrandingService) ----------------------------------------------------

    /** Saves the team name and FIRST team number (#35). An empty number removes it. */
    @PostMapping("/admin/settings/team")
    public String saveTeam(@RequestParam(defaultValue = "") String teamName,
                           @RequestParam(defaultValue = "") String teamNumber,
                           Principal admin, RedirectAttributes redirect) {
        try {
            branding.updateTeam(teamName, teamNumber, admin.getName());
            redirect.addFlashAttribute("message", "Team name and number saved.");
        } catch (BrandingException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/settings";
    }

    /** Saves the three banner colours (#45), after the validity and contrast checks. */
    @PostMapping("/admin/settings/colours")
    public String saveColours(@RequestParam(defaultValue = "") String bannerBackground,
                              @RequestParam(defaultValue = "") String bannerText,
                              @RequestParam(defaultValue = "") String accent,
                              Principal admin, RedirectAttributes redirect) {
        try {
            branding.updateColours(bannerBackground, bannerText, accent, admin.getName());
            redirect.addFlashAttribute("message", "Banner colours saved.");
        } catch (BrandingException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/settings";
    }

    /** Puts the original colours back. */
    @PostMapping("/admin/settings/colours/reset")
    public String resetColours(Principal admin, RedirectAttributes redirect) {
        branding.resetColours(admin.getName());
        redirect.addFlashAttribute("message", "Banner colours reset to the defaults.");
        return "redirect:/admin/settings";
    }

    /**
     * Uploads or replaces the team logo (#44). The form must use
     * {@code enctype="multipart/form-data"}; Spring then hands us the file as a {@link MultipartFile}.
     * The 5 MB upload limit is in {@code application.yml}.
     */
    @PostMapping("/admin/settings/logo")
    public String uploadLogo(@RequestParam("logo") MultipartFile file, Principal admin,
                             RedirectAttributes redirect) throws IOException {
        try {
            branding.saveLogo(file.getBytes(), admin.getName());
            redirect.addFlashAttribute("message", "Logo saved.");
        } catch (BrandingException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/settings";
    }

    /** Removes the team logo. */
    @PostMapping("/admin/settings/logo/delete")
    public String removeLogo(Principal admin, RedirectAttributes redirect) {
        branding.removeLogo(admin.getName());
        redirect.addFlashAttribute("message", "Logo removed.");
        return "redirect:/admin/settings";
    }

    // ---- season and kiosk switches ------------------------------------------------------------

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
            addBranding(model);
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
