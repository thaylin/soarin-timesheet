package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The "Kiosk" link in the admin top bar (GitHub issue #34): it asks to confirm, then signs you out
 * and opens the kiosk; and opening the kiosk page any other way while signed in also signs you out.
 */
class KioskLinkTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    /** Signs in through the real login form and returns the browser session. */
    private MockHttpSession signIn(String username) throws Exception {
        MockHttpSession session = (MockHttpSession) mvc.perform(formLogin("/admin/login").user(username).password(TEST_PASSWORD))
                .andExpect(redirectedUrl("/admin"))
                .andReturn().getRequest().getSession(false);
        mvc.perform(get("/admin").session(session)).andExpect(status().isOk());
        return session;
    }

    private void assertSignedOut(MockHttpSession session) throws Exception {
        mvc.perform(get("/admin").session(session)).andExpect(redirectedUrlPattern("**/admin/login"));
    }

    @Test
    void theTopBarHasAKioskLinkForAdminsAndMentors() throws Exception {
        createAdmin("chris");
        createMentor("mona");
        mvc.perform(get("/admin").session(signIn("chris")))
                .andExpect(content().string(containsString("href=\"/admin/kiosk\"")));
        mvc.perform(get("/admin").session(signIn("mona")))
                .andExpect(content().string(containsString("href=\"/admin/kiosk\"")));
    }

    @Test
    void theConfirmationPageNeedsTheBoxTicked() throws Exception {
        createAdmin("chris");
        String html = mvc.perform(get("/admin/kiosk").session(signIn("chris")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("action=\"/admin/logout\"")
                .contains("name=\"to\" value=\"kiosk\"")
                .contains("Sign me out of the admin area and open the kiosk")
                .contains("Cancel");
        // The checkbox is required, so the browser won't submit until it's ticked.
        assertThat(html).containsPattern("<input(?=[^>]*type=\"checkbox\")(?=[^>]*name=\"confirm\")(?=[^>]*required)[^>]*>");
    }

    @Test
    void confirmingSignsYouOutAndOpensTheKiosk() throws Exception {
        createAdmin("chris");
        MockHttpSession session = signIn("chris");

        mvc.perform(post("/admin/logout").session(session).with(csrf()).param("to", "kiosk").param("confirm", "yes"))
                .andExpect(redirectedUrl("/"));

        assertSignedOut(session);
    }

    @Test
    void theNormalSignOutStillGoesToTheLoginPage() throws Exception {
        createAdmin("chris");
        mvc.perform(post("/admin/logout").session(signIn("chris")).with(csrf()))
                .andExpect(redirectedUrl("/admin/login?logout"));
        // Anything other than "kiosk" is ignored - it can't send people to another website.
        mvc.perform(post("/admin/logout").session(signIn("chris")).with(csrf()).param("to", "https://evil.example"))
                .andExpect(redirectedUrl("/admin/login?logout"));
    }

    @Test
    void openingTheKioskPageWhileSignedInSignsYouOut() throws Exception {
        createAdmin("chris");
        MockHttpSession session = signIn("chris");

        mvc.perform(get("/").session(session)).andExpect(status().isOk()); // the kiosk still loads

        assertSignedOut(session);
    }

    @Test
    void theKioskStillWorksNormallyWhenNobodyIsSignedIn() throws Exception {
        mvc.perform(get("/")).andExpect(status().isOk());
        mvc.perform(get("/kiosk.js")).andExpect(status().isOk());
    }

    @Test
    void loadingTheKioskScriptOrStylesDoesNotSignYouOut() throws Exception {
        // Only the kiosk page itself counts, not its files (e.g. a cached kiosk.css on an admin page).
        createAdmin("chris");
        MockHttpSession session = signIn("chris");
        mvc.perform(get("/kiosk.css").session(session)).andExpect(status().isOk());
        mvc.perform(get("/admin").session(session)).andExpect(status().isOk());
    }

    @Test
    void theConfirmationPageNeedsASignIn() throws Exception {
        mvc.perform(get("/admin/kiosk")).andExpect(redirectedUrlPattern("**/admin/login"));
    }
}
