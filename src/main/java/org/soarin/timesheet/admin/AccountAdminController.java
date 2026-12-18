package org.soarin.timesheet.admin;

import java.security.Principal;
import org.soarin.timesheet.account.AccountException;
import org.soarin.timesheet.account.AccountRole;
import org.soarin.timesheet.account.AccountService;
import org.soarin.timesheet.account.AdminAccount;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Admin pages for managing who can sign in to the admin area.
 *
 * <table>
 *   <caption>Pages</caption>
 *   <tr><th>Request</th><th>What it does</th></tr>
 *   <tr><td>GET  /admin/accounts</td><td>List accounts</td></tr>
 *   <tr><td>GET  /admin/accounts/new, POST /admin/accounts</td><td>Add an admin</td></tr>
 *   <tr><td>GET/POST /admin/accounts/{id}/password</td><td>Set a new password for someone who forgot theirs</td></tr>
 *   <tr><td>POST /admin/accounts/{id}/deactivate | /reactivate</td><td>Turn an account off / on</td></tr>
 *   <tr><td>POST /admin/accounts/{id}/role</td><td>Switch between Admin and Mentor (read-only)</td></tr>
 *   <tr><td>GET/POST /admin/accounts/{id}/delete</td><td>Confirm, then permanently delete a deactivated account</td></tr>
 *   <tr><td>GET/POST /admin/account/password</td><td>Change your own password</td></tr>
 * </table>
 *
 * <p>New accounts are a MENTOR (read-only) unless the admin picks Admin - see {@link AccountRole}.
 *
 * <p>{@link Principal} is the signed-in admin; Spring passes it in automatically. We pass its name
 * to the service so the log records who made each change.
 */
@Controller
public class AccountAdminController {

    private final AccountService accounts;

    public AccountAdminController(AccountService accounts) {
        this.accounts = accounts;
    }

    @GetMapping("/admin/accounts")
    public String list(Model model, Principal admin) {
        model.addAttribute("accounts", accounts.listAccounts());
        model.addAttribute("retired", accounts.listRetired());
        model.addAttribute("me", admin.getName());
        return "admin/accounts/list";
    }

    // ---- add -------------------------------------------------------------------------------

    @GetMapping("/admin/accounts/new")
    public String newForm(Model model) {
        model.addAttribute("form", new AccountForm());
        return "admin/accounts/new";
    }

    @PostMapping("/admin/accounts")
    public String create(@ModelAttribute("form") AccountForm form, BindingResult errors,
                         Principal admin, RedirectAttributes redirect) {
        if (!form.passwordsMatch()) {
            errors.reject("passwords", "The two passwords don't match.");
        } else {
            try {
                accounts.createAccount(form.getUsername(), form.getDisplayName(), form.getPassword(),
                        form.getRole() == null ? AccountRole.MENTOR : form.getRole(), admin.getName());
                redirect.addFlashAttribute("message", "Account created. Give them their password in person "
                        + "and ask them to change it after signing in.");
                return "redirect:/admin/accounts";
            } catch (AccountException e) {
                errors.reject("account", e.getMessage());
            }
        }
        form.clearPasswords();
        return "admin/accounts/new";
    }

    // ---- reset someone else's password -----------------------------------------------------

    /**
     * Shows the reset form for someone else's account. For your own account you're sent to
     * "Change password" instead, which checks your current password (the service enforces this
     * too, so it can't be bypassed by posting the form directly).
     */
    @GetMapping("/admin/accounts/{id}/password")
    public String resetForm(@PathVariable long id, Model model, Principal admin) {
        AdminAccount account = findForDisplay(id);
        if (account.getUsername().equals(AdminAccount.normalizeUsername(admin.getName()))) {
            return "redirect:/admin/account/password";
        }
        model.addAttribute("account", account);
        return "admin/accounts/reset";
    }

    @PostMapping("/admin/accounts/{id}/password")
    public String reset(@PathVariable long id,
                        @RequestParam String password, @RequestParam String confirmPassword,
                        Principal admin, Model model, RedirectAttributes redirect) {
        if (!password.equals(confirmPassword)) {
            model.addAttribute("account", findForDisplay(id));
            model.addAttribute("error", "The two passwords don't match.");
            return "admin/accounts/reset";
        }
        try {
            accounts.resetPassword(id, password, admin.getName());
            redirect.addFlashAttribute("message", "Password changed. Tell them the new password in person.");
            return "redirect:/admin/accounts";
        } catch (AccountException e) {
            model.addAttribute("account", findForDisplay(id));
            model.addAttribute("error", e.getMessage());
            return "admin/accounts/reset";
        }
    }

    // ---- activate / deactivate -------------------------------------------------------------

