package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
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
import org.soarin.timesheet.kiosk.KioskService;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.soarin.timesheet.timelog.AutoCloseService;
import org.soarin.timesheet.timelog.CloseReason;
import org.soarin.timesheet.timelog.TimeEntry;
import org.soarin.timesheet.timelog.TimeEntryAuditRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Tests the timesheet admin pages ({@link TimesheetAdminController}) through HTTP. */
class TimesheetAdminTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private KioskService kiosk;

    @Autowired
    private AutoCloseService autoClose;

    @Autowired
    private TimeEntryAuditRepository audits;

    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");

    private Student ada;

    @BeforeEach
    void setUp() {
        createAdmin("chris");
        ada = createStudent("1001", "Ada", "Lovelace");
    }

    /** Ada forgot to scan out on Nov 14; it's now the morning of Nov 15. */
    private TimeEntry autoClosedEntry() {
        setNow("2026-11-14T16:00");
        kiosk.scan("1001");
        setNow("2026-11-15T00:00:05");
        autoClose.closeEntriesFromPreviousDays();
        setNow("2026-11-15T09:00");
        return allEntries().get(0);
    }

    @Test
    void overviewListsEntriesNeedingReviewAndWhoIsSignedIn() throws Exception {
        autoClosedEntry();
        createStudent("1002", "Grace", "Hopper");
        kiosk.scan("1002");

        mvc.perform(get("/admin/timesheets").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Ada Lovelace")))
                .andExpect(content().string(containsString("Grace Hopper")));
    }

    @Test
    void confirmFromTheReviewList() throws Exception {
        TimeEntry entry = autoClosedEntry();

        mvc.perform(post("/admin/timesheets/entries/" + entry.getId() + "/confirm").with(CHRIS).with(csrf())
                        .param("note", "Coach confirmed"))
                .andExpect(redirectedUrl("/admin/timesheets"));

        assertThat(entries.findById(entry.getId()).orElseThrow().isNeedsReview()).isFalse();
    }

    @Test
    void confirmFromTheStudentPageReturnsThere() throws Exception {
        TimeEntry entry = autoClosedEntry();

        mvc.perform(post("/admin/timesheets/entries/" + entry.getId() + "/confirm").with(CHRIS).with(csrf())
                        .param("returnTo", "student"))
                .andExpect(redirectedUrl("/admin/students/" + ada.getId() + "/timesheet"));
    }

    @Test
    void confirmNeedsACsrfToken() throws Exception {
        TimeEntry entry = autoClosedEntry();
        mvc.perform(post("/admin/timesheets/entries/" + entry.getId() + "/confirm").with(CHRIS))
                .andExpect(status().isForbidden());
    }

    @Test
    void fixTheSignOutTimeWithTheForm() throws Exception {
        TimeEntry entry = autoClosedEntry();

        // datetime-local inputs send values like 2026-11-14T20:30
        mvc.perform(post("/admin/timesheets/entries/" + entry.getId()).with(CHRIS).with(csrf())
                        .param("version", String.valueOf(entry.getVersion()))
                        .param("signedIn", "2026-11-14T16:00")
                        .param("signedOut", "2026-11-14T20:30")
                        .param("reason", "Left at 8:30"))
                .andExpect(redirectedUrl("/admin/students/" + ada.getId() + "/timesheet"));

        TimeEntry fixed = entries.findById(entry.getId()).orElseThrow();
        assertThat(fixed.getSignedOutAt()).isEqualTo(newYork("2026-11-14T20:30"));
        assertThat(fixed.getCloseReason()).isEqualTo(CloseReason.MANUAL);
    }

    @Test
    void invalidTimesShowTheProblemAndSaveNothing() throws Exception {
        TimeEntry entry = autoClosedEntry();

        mvc.perform(post("/admin/timesheets/entries/" + entry.getId()).with(CHRIS).with(csrf())
                        .param("version", String.valueOf(entry.getVersion()))
                        .param("signedIn", "2026-11-14T16:00")
                        .param("signedOut", "2026-11-14T15:00")
                        .param("reason", "typo"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("must be after")));
        assertThat(entries.findById(entry.getId()).orElseThrow().isNeedsReview()).isTrue();
        assertThat(audits.count()).isZero();
    }

    @Test
    void addAMissedEntry() throws Exception {
        setNow("2026-11-15T18:00");

        mvc.perform(post("/admin/students/" + ada.getId() + "/timesheet").with(CHRIS).with(csrf())
                        .param("signedIn", "2026-11-15T15:00")
                        .param("signedOut", "2026-11-15T17:00")
                        .param("reason", "Badge at home"))
                .andExpect(redirectedUrl("/admin/students/" + ada.getId() + "/timesheet"));

        assertThat(allEntries()).hasSize(1);
        mvc.perform(get("/admin/students/" + ada.getId() + "/timesheet").with(CHRIS))
                .andExpect(content().string(containsString("2h 00m")))
                .andExpect(content().string(containsString("Badge at home")));
    }

    @Test
    void addingAnOldEntryRedirectsToARangeThatShowsIt() throws Exception {
        setNow("2026-11-15T18:00");

        mvc.perform(post("/admin/students/" + ada.getId() + "/timesheet").with(CHRIS).with(csrf())
                        .param("signedIn", "2026-09-10T15:00")
                        .param("signedOut", "2026-09-10T17:00")
                        .param("reason", "Paper sign-in sheet"))
                .andExpect(redirectedUrl("/admin/students/" + ada.getId() + "/timesheet?from=2026-09-04&to=2026-09-17"));
    }

    @Test
    void deleteNeedsAReason() throws Exception {
        TimeEntry entry = autoClosedEntry();

        mvc.perform(post("/admin/timesheets/entries/" + entry.getId() + "/delete").with(CHRIS).with(csrf())
                        .param("version", String.valueOf(entry.getVersion())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("reason")));
        assertThat(entries.findById(entry.getId())).isPresent();

        mvc.perform(post("/admin/timesheets/entries/" + entry.getId() + "/delete").with(CHRIS).with(csrf())
                        .param("version", String.valueOf(entry.getVersion()))
                        .param("deleteReason", "Scanned the wrong badge"))
                .andExpect(redirectedUrl("/admin/students/" + ada.getId() + "/timesheet"));
        assertThat(entries.findById(entry.getId())).isEmpty();
    }

    /** Two admins open the same entry; the second save comes from an out-of-date page and is refused. */
    @Test
    void aSecondAdminSavingFromAnOutOfDatePageIsSentBackToTheCurrentTimes() throws Exception {
        TimeEntry entry = autoClosedEntry();
        createAdmin("pat");
        String versionOnBothPages = String.valueOf(entry.getVersion());

        mvc.perform(post("/admin/timesheets/entries/" + entry.getId()).with(CHRIS).with(csrf())
                        .param("version", versionOnBothPages)
                        .param("signedIn", "2026-11-14T16:00").param("signedOut", "2026-11-14T20:30")
                        .param("reason", "Chris: left at 8:30"))
                .andExpect(redirectedUrl("/admin/students/" + ada.getId() + "/timesheet"));

        mvc.perform(post("/admin/timesheets/entries/" + entry.getId()).with(user("pat").roles("ADMIN")).with(csrf())
                        .param("version", versionOnBothPages)
                        .param("signedIn", "2026-11-14T16:00").param("signedOut", "2026-11-14T18:00")
                        .param("reason", "Pat: left at 6"))
                .andExpect(redirectedUrl("/admin/timesheets/entries/" + entry.getId()))
                .andExpect(flash().attribute("error", containsString("Someone else changed this entry")));

        assertThat(entries.findById(entry.getId()).orElseThrow().getSignedOutAt())
                .isEqualTo(newYork("2026-11-14T20:30"));
    }

    /**
     * A garbled sign-out time on today's open entry must not be saved as "still signed in"
     * (same class of problem as the Codex review on PR #9 about unreadable group hours).
     */
    @Test
    void anUnreadableTimeIsRejectedInsteadOfBeingTreatedAsEmpty() throws Exception {
        setNow("2026-11-15T15:00");
        kiosk.scan("1001");
        TimeEntry open = allEntries().get(0);
        setNow("2026-11-15T18:00");

        mvc.perform(post("/admin/timesheets/entries/" + open.getId()).with(CHRIS).with(csrf())
                        .param("version", String.valueOf(open.getVersion()))
                        .param("signedIn", "2026-11-15T14:00")
                        .param("signedOut", "not a time")
                        .param("reason", "fix arrival"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("couldn&#39;t be read")));

        TimeEntry unchanged = entries.findById(open.getId()).orElseThrow();
        assertThat(unchanged.getSignedInAt()).isEqualTo(newYork("2026-11-15T15:00"));
        assertThat(audits.count()).isZero();

        mvc.perform(post("/admin/students/" + ada.getId() + "/timesheet").with(CHRIS).with(csrf())
                        .param("signedIn", "yesterday-ish").param("signedOut", "2026-11-15T17:00")
                        .param("reason", "Badge at home"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("couldn&#39;t be read")));
        assertThat(allEntries()).hasSize(1);
    }

    @Test
    void aFormWithoutAVersionIsTreatedAsOutOfDate() throws Exception {
        TimeEntry entry = autoClosedEntry();

        mvc.perform(post("/admin/timesheets/entries/" + entry.getId()).with(CHRIS).with(csrf())
                        .param("signedIn", "2026-11-14T16:00").param("signedOut", "2026-11-14T20:30")
                        .param("reason", "no version"))
                .andExpect(redirectedUrl("/admin/timesheets/entries/" + entry.getId()));
        assertThat(entries.findById(entry.getId()).orElseThrow().isNeedsReview()).isTrue();
    }

    @Test
    void badDateRangeShowsAMessageAndTheDefaultRange() throws Exception {
        mvc.perform(get("/admin/students/" + ada.getId() + "/timesheet")
                        .param("from", "2026-11-10").param("to", "2026-11-01").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("start date must be on or before")));
    }

    @Test
    void missingEntryOrStudentIs404() throws Exception {
        mvc.perform(get("/admin/timesheets/entries/999999").with(CHRIS)).andExpect(status().isNotFound());
        mvc.perform(get("/admin/students/999999/timesheet").with(CHRIS)).andExpect(status().isNotFound());
        mvc.perform(get("/admin/students/999999/timesheet/new").with(CHRIS)).andExpect(status().isNotFound());
    }
}
