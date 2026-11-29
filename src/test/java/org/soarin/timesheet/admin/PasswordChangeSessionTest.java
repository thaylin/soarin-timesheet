package org.soarin.timesheet.admin;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.soarin.timesheet.account.AdminAccount;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Changing or resetting a password ends the account's other signed-in sessions
 * ({@code ActiveAccountFilter}) - but not the session you changed your own password from.
 */
class PasswordChangeSessionTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    private static final String NEW_PASSWORD = "a brand new passphrase";

    /** Signs in through the real login form and returns the browser session. */
    private MockHttpSession signIn(String username, String password) throws Exception {
        MockHttpSession session = (MockHttpSession) mvc.perform(formLogin("/admin/login").user(username).password(password))
                .andExpect(redirectedUrl("/admin"))
                .andReturn().getRequest().getSession(false);
        mvc.perform(get("/admin").session(session)).andExpect(status().isOk()); // first click
        return session;
    }

    @Test
    void anAdminResettingSomeonesPasswordSignsOutTheirSessions() throws Exception {
        createAdmin("chris");
        AdminAccount pat = createAdmin("pat");
        MockHttpSession patsSession = signIn("pat", TEST_PASSWORD);

        accountService.resetPassword(pat.getId(), NEW_PASSWORD, "chris");

        mvc.perform(get("/admin").session(patsSession))
                .andExpect(redirectedUrl("/admin/login?passwordChanged"));
        // ...and the new password works.
        signIn("pat", NEW_PASSWORD);
    }

    @Test
    void aSessionThatHeldBackItsFirstRequestIsStillSignedOutByAReset() throws Exception {
        // Review finding: sign in with the old password but DON'T follow the redirect to /admin...
        createAdmin("chris");
        AdminAccount pat = createAdmin("pat");
        MockHttpSession held = (MockHttpSession) mvc.perform(formLogin("/admin/login").user("pat").password(TEST_PASSWORD))
                .andExpect(redirectedUrl("/admin"))
                .andReturn().getRequest().getSession(false);

        // ...an admin resets the password meanwhile...
        accountService.resetPassword(pat.getId(), NEW_PASSWORD, "chris");

        // ...the held-back session must not adopt the new password's fingerprint.
        mvc.perform(get("/admin").session(held)).andExpect(redirectedUrl("/admin/login?passwordChanged"));
    }

    @Test
    void changingYourOwnPasswordKeepsThisSessionButEndsYourOthers() throws Exception {
        createAdmin("chris");
        MockHttpSession laptop = signIn("chris", TEST_PASSWORD);
        MockHttpSession shopComputer = signIn("chris", TEST_PASSWORD);

        mvc.perform(post("/admin/account/password").session(laptop).with(csrf())
                        .param("currentPassword", TEST_PASSWORD)
                        .param("password", NEW_PASSWORD).param("confirmPassword", NEW_PASSWORD))
                .andExpect(redirectedUrl("/admin"));

        mvc.perform(get("/admin").session(laptop)).andExpect(status().isOk());
        mvc.perform(get("/admin").session(shopComputer))
                .andExpect(redirectedUrl("/admin/login?passwordChanged"));
    }

    @Test
    void sessionsCarryOnNormallyWhenNothingChanged() throws Exception {
        createAdmin("chris");
        MockHttpSession session = signIn("chris", TEST_PASSWORD);
        mvc.perform(get("/admin/students").session(session)).andExpect(status().isOk());
        mvc.perform(get("/admin/accounts").session(session)).andExpect(status().isOk());
    }
}
