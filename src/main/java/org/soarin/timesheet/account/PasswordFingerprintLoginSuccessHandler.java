package org.soarin.timesheet.account;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;

/**
 * Runs when someone signs in successfully: records which password this session signed in with
 * (a fingerprint - see {@link ActiveAccountFilter}), then sends them to {@code /admin}.
 *
 * <p>Why here and not on the first page after signing in: if the fingerprint were only taken on
 * the next request, a browser that signed in with the old password but held back that next
 * request until after an admin reset the password would pick up the NEW password's fingerprint -
 * and stay signed in. So it's taken during the sign-in request itself, from the exact password
 * hash that was just checked ({@link AccountUserDetailsService} leaves it on the request).
 *
 * <p>Set up in {@code SecurityConfig} with {@code .successHandler(...)}.
 */
public class PasswordFingerprintLoginSuccessHandler extends SimpleUrlAuthenticationSuccessHandler {

    private final AdminAccountRepository accounts;

    public PasswordFingerprintLoginSuccessHandler(AdminAccountRepository accounts) {
        super("/admin");
        setAlwaysUseDefaultTargetUrl(true); // always the admin home page, like before
        this.accounts = accounts;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                        Authentication authentication) throws IOException, ServletException {
        Object checked = request.getAttribute(AccountUserDetailsService.AUTHENTICATED_PASSWORD_HASH);
        String passwordHash = checked instanceof String hash
                ? hash
                // Shouldn't happen (the attribute is set while signing in), but never leave the
                // session without a fingerprint: fall back to the stored hash right now.
                : accounts.findByUsername(AdminAccount.normalizeUsername(authentication.getName()))
                        .map(AdminAccount::getPasswordHash).orElse(null);
        request.removeAttribute(AccountUserDetailsService.AUTHENTICATED_PASSWORD_HASH);
        ActiveAccountFilter.rememberPasswordUsed(request.getSession(), passwordHash);
        super.onAuthenticationSuccess(request, response, authentication);
    }
}
