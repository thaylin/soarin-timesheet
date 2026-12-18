package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.config.ExpiredFormAccessDeniedHandler;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Forms submitted with an out-of-date security (CSRF) token - GitHub issue #70 and
 * {@link ExpiredFormAccessDeniedHandler}.
 *
 * <p>How the tests make a "stale" form: Spring Security's test helper {@code csrf()} adds a valid
 * token like a real page would; {@code csrf().useInvalidToken()} adds a wrong one (what a page
 * from an ended session sends); leaving it out entirely is a form with no token at all.
 *
 * <p>Note: MockMvc doesn't render Spring Boot's error page (that's a separate internal request
 * in the real server), so for other forms these tests check the 403 and the "expiredForm" marker
 * that {@code templates/error.html} reads. The CI "https" job checks the real page's wording.
 */
class ExpiredFormTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @BeforeEach
    void accounts() {
        createAdmin("chris");
        createMentor("mona");
    }

    @Test
    void staleSignInFormGoesBackToTheSignInPage() throws Exception {
        mvc.perform(post("/admin/login").with(csrf().useInvalidToken())
                        .param("username", "chris").param("password", TEST_PASSWORD))
                .andExpect(redirectedUrl("/admin/login?expired"))
                .andExpect(unauthenticated());
    }

    @Test
    void signInFormWithNoTokenAtAllGoesBackToTheSignInPage() throws Exception {
        mvc.perform(post("/admin/login").param("username", "chris").param("password", TEST_PASSWORD))
                .andExpect(redirectedUrl("/admin/login?expired"))
                .andExpect(unauthenticated());
    }

    /** The page it lands on (opened WITH the query parameter, as the browser does). */
    @Test
    void signInPageExplainsThatThePageExpired() throws Exception {
        mvc.perform(get("/admin/login").param("expired", ""))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("This page expired. Please sign in again.")));
        // Without ?expired the message isn't there.
        String plain = mvc.perform(get("/admin/login")).andReturn().getResponse().getContentAsString();
        assertThat(plain).doesNotContain("This page expired");
    }

    /** A fresh page (valid token) still signs in normally. */
    @Test
    void aFreshSignInFormStillWorks() throws Exception {
        mvc.perform(formLogin("/admin/login").user("chris").password(TEST_PASSWORD))
                .andExpect(redirectedUrl("/admin"))
                .andExpect(authenticated());
    }

    /** Other admin forms: refused (nothing saved) and marked so the error page says "expired". */
    @Test
    void otherStaleAdminFormsAreRefusedAsExpired() throws Exception {
        mvc.perform(post("/admin/students").with(user("chris").roles("ADMIN")).with(csrf().useInvalidToken())
                        .param("studentNumber", "1").param("firstName", "A").param("lastName", "B"))
                .andExpect(status().isForbidden())
                .andExpect(request().attribute(ExpiredFormAccessDeniedHandler.EXPIRED_FORM_ATTRIBUTE, true));
        assertThat(students.count()).isZero();

        // Signing out from a stale page is the same (the sign-out button is a form too).
        mvc.perform(post("/admin/logout").with(user("chris").roles("ADMIN")))
                .andExpect(status().isForbidden())
                .andExpect(request().attribute(ExpiredFormAccessDeniedHandler.EXPIRED_FORM_ATTRIBUTE, true));
    }

    /** A real "no access" (a read-only mentor trying an admin change) is NOT called "expired". */
    @Test
    void realRefusalsAreUnchanged() throws Exception {
        mvc.perform(post("/admin/students").with(user("mona").roles("MENTOR")).with(csrf())
                        .param("studentNumber", "1").param("firstName", "A").param("lastName", "B"))
                .andExpect(status().isForbidden())
                .andExpect(request().attribute(ExpiredFormAccessDeniedHandler.EXPIRED_FORM_ATTRIBUTE, nullValue()));
        assertThat(students.count()).isZero();
    }
}
