package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.config.AppVersion;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.info.BuildProperties;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * The running version (GitHub issue #51) is shown in the admin footer and on Settings, but not on
 * the kiosk or to people who aren't signed in.
 *
 * <p>Several pages are opened <b>with query parameters</b> on purpose: Thymeleaf evaluates some
 * attributes in a "restricted mode" on such requests that refuses calls to Spring beans like
 * {@code @appVersion}, which has broken admin pages before.
 */
class AppVersionPageTest extends IntegrationTest {

    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");
    private static final RequestPostProcessor MONA = user("mona").roles("MENTOR");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AppVersion appVersion;

    /**
     * Spring Boot only creates this bean when {@code META-INF/build-info.properties} exists, i.e.
     * when the {@code build-info} goal in pom.xml ran. If someone removes that from pom.xml, this
     * test fails instead of every Pi quietly showing "development build".
     */
    @Autowired
    private BuildProperties buildProperties;

    /**
     * With no accounts at all, the app sends every admin page (even the login page) to first-run
     * setup. Create one admin and one mentor so the pages render normally. ({@code user(...)} above
     * only fakes who is signed in; it doesn't create accounts.)
     */
    @BeforeEach
    void createAccounts() {
        createAdmin("chris");
        createMentor("mona");
    }

    private String expected() {
        return "v" + buildProperties.getVersion();
    }

    @Test
    void theVersionComesFromPomXml() {
        assertThat(buildProperties.getVersion()).matches("\\d+\\.\\d+\\.\\d+.*");
        assertThat(appVersion.version()).isEqualTo(buildProperties.getVersion());
        // "v1.0.0" on a release commit; "v2.0.0-dev (development build, not a release)" on main
        // between releases (docs/RELEASING.md). Either way it starts with "v" + the pom version.
        assertThat(appVersion.display()).startsWith(expected());
        assertThat(appVersion.display().endsWith("(development build, not a release)"))
                .isEqualTo(!appVersion.isRelease());
    }

    @Test
    void theAdminFooterShowsTheVersionForAdminsAndMentors() throws Exception {
        mvc.perform(get("/admin").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("class=\"admin-footer\"")))
                .andExpect(content().string(containsString(expected())));
        mvc.perform(get("/admin").with(MONA))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(expected())));
    }

    @Test
    void theFooterWorksOnPagesOpenedWithQueryParameters() throws Exception {
        mvc.perform(get("/admin/reports/team").param("from", "2026-11-01").param("to", "2026-11-20").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(expected())));
        mvc.perform(get("/admin/students").param("q", "smith").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(expected())));
    }

    @Test
    void settingsShowsTheVersionInAboutThisInstall() throws Exception {
        mvc.perform(get("/admin/settings").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("About this install")))
                .andExpect(content().string(containsString(expected())))
                .andExpect(content().string(containsString("docs/UPDATING.md")));
        // The "not a release" note shows only between releases (AppVersionDevPageTest covers it).
        if (appVersion.isRelease()) {
            mvc.perform(get("/admin/settings").with(CHRIS))
                    .andExpect(content().string(not(containsString("not-a-release"))));
        }
        // Same page with a query parameter (Thymeleaf restricted mode, see the class comment).
        mvc.perform(get("/admin/settings").param("from", "x").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(expected())));
    }

    @Test
    void theLoginPageAndTheKioskDoNotShowTheVersion() throws Exception {
        mvc.perform(get("/admin/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("admin-footer"))))
                .andExpect(content().string(not(containsString(expected()))));
        mvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(expected()))));
    }
}
