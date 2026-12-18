package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.account.AccountException;
import org.soarin.timesheet.account.AccountRole;
import org.soarin.timesheet.account.AdminAccount;
import org.soarin.timesheet.account.AdminAccountRepository;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Deleting admin-area accounts (issue #37): only deactivated accounts, never your own, history
 * keeps the username, and a deleted username can never be reused.
 *
 * <p>All usernames here are made up ("chris", "dana", "mona") - never use real people's names.
 */
class AccountDeleteTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AdminAccountRepository accounts;

    @Autowired
    private JdbcTemplate jdbc;

    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");

    private AdminAccount dana;

    @BeforeEach
    void setUp() {
        createAdmin("chris");
        dana = createAdmin("dana");
    }

    // ---- service rules -----------------------------------------------------------------------

    @Test
    void anActiveAccountMustBeDeactivatedFirst() {
        assertThatThrownBy(() -> accountService.deleteAccount(dana.getId(), "chris"))
                .isInstanceOf(AccountException.class)
                .hasMessageContaining("Deactivate this account first");
        assertThat(accounts.existsById(dana.getId())).isTrue();
    }

    @Test
    void youCannotDeleteYourself() {
        AdminAccount chris = accounts.findByUsername("chris").orElseThrow();
        assertThatThrownBy(() -> accountService.deleteAccount(chris.getId(), "chris"))
                .isInstanceOf(AccountException.class)
                .hasMessageContaining("your own account");
    }

    /**
     * The last active admin can never be deleted: it can't be deactivated (existing lock), and only
     * deactivated accounts can be deleted. Here "dana" deactivates the other admin, leaving herself
     * as the last active admin - and she can't delete herself either.
     */
    @Test
    void theLastActiveAdminCanNeverBeDeleted() {
        AdminAccount chris = accounts.findByUsername("chris").orElseThrow();
        accountService.setActive(chris.getId(), false, "dana");

        assertThatThrownBy(() -> accountService.setActive(dana.getId(), false, "dana"))
                .isInstanceOf(AccountException.class);
        assertThatThrownBy(() -> accountService.deleteAccount(dana.getId(), "dana"))
                .isInstanceOf(AccountException.class);
        assertThat(accounts.countByRoleAndActiveTrue(AccountRole.ADMIN)).isEqualTo(1);
    }

    @Test
    void deletingKeepsHistoryAndRetiresTheUsername() {
        // Dana corrected a student's time and recorded a form while her account existed.
        Student ada = createStudent("1001", "Ada", "Lovelace");
        jdbc.update("INSERT INTO time_entry_audit (time_entry_id, student_id, action, reason, admin_username) "
                + "VALUES (1, ?, 'ADDED', 'Forgot to scan', 'dana')", ada.getId());
        jdbc.update("INSERT INTO form_type (name) VALUES ('Safety Quiz')");
        jdbc.update("INSERT INTO student_form (student_id, form_type_id, recorded_by) "
                + "SELECT ?, id, 'dana' FROM form_type", ada.getId());

        accountService.setActive(dana.getId(), false, "chris");
        accountService.deleteAccount(dana.getId(), "chris");

        assertThat(accounts.findByUsername("dana")).isEmpty();
        // History still says who did it.
        assertThat(jdbc.queryForObject("SELECT admin_username FROM time_entry_audit", String.class)).isEqualTo("dana");
        assertThat(jdbc.queryForObject("SELECT recorded_by FROM student_form", String.class)).isEqualTo("dana");
        // The username is retired, with who/when, and can't be reused (even with different capitals).
        assertThat(accountService.listRetired()).singleElement().satisfies(r -> {
            assertThat(r.username()).isEqualTo("dana");
            assertThat(r.displayName()).isEqualTo("Test dana");
            assertThat(r.role()).isEqualTo(AccountRole.ADMIN);
            assertThat(r.deletedBy()).isEqualTo("chris");
        });
        assertThatThrownBy(() -> createAdmin("DANA"))
                .isInstanceOf(AccountException.class)
                .hasMessageContaining("deleted account");
    }

    // ---- pages -------------------------------------------------------------------------------

    @Test
    void deleteLinkOnlyAppearsForDeactivatedAccounts() throws Exception {
        mvc.perform(get("/admin/accounts").with(CHRIS))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("/delete"))));

        accountService.setActive(dana.getId(), false, "chris");
        mvc.perform(get("/admin/accounts").with(CHRIS))
                .andExpect(content().string(containsString("/admin/accounts/" + dana.getId() + "/delete")));
    }

    @Test
    void confirmPageRefusesAnActiveAccount() throws Exception {
        mvc.perform(get("/admin/accounts/" + dana.getId() + "/delete").with(CHRIS))
                .andExpect(redirectedUrl("/admin/accounts"))
                .andExpect(flash().attribute("error", containsString("Deactivate this account first")));
    }

    @Test
    void deleteNeedsTheConfirmationTickThenDeletes() throws Exception {
        accountService.setActive(dana.getId(), false, "chris");

        mvc.perform(get("/admin/accounts/" + dana.getId() + "/delete").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("permanently delete")));

        // No tick: nothing is deleted.
        mvc.perform(post("/admin/accounts/" + dana.getId() + "/delete").with(CHRIS).with(csrf()))
                .andExpect(redirectedUrl("/admin/accounts/" + dana.getId() + "/delete"));
        assertThat(accounts.existsById(dana.getId())).isTrue();

        mvc.perform(post("/admin/accounts/" + dana.getId() + "/delete").with(CHRIS).with(csrf()).param("confirm", "yes"))
                .andExpect(redirectedUrl("/admin/accounts"))
                .andExpect(flash().attribute("message", containsString("was deleted")));
        assertThat(accounts.existsById(dana.getId())).isFalse();

        // The list now shows the deleted account in its own section.
        mvc.perform(get("/admin/accounts").with(CHRIS))
                .andExpect(content().string(containsString("Deleted accounts")));
    }

    @Test
    void mentorLoginsCannotDeleteAccounts() throws Exception {
        createMentor("mona");
        accountService.setActive(dana.getId(), false, "chris");

        mvc.perform(post("/admin/accounts/" + dana.getId() + "/delete").with(user("mona").roles("MENTOR"))
                        .with(csrf()).param("confirm", "yes"))
                .andExpect(status().isForbidden());
        assertThat(accounts.existsById(dana.getId())).isTrue();
    }

    @Test
    void someoneStillSignedInWithADeletedAccountIsSignedOut() throws Exception {
        accountService.setActive(dana.getId(), false, "chris");
        accountService.deleteAccount(dana.getId(), "chris");

        mvc.perform(get("/admin").with(user("dana").roles("ADMIN")))
                .andExpect(redirectedUrl("/admin/login?deactivated"));
    }
}
