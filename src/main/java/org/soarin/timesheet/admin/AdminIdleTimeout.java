package org.soarin.timesheet.admin;

import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import java.time.Duration;
import org.soarin.timesheet.config.ShopProperties;
import org.springframework.stereotype.Component;

/**
 * Idle sign-out for the admin area (GitHub issue #39): after {@code soarin.admin-idle-timeout}
 * (5 minutes by default) with no mouse or keyboard activity, an admin page signs out and goes back
 * to the kiosk, so a shared shop computer is never left signed in.
 *
 * <h2>How the pieces fit together</h2>
 * <ol>
 *   <li><b>The browser does the timing.</b> Every admin page loads {@code static/admin/admin-idle.js}
 *       (via the {@code head} fragment in {@code templates/admin/fragments.html}). It watches for
 *       mouse, keyboard, scroll and touch activity, shows a "Still there?" warning
 *       {@link #warningSeconds()} before the end, and then opens the kiosk page. Opening the kiosk
 *       page signs you out ({@code KioskVisitSignOutFilter}) - the same thing that happens when
 *       you open the kiosk any other way.</li>
 *   <li><b>Activity keeps the server session alive.</b> Typing into a long form doesn't talk to the
 *       server, so the script calls {@code GET /admin/keep-alive} ({@link AdminKeepAliveController})
 *       at most once every {@link #keepAliveSeconds()} while you're active.</li>
 *   <li><b>The server is the backstop.</b> If the browser is closed, or its script can't run, the
 *       server forgets the sign-in by itself: {@link #sessionCreated} gives every session a
 *       lifetime of the idle timeout plus {@link #SERVER_MARGIN}. The margin makes sure the server
 *       never ends a session the browser still thinks is alive (the last keep-alive can be up to a
 *       minute older than the last keypress).</li>
 * </ol>
 *
 * <h2>Spring / servlet notes for maintainers</h2>
 * <ul>
 *   <li>{@code @Component("adminIdle")} makes Spring create one instance at startup, under the
 *       bean name {@code adminIdle}. Thymeleaf templates can call it with {@code ${@adminIdle.seconds()}}
 *       (the {@code @} means "the Spring bean called...").</li>
 *   <li>Because it implements {@link HttpSessionListener}, Spring Boot also registers it with the
 *       web server (Tomcat), which calls {@link #sessionCreated} every time a new browser session
 *       starts. Tomcat has already applied its default timeout at that point, so ours wins. (This
 *       replaces the old {@code server.servlet.session.timeout: 30m} in {@code application.yml}.)</li>
 * </ul>
 */
@Component("adminIdle")
public class AdminIdleTimeout implements HttpSessionListener {

    /**
     * Extra time the server keeps a session beyond the browser's idle timeout. See the class
     * documentation ("the server is the backstop") for why it must be more than
     * {@link #keepAliveSeconds()}.
     */
    static final Duration SERVER_MARGIN = Duration.ofMinutes(2);

    /** The "Still there?" warning appears this long before the sign-out (issue #39 suggested ~30 s). */
    private static final long WARNING_SECONDS = 30;

    /** While someone is active, the page pings the server at most this often. */
    private static final long KEEP_ALIVE_SECONDS = 60;

    /** The shortest idle timeout we accept, so a typo like "5s" can't make the admin area unusable. */
    static final Duration MINIMUM = Duration.ofMinutes(1);

    private final Duration idleTimeout;

    /** Spring passes in the {@code soarin:} settings from {@code application.yml} / environment. */
    public AdminIdleTimeout(ShopProperties properties) {
        Duration configured = properties.adminIdleTimeout();
        this.idleTimeout = configured.compareTo(MINIMUM) < 0 ? MINIMUM : configured;
    }

    /** Idle time, in whole seconds, before an admin page signs out and opens the kiosk. */
    public long seconds() {
        return idleTimeout.toSeconds();
    }

    /**
     * How many seconds before the sign-out the "Still there?" warning appears. Never more than
     * half the timeout, so a short timeout doesn't start with the warning already showing.
     */
    public long warningSeconds() {
        return Math.min(WARNING_SECONDS, seconds() / 2);
    }

    /** Minimum gap, in seconds, between keep-alive calls while the person is active. */
    public long keepAliveSeconds() {
        return KEEP_ALIVE_SECONDS;
    }

    /** The server-side lifetime of an idle session: the idle timeout plus {@link #SERVER_MARGIN}. */
    public Duration serverSessionTimeout() {
        return idleTimeout.plus(SERVER_MARGIN);
    }

    /**
     * Called by Tomcat whenever a new session starts. Sets how long the session may sit unused
     * before the server throws it away (and with it, the sign-in).
     */
    @Override
    public void sessionCreated(HttpSessionEvent event) {
        event.getSession().setMaxInactiveInterval((int) serverSessionTimeout().toSeconds());
    }
}
