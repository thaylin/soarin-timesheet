package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.account.AccountRole;
import org.soarin.timesheet.account.AdminAccount;
import org.soarin.timesheet.account.AdminAccountRepository;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.soarin.timesheet.timelog.AutoCloseService;
import org.soarin.timesheet.timelog.TimeEntry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * What a read-only MENTOR can and can't do (see {@code SecurityConfig.MENTOR_READABLE_PAGES}).
 * Checks the server refuses (403) - hiding buttons alone wouldn't be enough.
 */
class MentorAccessTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AdminAccountRepository accounts;

    @Autowired
    private AutoCloseService autoClose;

    private static final RequestPostProcessor MONA = user("mona").roles("MENTOR");

    private AdminAccount chris;
    private Student ada;
    private TimeEntry flagged;

    @BeforeEach
    void setUp() {
        chris = createAdmin("chris");
        createMentor("mona");
        ada = createStudent("1001", "Ada", "Lovelace");
        // A midnight auto sign-out waiting for review.
        setNow("2026-11-14T16:00");
        entries.save(new TimeEntry(ada, clock.instant()));
        setNow("2026-11-15T00:00:05");
        autoClose.closeEntriesFromPreviousDays();
        setNow("2026-11-15T09:00");
        flagged = allEntries().get(0);
    }

    @Test
    void mentorCanViewTheReadOnlyPages() throws Exception {
        String[] pages = {
                "/admin",
                "/admin/students",
                "/admin/students?q=ada&show=ALL",
                "/admin/students/" + ada.getId() + "/timesheet",
                "/admin/timesheets",
                "/admin/reports",
                "/admin/reports/team",
                "/admin/reports/daily?preset=LAST_MONTH",
                "/admin/reports/roster",
                "/admin/account/password",
        };
        for (String page : pages) {
            mvc.perform(get(page).with(MONA)).andExpect(status().isOk());
        }
    }

    @Test
    void mentorCannotOpenEditPagesAccountsOrDownloads() throws Exception {
        String[] pages = {
                "/admin/students/new",
                "/admin/students/" + ada.getId() + "/edit",
                "/admin/students/import",
                "/admin/students/import/template.csv",
                "/admin/students/" + ada.getId() + "/timesheet/new",
                "/admin/students/" + ada.getId() + "/timesheet.csv",
                "/admin/timesheets/entries/" + flagged.getId(),
                "/admin/reports/team.csv",
                "/admin/reports/daily.csv",
                "/admin/reports/roster.csv",
                "/admin/accounts",
                "/admin/accounts/new",
                "/admin/accounts/" + chris.getId() + "/password",
        };
        for (String page : pages) {
            mvc.perform(get(page).with(MONA)).andExpect(status().isForbidden());
        }
    }

    @Test
    void mentorCannotChangeAnything() throws Exception {
        MockMultipartFile csv = new MockMultipartFile("file", "r.csv", "text/csv",
                "student_number,first_name,last_name\n2002,Grace,Hopper\n".getBytes(StandardCharsets.UTF_8));
        MockHttpServletRequestBuilder[] changes = {
                post("/admin/students").param("studentNumber", "2001").param("firstName", "X").param("lastName", "Y"),
                post("/admin/students/" + ada.getId()).param("studentNumber", "1001").param("firstName", "Ada").param("lastName", "King"),
                post("/admin/students/" + ada.getId() + "/deactivate"),
                multipart("/admin/students/import").file(csv),
                post("/admin/students/" + ada.getId() + "/timesheet")
                        .param("signedIn", "2026-11-13T15:00").param("signedOut", "2026-11-13T16:00").param("reason", "mentor add"),
                post("/admin/timesheets/entries/" + flagged.getId()).param("version", String.valueOf(flagged.getVersion()))
                        .param("signedIn", "2026-11-14T16:00").param("signedOut", "2026-11-14T18:00").param("reason", "mentor edit"),
                post("/admin/timesheets/entries/" + flagged.getId() + "/confirm"),
                post("/admin/timesheets/entries/" + flagged.getId() + "/delete").param("version", String.valueOf(flagged.getVersion()))
                        .param("deleteReason", "mentor delete"),
                post("/admin/accounts").param("username", "eve").param("displayName", "Eve").param("role", "ADMIN")
                        .param("password", TEST_PASSWORD).param("confirmPassword", TEST_PASSWORD),
                post("/admin/accounts/" + chris.getId() + "/role").param("role", "MENTOR"),
                post("/admin/accounts/" + chris.getId() + "/deactivate"),
        };
        for (MockHttpServletRequestBuilder change : changes) {
            mvc.perform(change.with(MONA).with(csrf())).andExpect(status().isForbidden());
        }

        // Nothing changed.
        assertThat(students.count()).isEqualTo(1);
        Student stillAda = students.findById(ada.getId()).orElseThrow();
        assertThat(stillAda.getLastName()).isEqualTo("Lovelace");
        assertThat(stillAda.isActive()).isTrue();
        assertThat(allEntries()).hasSize(1);
        assertThat(allEntries().get(0).isNeedsReview()).isTrue();
        assertThat(accounts.findByUsername("eve")).isEmpty();
        assertThat(accounts.findById(chris.getId()).orElseThrow().getRole()).isEqualTo(AccountRole.ADMIN);
    }

    @Test
    void mentorCanChangeTheirOwnPassword() throws Exception {
        mvc.perform(post("/admin/account/password").with(MONA).with(csrf())
                        .param("currentPassword", TEST_PASSWORD)
                        .param("password", "a new mentor passphrase")
                        .param("confirmPassword", "a new mentor passphrase"))
                .andExpect(redirectedUrl("/admin"));
        mvc.perform(formLogin("/admin/login").user("mona").password("a new mentor passphrase"))
                .andExpect(authenticated().withRoles("MENTOR"));
    }

    @Test
    void adminOnlyButtonsAreHiddenFromMentors() throws Exception {
        mvc.perform(get("/admin/students").with(MONA))
                .andExpect(content().string(not(containsString("Add student"))))
                .andExpect(content().string(not(containsString("/edit"))))
                .andExpect(content().string(containsString("Timesheet")))
                .andExpect(content().string(containsString("mentor · read-only")))
                .andExpect(content().string(not(containsString(">Accounts<"))));
        mvc.perform(get("/admin/students/" + ada.getId() + "/timesheet").with(MONA))
                .andExpect(content().string(not(containsString("Add missed entry"))))
                .andExpect(content().string(not(containsString("Download CSV"))))
                .andExpect(content().string(not(containsString("/admin/timesheets/entries/"))));
        mvc.perform(get("/admin/timesheets").with(MONA))
                .andExpect(content().string(containsString("Ada Lovelace")))
                .andExpect(content().string(not(containsString("/admin/timesheets/entries/"))))
                .andExpect(content().string(containsString("tell an admin")));
        mvc.perform(get("/admin/reports/team").with(MONA))
                .andExpect(content().string(not(containsString("Download CSV"))));
    }

    @Test
    void adminsStillSeeTheirButtons() throws Exception {
        mvc.perform(get("/admin/students").with(user("chris").roles("ADMIN")))
                .andExpect(content().string(containsString("Add student")))
                .andExpect(content().string(containsString(">Accounts<")));
    }
}