    @PostMapping("/admin/accounts/{id}/deactivate")
    public String deactivate(@PathVariable long id, Principal admin, RedirectAttributes redirect) {
        return changeActive(id, false, admin, redirect);
    }

    @PostMapping("/admin/accounts/{id}/reactivate")
    public String reactivate(@PathVariable long id, Principal admin, RedirectAttributes redirect) {
        return changeActive(id, true, admin, redirect);
    }

    /** Switches an account between Admin and Mentor. The person is signed out on their next click. */
    @PostMapping("/admin/accounts/{id}/role")
    public String changeRole(@PathVariable long id, @RequestParam AccountRole role, Principal admin,
                             RedirectAttributes redirect) {
        try {
            accounts.setRole(id, role, admin.getName());
            redirect.addFlashAttribute("message", "Role changed to " + role.label()
                    + ". If they're signed in, they'll need to sign in again.");
        } catch (AccountException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/accounts";
    }

    private String changeActive(long id, boolean active, Principal admin, RedirectAttributes redirect) {
        try {
            accounts.setActive(id, active, admin.getName());
            redirect.addFlashAttribute("message", active ? "Account reactivated." : "Account deactivated.");
        } catch (AccountException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/accounts";
    }

    // ---- delete ----------------------------------------------------------------------------

    /**
     * "Are you sure?" page for deleting an account (issue #37). If the account can't be deleted
     * (it's yours, or still active) we go straight back to the list with the reason, rather than
     * showing a confirmation that would only fail.
     */
    @GetMapping("/admin/accounts/{id}/delete")
    public String deleteConfirm(@PathVariable long id, Principal admin, Model model, RedirectAttributes redirect) {
        findForDisplay(id); // 404 if there's no such account
        try {
            model.addAttribute("account", accounts.checkDeletable(id, admin.getName()));
            return "admin/accounts/delete";
        } catch (AccountException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            return "redirect:/admin/accounts";
        }
    }

    /**
     * Deletes the account. The page's "I understand" checkbox is {@code required} in the browser,
     * and we check it here too ({@code confirm=yes}) so a stray or hand-made POST can't skip it.
     * All the real safety rules live in {@link AccountService#deleteAccount}.
     */
    @PostMapping("/admin/accounts/{id}/delete")
    public String delete(@PathVariable long id, @RequestParam(name = "confirm", required = false) String confirm,
                         Principal admin, RedirectAttributes redirect) {
        if (!"yes".equals(confirm)) {
            redirect.addFlashAttribute("error", "Please tick the box to confirm the delete.");
            return "redirect:/admin/accounts/" + id + "/delete";
        }
        try {
            AdminAccount deleted = accounts.deleteAccount(id, admin.getName());
            redirect.addFlashAttribute("message", "Account '" + deleted.getUsername() + "' was deleted. "
                    + "History entries by it still show that username, and the username can't be reused.");
        } catch (AccountException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/accounts";
    }

    // ---- change own password ---------------------------------------------------------------

    @GetMapping("/admin/account/password")
    public String ownPasswordForm() {
        return "admin/accounts/own-password";
    }

    @PostMapping("/admin/account/password")
    public String changeOwnPassword(@RequestParam String currentPassword,
                                    @RequestParam String password, @RequestParam String confirmPassword,
                                    Principal admin, Model model, RedirectAttributes redirect,
                                    jakarta.servlet.http.HttpSession session) {
        if (!password.equals(confirmPassword)) {
            model.addAttribute("error", "The two new passwords don't match.");
            return "admin/accounts/own-password";
        }
        try {
            accounts.changeOwnPassword(admin.getName(), currentPassword, password);
            // Other sessions signed in with the old password are ended (ActiveAccountFilter);
            // this one - where you just changed it - stays signed in.
            org.soarin.timesheet.account.ActiveAccountFilter.rememberNewPassword(session);
            redirect.addFlashAttribute("message", "Your password was changed.");
            return "redirect:/admin";
        } catch (AccountException e) {
            model.addAttribute("error", e.getMessage());
            return "admin/accounts/own-password";
        }
    }

    /**
     * Two admins changed the same account at the same moment (e.g. one deactivated it while the
     * other was setting its password). The optimistic lock on {@code AdminAccount} made the
     * slower change fail rather than overwrite the faster one, so nothing was saved by it.
     *
     * <p>An {@code @ExceptionHandler} method runs instead of the normal response whenever the
     * named exception escapes one of this controller's methods.
     */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public String concurrentChange(RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", "Someone else changed this account at the same moment, so your "
                + "change was not saved. Please check the account and try again.");
        return "redirect:/admin/accounts";
    }

    // ---- helpers ---------------------------------------------------------------------------

    /** Loads an account to show on a page, or answers "404 Not Found". */
    private AdminAccount findForDisplay(long id) {
        try {
            return accounts.get(id);
        } catch (AccountException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }
}
