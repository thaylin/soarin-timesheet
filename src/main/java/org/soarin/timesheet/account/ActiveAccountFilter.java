package org.soarin.timesheet.account;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Makes deactivating an account take effect <b>immediately</b>.
 *
 * <p>Normally, once you're signed in, Spring Security trusts your session until it expires. That
 * would let a just-deactivated admin keep working for up to 30 minutes. This filter re-checks the
 * account on every admin-area request (one quick database lookup) and, if it no longer exists or
 * has been deactivated, ends the session and sends the browser to the login page.
 *
 * <p>Added to the chain in {@code SecurityConfig}; deliberately not a {@code @Component}.
 */
public class ActiveAccountFilter extends OncePerRequestFilter {

    private final AdminAccountRepository accounts;

    public ActiveAccountFilter(AdminAccountRepository accounts) {
        this.accounts = accounts;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getServletPath().startsWith("/admin");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean signedIn = auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken);
        if (signedIn) {
            boolean stillActive = accounts.findByUsername(AdminAccount.normalizeUsername(auth.getName()))
                    .map(AdminAccount::isActive)
                    .orElse(false);
            if (!stillActive) {
                SecurityContextHolder.clearContext();
                HttpSession session = request.getSession(false);
                if (session != null) {
                    session.invalidate();
                }
                response.sendRedirect(request.getContextPath() + "/admin/login?deactivated");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
