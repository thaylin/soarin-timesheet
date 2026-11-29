package org.soarin.timesheet.account;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

/**
 * Opening the <b>kiosk page</b> while signed in to the admin area <b>signs you out</b>.
 *
 * <p>Why: the kiosk usually runs on a shared computer in the shop. If an admin opened the kiosk
 * from the admin area (or typed its address, used a bookmark or pressed Back), their admin session
 * would otherwise stay alive in that browser, and the next person could open {@code /admin} and
 * be signed in as them. The "Kiosk" link in the admin top bar asks first and then signs out
 * properly (see {@code SecurityConfig}'s logout handler); this filter covers every other way of
 * reaching the kiosk page.
 *
 * <p><b>Limitation:</b> with HTTPS turned on, the admin sign-in cookie is marked "Secure", so
 * browsers only send it over HTTPS. A visit to the plain-HTTP kiosk address
 * ({@code http://<pi>:8080/}) therefore can't see the session and can't end it. The admin-side
 * links go to the HTTPS kiosk address, where it works.
 *
 * <p>Added to the chain in {@code SecurityConfig}; deliberately not a {@code @Component}.
 */
public class KioskVisitSignOutFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(KioskVisitSignOutFilter.class);

    /** The kiosk page itself (not its script/stylesheet or the scan API). */
    private static final Set<String> KIOSK_PAGE = Set.of("/", "/index.html");

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"GET".equals(request.getMethod())
                || !KIOSK_PAGE.contains(UrlPathHelper.defaultInstance.getPathWithinApplication(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean signedIn = auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken);
        if (signedIn) {
            log.info("Admin '{}' was signed out by opening the kiosk page", auth.getName());
            SecurityContextHolder.clearContext();
            HttpSession session = request.getSession(false);
            if (session != null) {
                session.invalidate();
            }
        }
        chain.doFilter(request, response);
    }
}
