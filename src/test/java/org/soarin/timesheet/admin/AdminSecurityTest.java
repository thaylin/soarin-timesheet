package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.account.AccountRole;
import org.soarin.timesheet.account.AdminAccount;
import org.soarin.timesheet.account.AdminAccountRepository;
import org.soarin.timesheet.account.LoginAttemptService;
import org.soarin.timesheet.groups.StudentGroup;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.soarin.timesheet.timelog.TimeEntry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * End-to-end tests of who can reach what (see {@code SecurityConfig}), sign-in, the first-run
 * setup screen, and that every admin page renders.
 *
 * <p>Spring Security test helpers used here:
 * <ul>
 *   <li>{@code user("chris").roles("ADMIN")} - pretend chris is signed in for one request. The
 *       account must exist in the database too (see {@link IntegrationTest#createAdmin}).</li>
 *   <li>{@code csrf()} - include a valid CSRF token, like a real form would.</li>
 *   <li>{@code formLogin(...)} - submit the real login form.</li>
 * </ul>
 */
class AdminSecurityTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AdminAccountRepository accounts;

    private static RequestPostProcessor admin(String username) {
        return user(username).roles("ADMIN");
    }

    @Nested
    class PublicAndProtectedUrls {

        @Test
        void kioskStaysPublicAndNeedsNoCsrfToken() throws Exception {
            mvc.perform(get("/")).andExpect(status().isOk());
            mvc.perform(post("/api/kiosk/scan").contentType(MediaType.APPLICATION_JSON).content("{\"studentId\":\"1\"}"))
                    .andExpect(status().isOk());
        }

        @Test
        void adminPagesRedirectAnonymousVisitorsToLogin() throws Exception {
            createAdmin("chris");
            mvc.perform(get("/admin")).andExpect(redirectedUrlPattern("**/admin/login"));
            mvc.perform(get("/admin/students")).andExpect(redirectedUrlPattern("**/admin/login"));
            mvc.perform(get("/admin/accounts")).andExpect(redirectedUrlPattern("**/admin/login"));
        }

        @Test
        void unknownUrlsAreDeniedByDefault() throws Exception {
            mvc.perform(get("/some/new/endpoint")).andExpect(status().is3xxRedirection());
            createAdmin("chris");
            mvc.perform(get("/some/new/endpoint").with(admin("chris"))).andExpect(status().isForbidden());
        }

        @Test
        void adminStylesheetIsPublicSoTheLoginPageIsStyled() throws Exception {
            mvc.perform(get("/admin/admin.css")).andExpect(status().isOk());
        }

        @Test
        void adminFormsRequireACsrfToken() throws Exception {
            createAdmin("chris");
            mvc.perform(post("/admin/students").with(admin("chris"))
                            .param("studentNumber", "1").param("firstName", "A").param("lastName", "B"))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    class FirstRunSetup {

        @Test
        void loginPageSendsYouToSetupWhenThereAreNoAccounts() throws Exception {
            mvc.perform(get("/admin/login")).andExpect(redirectedUrl("/admin/setup"));
            mvc.perform(get("/admin/setup")).andExpect(status().isOk());
        }

        @Test
        void setupCreatesTheFirstAdminThenDisappears() throws Exception {
            mvc.perform(post("/admin/setup").with(csrf())
                            .param("username", "Chris").param("displayName", "Chris")
                            .param("password", TEST_PASSWORD).param("confirmPassword", TEST_PASSWORD))
                    .andExpect(redirectedUrl("/admin/login?setup"));

            assertThat(accounts.findByUsername("chris")).isPresent();
            mvc.perform(get("/admin/setup")).andExpect(redirectedUrl("/admin/login"));
            mvc.perform(get("/admin/login")).andExpect(status().isOk());
        }

        @Test
        void setupCannotBeUsedOnceAnAccountExists() throws Exception {
            createAdmin("chris");

            mvc.perform(post("/admin/setup").with(csrf())
                            .param("username", "intruder").param("displayName", "Intruder")
                            .param("password", TEST_PASSWORD).param("confirmPassword", TEST_PASSWORD))
                    .andExpect(redirectedUrl("/admin/login"));
            assertThat(accounts.findByUsername("intruder")).isEmpty();
        }

        @Test
        void mismatchedPasswordsAreRejected() throws Exception {
            mvc.perform(post("/admin/setup").with(csrf())
                            .param("username", "chris").param("displayName", "Chris")
                            .param("password", TEST_PASSWORD).param("confirmPassword", "something else entirely"))
                    .andExpect(status().isOk());
            assertThat(accounts.count()).isZero();
        }

        @Test
        void setupRequiresACsrfToken() throws Exception {
            mvc.perform(post("/admin/setup")
                            .param("username", "chris").param("displayName", "Chris")
                            .param("password", TEST_PASSWORD).param("confirmPassword", TEST_PASSWORD))
                    .andExpect(status().isForbidden());
            assertThat(accounts.count()).isZero();
        }
    }

    @Nested
    class SignIn {

        @Test
        void correctPasswordSignsIn() throws Exception {
            createAdmin("chris");

            mvc.perform(formLogin("/admin/login").user("CHRIS").password(TEST_PASSWORD))
                    .andExpect(authenticated().withUsername("chris"))
                    .andExpect(redirectedUrl("/admin"));
            assertThat(accounts.findByUsername("chris").orElseThrow().getLastLoginAt()).isNotNull();
        }

        @Test
        void wrongPasswordFails() throws Exception {
            createAdmin("chris");

            mvc.perform(formLogin("/admin/login").user("chris").password("not the password"))
                    .andExpect(unauthenticated())
                    .andExpect(redirectedUrl("/admin/login?error"));
        }

        @Test
        void fiveWrongPasswordsLockTheAccountEvenAgainstTheRightPassword() throws Exception {
            createAdmin("lockme");
            for (int i = 0; i < LoginAttemptService.MAX_FAILURES; i++) {
                mvc.perform(formLogin("/admin/login").user("lockme").password("guess number " + i));
            }

            mvc.perform(formLogin("/admin/login").user("lockme").password(TEST_PASSWORD))
                    .andExpect(unauthenticated())
                    .andExpect(redirectedUrl("/admin/login?locked"));
        }

        @Test
        void deactivatedAccountCannotSignIn() throws Exception {
            createAdmin("chris");
            AdminAccount pat = createAdmin("pat");
            accountService.setActive(pat.getId(), false, "chris");

            mvc.perform(formLogin("/admin/login").user("pat").password(TEST_PASSWORD))
                    .andExpect(unauthenticated())
                    .andExpect(redirectedUrl("/admin/login?error"));
        }

        @Test
        void deactivationSignsSomeoneOutOnTheirNextClick() throws Exception {
            createAdmin("chris");
            AdminAccount pat = createAdmin("pat");
            accountService.setActive(pat.getId(), false, "chris");

            mvc.perform(get("/admin").with(admin("pat")))
                    .andExpect(redirectedUrl("/admin/login?deactivated"));
        }

        /**
         * Someone at an unattended, signed-in computer must not be able to change the owner's
         * password without knowing the current one (Codex review on PR #2).
         */
        @Test
        void theResetPageCannotBeUsedOnYourOwnAccount() throws Exception {
            AdminAccount chris = createAdmin("chris");

            mvc.perform(get("/admin/accounts/" + chris.getId() + "/password").with(admin("chris")))
                    .andExpect(redirectedUrl("/admin/account/password"));

            mvc.perform(post("/admin/accounts/" + chris.getId() + "/password").with(admin("chris")).with(csrf())
                            .param("password", "attacker chosen passphrase")
                            .param("confirmPassword", "attacker chosen passphrase"))
                    .andExpect(status().isOk());

            // The old password still works; the attacker's doesn't.
            mvc.perform(formLogin("/admin/login").user("chris").password(TEST_PASSWORD))
                    .andExpect(authenticated());
            mvc.perform(formLogin("/admin/login").user("chris").password("attacker chosen passphrase"))
                    .andExpect(unauthenticated());
        }

        @Test
        void aRoleChangeSignsSomeoneOutOnTheirNextClick() throws Exception {
            createAdmin("chris");
            AdminAccount pat = createAdmin("pat");
            accountService.setRole(pat.getId(), AccountRole.MENTOR, "chris");

            // pat's session still says ADMIN - the filter notices the database now says MENTOR.
            mvc.perform(get("/admin").with(admin("pat")))
                    .andExpect(redirectedUrl("/admin/login?roleChanged"));
        }

        @Test
        void addingAnAccountDefaultsToMentorAndCanBeAnAdmin() throws Exception {
            createAdmin("chris");

            mvc.perform(post("/admin/accounts").with(admin("chris")).with(csrf())
                            .param("username", "mona").param("displayName", "Mona")
                            .param("password", TEST_PASSWORD).param("confirmPassword", TEST_PASSWORD))
                    .andExpect(redirectedUrl("/admin/accounts"));
            mvc.perform(post("/admin/accounts").with(admin("chris")).with(csrf())
                            .param("username", "pat").param("displayName", "Pat").param("role", "ADMIN")
                            .param("password", TEST_PASSWORD).param("confirmPassword", TEST_PASSWORD))
                    .andExpect(redirectedUrl("/admin/accounts"));

            assertThat(accounts.findByUsername("mona").orElseThrow().getRole()).isEqualTo(AccountRole.MENTOR);
            assertThat(accounts.findByUsername("pat").orElseThrow().getRole()).isEqualTo(AccountRole.ADMIN);
        }

        @Test
        void changeRoleFromTheAccountsPage() throws Exception {
            createAdmin("chris");
            AdminAccount pat = createAdmin("pat");

            mvc.perform(post("/admin/accounts/" + pat.getId() + "/role").with(admin("chris")).with(csrf())
                            .param("role", "MENTOR"))
                    .andExpect(redirectedUrl("/admin/accounts"));
            assertThat(accounts.findById(pat.getId()).orElseThrow().getRole()).isEqualTo(AccountRole.MENTOR);
        }

        @Test
        void signOut() throws Exception {
            createAdmin("chris");
            mvc.perform(post("/admin/logout").with(admin("chris")).with(csrf()))
                    .andExpect(redirectedUrl("/admin/login?logout"));
        }
    }

    /** Renders every admin page once - catches template mistakes that only show up at runtime. */
    @Nested
    class EveryPageRenders {

        @Test
        void allAdminPagesLoad() throws Exception {
            createAdmin("chris");
            AdminAccount pat = createAdmin("pat");
            Student ada = createStudent("123456", "Ada", "Lovelace");
            TimeEntry entry = entries.save(new TimeEntry(ada, clock.instant()));
            StudentGroup group = createGroup("Build", 60);
            putInGroups(ada, group);
            // A deactivated account, so its Delete confirmation page can be shown (issue #37).
            AdminAccount gone = createAdmin("gone");
            accountService.setActive(gone.getId(), false, "chris");
            // A group mentor (issue #46), for the mentor edit page with group checkboxes.
            Student sam = students.save(new Student("M-100", "Sam", "Smith",
                    org.soarin.timesheet.student.PersonKind.MENTOR));
            putInGroups(sam, group);

            String[] pages = {
                    "/admin",
                    "/admin/students",
                    "/admin/students?q=ada&show=ALL",
                    "/admin/students/new",
                    "/admin/students/" + ada.getId() + "/edit",
                    "/admin/students/import",
                    "/admin/accounts",
                    "/admin/accounts/new",
                    "/admin/accounts/" + pat.getId() + "/password",
                    "/admin/accounts/" + gone.getId() + "/delete",
                    "/admin/mentors/" + sam.getId() + "/edit",
                    "/admin/account/password",
                    "/admin/timesheets",
                    "/admin/students/" + ada.getId() + "/timesheet",
                    "/admin/students/" + ada.getId() + "/timesheet?from=2026-01-01&to=2026-01-15",
                    "/admin/students/" + ada.getId() + "/timesheet/new",
                    "/admin/timesheets/entries/" + entry.getId(),
                    "/admin/reports",
                    "/admin/reports/team",
                    "/admin/reports/team?preset=LAST_30_DAYS",
                    "/admin/reports/daily",
                    "/admin/reports/roster",
                    "/admin/reports/requirements",
                    "/admin/groups",
                    "/admin/groups/new",
                    "/admin/groups/" + group.getId() + "/edit",
                    "/admin/groups/" + group.getId() + "/members",
                    "/admin/settings",
                    "/admin/forms",
                    "/admin/forms?group=" + group.getId() + "&missing=true",
                    "/admin/forms/types",
                    "/admin/forms/types/new",
                    "/admin/mentors",
                    "/admin/mentors/new",
                    "/admin/reports/mentors",
                    "/admin/kiosk",
            };
            for (String page : pages) {
                mvc.perform(get(page).with(admin("chris"))).andExpect(status().isOk());
            }
        }

        @Test
        void missingStudentIs404() throws Exception {
            createAdmin("chris");
            mvc.perform(get("/admin/students/999999/edit").with(admin("chris"))).andExpect(status().isNotFound());
        }
    }
}
