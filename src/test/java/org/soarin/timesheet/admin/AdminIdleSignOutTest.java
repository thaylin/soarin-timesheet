package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.HttpSessionEvent;
import java.time.Duration;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.config.ShopProperties;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Admin idle sign-out (GitHub issue #39): after 5 minutes without activity an admin page signs out
 * and returns to the kiosk.
 *
 * <p>The countdown itself runs in the browser ({@code static/admin/admin-idle.js}), which these
 * Java tests can't execute. So they check everything around it: every admin page loads the script
 * with the right settings, the script and the keep-alive URL are reachable by the right people,
 * the kiosk page (where the script sends you) really ends the sign-in, and the server's own
 * session timeout backs it all up. See {@link AdminIdleTimeout} for the design.
 */
class AdminIdleSignOutTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AdminIdleTimeout adminIdle;

    /** Signs in through the real login form and returns the browser session. */
    private MockHttpSession signIn(String username) throws Exception {
        return (MockHttpSession) mvc.perform(formLogin("/admin/login").user(username).password(TEST_PASSWORD))
                .andExpect(redirectedUrl("/admin"))
                .andReturn().getRequest().getSession(false);
    }

    @Test
    void theDefaultIsFiveMinutesWithAThirtySecondWarning() {
        assertThat(adminIdle.seconds()).isEqualTo(300);
        assertThat(adminIdle.warningSeconds()).isEqualTo(30);
        assertThat(adminIdle.keepAliveSeconds()).isEqualTo(60);
    }

    @Test
    void adminPagesLoadTheIdleScriptWithItsSettings() throws Exception {
        createAdmin("idleadmin");
        String html = mvc.perform(get("/admin/students").session(signIn("idleadmin")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("src=\"/admin/admin-idle.js\"")
                .contains("<meta name=\"soarin-admin-idle-seconds\" content=\"300\">")
                .contains("<meta name=\"soarin-admin-idle-warning-seconds\" content=\"30\">")
                .contains("<meta name=\"soarin-admin-idle-keep-alive-seconds\" content=\"60\">")
                .contains("<meta name=\"soarin-admin-idle-keep-alive-url\" content=\"/admin/keep-alive\">")
                .contains("<meta name=\"soarin-admin-idle-kiosk-url\" content=\"/\">")
                .contains("soarin-admin-idle-signed-in");
    }

    /**
     * Regression: the first version put these settings in th:data-* attributes, which Thymeleaf
     * evaluates in "restricted" mode - every admin page opened with request parameters (a report
     * date range, a form that failed validation) crashed. Open one with parameters to be sure.
     */
    @Test
    void pagesWithRequestParametersStillRender() throws Exception {
        createAdmin("idleadmin");
        mvc.perform(get("/admin/reports/team").param("from", "2026-01-01").param("to", "2026-01-31")
                        .session(signIn("idleadmin")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("soarin-admin-idle-seconds")));
    }

    @Test
    void mentorPagesLoadItToo() throws Exception {
        createMentor("idlementor");
        mvc.perform(get("/admin").session(signIn("idlementor")))
                .andExpect(content().string(containsString("src=\"/admin/admin-idle.js\"")))
                .andExpect(content().string(containsString("soarin-admin-idle-signed-in")));
    }

    @Test
    void theLoginPageAlsoReturnsToTheKioskButSendsNoKeepAlives() throws Exception {
        createAdmin("idleadmin");
        String html = mvc.perform(get("/admin/login"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("src=\"/admin/admin-idle.js\"")
                .contains("soarin-admin-idle-seconds")
                .doesNotContain("soarin-admin-idle-signed-in");
    }

    @Test
    void theScriptIsPublicLikeTheStylesheet() throws Exception {
        mvc.perform(get("/admin/admin-idle.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("soarin-admin-idle")));
    }

    @Test
    void keepAliveWorksForAnySignedInAccount() throws Exception {
        createAdmin("idleadmin");
        createMentor("idlementor");
        mvc.perform(get("/admin/keep-alive").session(signIn("idleadmin"))).andExpect(status().isNoContent());
        mvc.perform(get("/admin/keep-alive").session(signIn("idlementor"))).andExpect(status().isNoContent());
    }

    @Test
    void keepAliveCannotBeUsedWithoutSigningIn() throws Exception {
        // The script treats this redirect as "already signed out" and opens the kiosk.
        mvc.perform(get("/admin/keep-alive")).andExpect(redirectedUrlPattern("**/admin/login"));
    }

    @Test
    void whereTheScriptGoesTheKioskEndsTheSignIn() throws Exception {
        createAdmin("idleadmin");
        MockHttpSession session = signIn("idleadmin");

        // admin-idle.js opens data-kiosk-url ("/") when time is up.
        mvc.perform(get("/").session(session)).andExpect(status().isOk());

        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void theServerForgetsAnIdleSessionShortlyAfterTheBrowserWould() {
        MockHttpSession session = new MockHttpSession();
        adminIdle.sessionCreated(new HttpSessionEvent(session));
        // 5 minutes + 2 minutes' margin (see AdminIdleTimeout.SERVER_MARGIN).
        assertThat(session.getMaxInactiveInterval()).isEqualTo(7 * 60);
    }

    @Test
    void theTimeoutCanBeChangedButNotMadeUselesslyShort() {
        ZoneId zone = ZoneId.of("America/New_York");
        Duration window = Duration.ofSeconds(60);

        AdminIdleTimeout ten = new AdminIdleTimeout(new ShopProperties(zone, window, Duration.ofMinutes(10)));
        assertThat(ten.seconds()).isEqualTo(600);
        assertThat(ten.serverSessionTimeout()).isEqualTo(Duration.ofMinutes(12));

        // A typo such as "5s" is raised to one minute, and the warning shrinks to fit.
        AdminIdleTimeout tiny = new AdminIdleTimeout(new ShopProperties(zone, window, Duration.ofSeconds(5)));
        assertThat(tiny.seconds()).isEqualTo(60);
        assertThat(tiny.warningSeconds()).isEqualTo(30);
    }
}
