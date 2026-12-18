package org.soarin.timesheet.admin;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.config.AppVersion;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * What the admin pages show on a <b>development build</b>: {@code main} between releases, whose
 * {@code pom.xml} says e.g. {@code 2.0.0-dev} (docs/RELEASING.md, "Right after tagging").
 *
 * <p>{@code pom.xml} says a plain number on release commits, so the real {@link AppVersion}
 * can't be relied on to show this case (and the test must not change meaning at each release). {@link MockitoBean} swaps in a stand-in that
 * reports {@code 2.0.0-dev}; it keeps the bean name {@code appVersion} that templates use. (A
 * test class with a stand-in bean gets its own Spring context, started once for this class.)
 *
 * <p>Pages are also opened with a query parameter: Thymeleaf's restricted mode applies there (see
 * {@link AppVersionPageTest}).
 */
class AppVersionDevPageTest extends IntegrationTest {

    private static final RequestPostProcessor ADMIN = user("testadmin").roles("ADMIN");
    private static final String DEV_DISPLAY = "v2.0.0-dev (development build, not a release)";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AppVersion appVersion;

    @BeforeEach
    void devBuildAndAnAdmin() {
        when(appVersion.version()).thenReturn("2.0.0-dev");
        when(appVersion.isRelease()).thenReturn(false);
        when(appVersion.display()).thenReturn(DEV_DISPLAY);
        // Without any account every admin page redirects to first-run setup.
        createAdmin("testadmin");
    }

    @Test
    void theFooterSaysItIsNotARelease() throws Exception {
        mvc.perform(get("/admin").with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(DEV_DISPLAY)));
        mvc.perform(get("/admin/students").param("q", "x").with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(DEV_DISPLAY)));
    }

    @Test
    void settingsExplainsWhatADevelopmentBuildIs() throws Exception {
        mvc.perform(get("/admin/settings").with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(DEV_DISPLAY)))
                .andExpect(content().string(containsString("id=\"not-a-release\"")))
                .andExpect(content().string(containsString("the live Pi should only run")));
        mvc.perform(get("/admin/settings").param("from", "x").with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"not-a-release\"")));
    }
}
