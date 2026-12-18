package org.soarin.timesheet.config;

import jakarta.servlet.DispatcherType;
import org.soarin.timesheet.account.AccountRole;
import org.soarin.timesheet.account.ActiveAccountFilter;
import org.soarin.timesheet.account.AdminAccountRepository;
import org.soarin.timesheet.account.KioskVisitSignOutFilter;
import org.soarin.timesheet.account.LoginAttemptService;
import org.soarin.timesheet.account.LoginThrottleFilter;
import org.soarin.timesheet.account.PasswordFingerprintLoginSuccessHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

/**
 * Who may see what, how admins sign in, and the browser security headers.
 *
 * <h2>Access rules (checked top to bottom - the first match wins)</h2>
 * <table>
 *   <caption>URL access</caption>
 *   <tr><th>URLs</th><th>Who</th></tr>
 *   <tr><td>{@code /}, kiosk page files, {@code /api/kiosk/**}</td><td>Everyone (it's the kiosk)</td></tr>
 *   <tr><td>GET {@link #PUBLIC_BRANDING} (team colours, logo, name)</td><td>Everyone (the kiosk and login page show them)</td></tr>
 *   <tr><td>{@code /admin/login}, {@code /admin/setup}, admin stylesheet, idle sign-out script</td><td>Everyone (you must be able to reach the login page!)</td></tr>
 *   <tr><td>{@code /admin/account/password}, {@code /admin/kiosk}, {@code /admin/keep-alive}</td><td>Any signed-in account (change your own password; "open the kiosk"; "I'm still here")</td></tr>
 *   <tr><td>GET of the pages in {@link #MENTOR_READABLE_PAGES}</td><td>ADMIN or MENTOR (mentors are read-only)</td></tr>
 *   <tr><td>everything else under {@code /admin/**}</td><td>ADMIN only - every change, every CSV download, accounts</td></tr>
 *   <tr><td>anything else</td><td>Nobody ("deny by default" - new URLs are locked until you add a rule)</td></tr>
 * </table>
 *
 * <p>Someone who isn't signed in and opens an admin page is redirected to {@code /admin/login}.
 *
 * <h2>CSRF protection</h2>
 * "Cross-site request forgery" is when another web page tricks your browser into submitting a
 * form to our app while you're signed in. Spring Security blocks it by putting a secret token in
 * every form; Thymeleaf adds that hidden field automatically to forms that use {@code th:action}.
 * The kiosk API is exempt: it has no sign-in to abuse, and it only accepts JSON, which other
 * sites can't send without permission.
 *
 * <p>The token belongs to the browser's session, so a form left open after its session ended
 * (Pi restarted, signed out in another tab...) is refused when submitted. {@link
 * ExpiredFormAccessDeniedHandler} explains that as "This page expired" (issue #70) rather than
 * showing the "You don't have access" page.
 *
 * <h2>Adding a page</h2>
 * Put admin pages under {@code /admin/...} and they are protected automatically. Public pages
 * need an explicit {@code permitAll()} rule - think hard (FERPA) before adding one.
 *
 * <p>({@code @Bean} methods are explained in {@link TimeConfig}.)
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    /**
     * Content-Security-Policy: the browser may only load scripts, styles and images from this
     * app itself - no inline scripts, no outside sites. This makes cross-site-scripting bugs far
     * harder to exploit. It's why the HTML templates contain no {@code <script>} blocks or
     * {@code style="..."} attributes.
     */
    static final String CONTENT_SECURITY_POLICY =
            "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; "
                    + "connect-src 'self'; frame-ancestors 'none'; form-action 'self'; base-uri 'none'";

    private static final String ADMIN = AccountRole.ADMIN.name();
    private static final String MENTOR = AccountRole.MENTOR.name();

    /**
     * The admin-area pages a MENTOR may view (GET requests only). A {@code *} matches exactly one
     * path segment, so {@code /admin/students/*}{@code /timesheet} matches {@code /admin/students/42/timesheet}
     * but not {@code /admin/students/42/edit} or {@code /admin/students/42/timesheet.csv}.
     *
     * <p>To give mentors another read-only page, add its URL here (and hide any edit buttons on it with
     * {@code sec:authorize="hasRole('ADMIN')"}). Never add a URL that changes data.
     */
    static final String[] MENTOR_READABLE_PAGES = {
            "/admin",
            "/admin/students",
            "/admin/students/*/timesheet",
            "/admin/mentors",
            "/admin/groups",
            "/admin/groups/*/members",
            "/admin/forms",
            "/admin/timesheets",
            "/admin/reports",
            "/admin/reports/team",
            "/admin/reports/daily",
            "/admin/reports/roster",
            "/admin/reports/requirements",
            "/admin/reports/mentors",
            // NOT "/admin/reports/qualification" (issue #49): competition qualification results
            // are for admins only, by the owner's decision. Don't add it here.
    };

    /**
     * The team branding URLs ({@code branding.BrandingController}) - the stylesheet with the banner
     * colours, the logo and the team name/number for the kiosk. Public because the kiosk and the
     * login page show them, and none of it is private. GET only: changing them is admin-only.
     */
    static final String[] PUBLIC_BRANDING = {
            "/branding/theme.css",
            "/branding/logo.png",
            "/branding/info",
    };

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   LoginAttemptService loginAttempts,
                                                   AdminAccountRepository accounts) throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        // Internal forwards (e.g. "/" -> index.html) and error pages are re-checked
                        // by Spring Security; let them through so they render normally.
                        .dispatcherTypeMatchers(DispatcherType.FORWARD, DispatcherType.ERROR).permitAll()
                        // The kiosk.
                        .requestMatchers("/", "/index.html", "/kiosk.js", "/kiosk.css", "/kiosk-banner.js",
                                "/favicon.ico").permitAll()
                        // Team name/number, banner colours and logo (kiosk banner, admin top bar).
                        .requestMatchers(HttpMethod.GET, PUBLIC_BRANDING).permitAll()
                        .requestMatchers("/api/kiosk/**").permitAll()
                        // Reachable before signing in.
                        // admin-idle.js is the idle sign-out timer (issue #39). Every admin page loads
                        // it, including the login page and mentors' pages, so it must be public like
                        // the stylesheet. It contains no data - just code.
                        .requestMatchers("/admin/login", "/admin/setup", "/admin/admin.css", "/admin/admin-idle.js",
                                "/error").permitAll()
                        // Anyone signed in (admin or mentor) may change their own password.
                        .requestMatchers("/admin/account/password").hasAnyRole(ADMIN, MENTOR)
                        // "Open the kiosk" confirmation (top-bar Kiosk link) - it only signs you out.
                        .requestMatchers(HttpMethod.GET, "/admin/kiosk").hasAnyRole(ADMIN, MENTOR)
                        // "I'm still working" ping from admin-idle.js (AdminKeepAliveController).
                        .requestMatchers(HttpMethod.GET, "/admin/keep-alive").hasAnyRole(ADMIN, MENTOR)
                        // Mentors may LOOK at these pages (GET only - never change anything).
                        // CSV downloads (".csv") are deliberately not listed: exports stay admin-only.
                        .requestMatchers(HttpMethod.GET, MENTOR_READABLE_PAGES).hasAnyRole(ADMIN, MENTOR)
                        // Everything else under /admin needs an admin.
                        .requestMatchers("/admin/**").hasRole(ADMIN)
                        // Deny by default.
                        .anyRequest().denyAll())
                .csrf(csrf -> csrf.ignoringRequestMatchers("/api/kiosk/**"))
                // What happens when a request is refused. An out-of-date form (its CSRF token
                // belongs to a session that has ended) gets "This page expired" instead of
                // "You don't have access"; real refusals are unchanged (issue #70). Spring
                // Security also uses this handler for the CSRF check above.
                .exceptionHandling(exceptions -> exceptions.accessDeniedHandler(new ExpiredFormAccessDeniedHandler()))
                .formLogin(form -> form
                        .loginPage("/admin/login")            // our page (AdminLoginController)
                        .loginProcessingUrl("/admin/login")   // where the form POSTs; handled by Spring Security
                        // Goes to /admin, after noting which password this session signed in with
                        // (so a later password reset signs it out - see ActiveAccountFilter).
                        .successHandler(new PasswordFingerprintLoginSuccessHandler(accounts))
                        .failureUrl("/admin/login?error"))
                .logout(logout -> logout
                        .logoutUrl("/admin/logout")           // must be a POST (with the CSRF token)
                        // Where to go afterwards: the kiosk if the "Open the kiosk" page asked for it
                        // (to=kiosk), otherwise the login page. Only these two fixed places, so the
                        // parameter can't be used to send people to another website.
                        .logoutSuccessHandler((request, response, authentication) -> response.sendRedirect(
                                request.getContextPath()
                                        + ("kiosk".equals(request.getParameter("to")) ? "/" : "/admin/login?logout"))))
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY))
                        .frameOptions(frame -> frame.deny())
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                        // No HSTS ("always use HTTPS for this host" for a year). The kiosk is
                        // deliberately still plain HTTP on port 8080 (proxy/Caddyfile), and HSTS
                        // would make a browser that once visited the admin area refuse it.
                        // The proxy redirects admin pages to HTTPS instead.
                        .httpStrictTransportSecurity(hsts -> hsts.disable()))
                // Spring Security also adds "Cache-Control: no-store" (pages and API responses
                // contain student data) and "X-Content-Type-Options: nosniff" by default.
                .addFilterBefore(new LoginThrottleFilter(loginAttempts), UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new ActiveAccountFilter(accounts), AuthorizationFilter.class)
                // Opening the kiosk page while signed in signs you out (shared shop computers).
                .addFilterBefore(new KioskVisitSignOutFilter(), AuthorizationFilter.class);
        return http.build();
    }

    /**
     * How passwords are hashed. The "delegating" encoder uses BCrypt today and stores hashes as
     * {@code {bcrypt}...}; the prefix means we could move to a stronger algorithm later and old
     * hashes would still work.
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }
}
