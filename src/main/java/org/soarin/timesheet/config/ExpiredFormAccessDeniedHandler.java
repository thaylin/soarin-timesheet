package org.soarin.timesheet.config;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.web.util.UrlPathHelper;

/**
 * Turns "this form's security token is out of date" into a friendly message instead of
 * "You don't have access to this page - Error 403" (GitHub issue #70).
 *
 * <h2>Background</h2>
 * Every form in the admin area carries a hidden CSRF token (see the "CSRF protection" section of
 * {@link SecurityConfig}). The token belongs to the browser's session. If the session ends while
 * a form is still open - the Pi restarted, the admin signed out in another tab, the browser
 * reopened an old tab - the form's token no longer matches, and Spring Security refuses the
 * submit with an "access denied" error. That's correct (it's how CSRF protection works), but the
 * standard 403 page made people think their account had lost access.
 *
 * <h2>What this does</h2>
 * Spring Security calls an {@link AccessDeniedHandler} whenever it refuses a request. This one
 * looks at WHY it was refused:
 * <ul>
 *   <li>A stale token on the <b>sign-in form</b> ({@code POST /admin/login}): send the browser back
 *       to the sign-in page with {@code ?expired}, which shows "This page expired. Please sign in
 *       again." ({@code templates/admin/login.html}). Nothing secret is lost: the user just types
 *       their password again on a fresh page with a fresh token.</li>
 *   <li>A stale token on <b>any other form</b>: still a 403 (the change was NOT made), but the
 *       request is marked with {@link #EXPIRED_FORM_ATTRIBUTE}, and {@code templates/error.html}
 *       then says "This page expired. Reload it and try again." instead of "You don't have
 *       access". We can't simply redirect back, because the form's data would be lost silently
 *       and (with {@code Referrer-Policy: no-referrer}) we don't know which page it came from.</li>
 *   <li><b>Every other refusal</b> (e.g. a read-only mentor trying an admin action) is a real
 *       "no access" and goes to Spring's standard handler, unchanged.</li>
 * </ul>
 *
 * <p>Plugged in by {@code exceptionHandling(...)} in {@link SecurityConfig}. Spring Security uses
 * that same handler for its CSRF check, which is why this one place covers both kinds of refusal.
 * Deliberately not a {@code @Component}: it's only used there.
 */
public class ExpiredFormAccessDeniedHandler implements AccessDeniedHandler {

    /**
     * Request attribute set on a 403 caused by an out-of-date form, read by
     * {@code templates/error.html} as {@code ${expiredForm}}. (Request attributes survive the
     * internal hop to the error page, because it's the same request.)
     */
    public static final String EXPIRED_FORM_ATTRIBUTE = "expiredForm";

    /** Where a stale sign-in form is sent: the sign-in page with the "expired" message. */
    static final String LOGIN_EXPIRED_URL = "/admin/login?expired";

    private static final Logger log = LoggerFactory.getLogger(ExpiredFormAccessDeniedHandler.class);

    /** Spring's normal behaviour: answer 403, which Spring Boot shows with templates/error.html. */
    private final AccessDeniedHandler standard = new AccessDeniedHandlerImpl();

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException refusal) throws IOException, ServletException {
        // CsrfException covers both "no token sent" (MissingCsrfTokenException) and "wrong or
        // outdated token" (InvalidCsrfTokenException).
        if (refusal instanceof CsrfException) {
            String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
            if ("POST".equals(request.getMethod()) && "/admin/login".equals(path)) {
                // No username in the log: the form wasn't processed, so we never read it.
                log.info("Sign-in form had an out-of-date security token; sent back to the sign-in page");
                response.sendRedirect(request.getContextPath() + LOGIN_EXPIRED_URL);
                return;
            }
            log.info("Form at {} had an out-of-date security token; nothing was changed", path);
            request.setAttribute(EXPIRED_FORM_ATTRIBUTE, Boolean.TRUE);
        }
        standard.handle(request, response, refusal);
    }
}
