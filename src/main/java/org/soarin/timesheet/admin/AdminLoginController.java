package org.soarin.timesheet.admin;

import org.soarin.timesheet.account.AccountService;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Shows the admin sign-in page ({@code templates/admin/login.html}).
 *
 * <p>Only the GET (showing the page) is ours. When the form is submitted ({@code POST
 * /admin/login}), Spring Security checks the username and password itself - see
 * {@code SecurityConfig.formLogin}.
 *
 * <p>({@code @Controller} - as opposed to {@code @RestController} - means methods return the name
 * of an HTML template to render, e.g. {@code "admin/login"} renders
 * {@code src/main/resources/templates/admin/login.html}. A return value starting with
 * {@code "redirect:"} sends the browser to another URL instead.)
 */
@Controller
public class AdminLoginController {

    private final AccountService accountService;

    public AdminLoginController(AccountService accountService) {
        this.accountService = accountService;
    }

    /** Before the first account exists there's nobody to sign in as, so go to setup instead. */
    @GetMapping("/admin/login")
    public String loginPage() {
        return accountService.isSetupRequired() ? "redirect:/admin/setup" : "admin/login";
    }
}
