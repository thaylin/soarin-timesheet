package org.soarin.timesheet.admin;

import org.soarin.timesheet.account.AccountException;
import org.soarin.timesheet.account.AccountService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;

/**
 * The one-time first-run setup screen at {@code /admin/setup}.
 *
 * <p>While there are no admin accounts at all, this page lets whoever opens it create the first
 * admin. As soon as one account exists, the page is gone for good: it just redirects to the
 * sign-in page, and the service refuses to create another account through it (even if two people
 * submit the form at the same moment).
 *
 * <p><b>Security note:</b> until setup is done, anyone on the network who opens {@code /admin}
 * could claim the first account. That's why the README says to do setup right after installing.
 */
@Controller
public class AdminSetupController {

    private final AccountService accountService;

    public AdminSetupController(AccountService accountService) {
        this.accountService = accountService;
    }

    @GetMapping("/admin/setup")
    public String setupPage(Model model) {
        if (!accountService.isSetupRequired()) {
            return "redirect:/admin/login";
        }
        model.addAttribute("form", new AccountForm());
        return "admin/setup";
    }

    /**
     * Creates the first admin, then sends them to sign in with it.
     *
     * <p>{@code @ModelAttribute("form")} fills an {@link AccountForm} from the submitted fields and
     * makes it available to the template as {@code form}. {@link BindingResult} collects errors to
     * show on the page; {@code reject(...)} adds a message for the whole form.
     */
    @PostMapping("/admin/setup")
    public String createFirstAdmin(@ModelAttribute("form") AccountForm form, BindingResult errors) {
        if (!accountService.isSetupRequired()) {
            return "redirect:/admin/login";
        }
        if (!form.passwordsMatch()) {
            errors.reject("passwords", "The two passwords don't match.");
        } else {
            try {
                accountService.createFirstAdmin(form.getUsername(), form.getDisplayName(), form.getPassword());
                return "redirect:/admin/login?setup";
            } catch (AccountException e) {
                errors.reject("account", e.getMessage());
            }
        }
        form.clearPasswords();
        return "admin/setup";
    }
}
