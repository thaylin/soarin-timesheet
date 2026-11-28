package org.soarin.timesheet.account;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

/**
 * Blocks sign-in attempts for a username that is in its lock-out period (see
 * {@link LoginAttemptService}) <em>before</em> the password is even checked, and sends the
 * browser back to the login page with a "too many attempts" message.
 *
 * <p>A servlet "filter" sees every HTTP request before the controllers do. This one only acts on
 * {@code POST /admin/login}. It is added to Spring Security's filter chain in
 * {@code SecurityConfig} (just before the filter that checks passwords), so it is deliberately
 * <b>not</b> a {@code @Component} - that would make Spring register it a second time.
 */
public class LoginThrottleFilter extends OncePerRequestFilter {

    private final LoginAttemptService attempts;

    public LoginThrottleFilter(LoginAttemptService attempts) {
        this.attempts = attempts;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // UrlPathHelper gives the path inside the app (e.g. "/admin/login") reliably, whatever
        // the server setup. (getServletPath() is empty in some setups, including test runs.)
        boolean isLoginPost = "POST".equals(request.getMethod())
                && "/admin/login".equals(UrlPathHelper.defaultInstance.getPathWithinApplication(request));
        if (isLoginPost && attempts.isLocked(request.getParameter("username"))) {
            response.sendRedirect(request.getContextPath() + "/admin/login?locked");
            return;
        }
        chain.doFilter(request, response);
    }
}
