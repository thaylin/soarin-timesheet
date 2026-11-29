package org.soarin.timesheet.kiosk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.notices.NoticeService;
import org.soarin.timesheet.season.SeasonService;
import org.soarin.timesheet.student.PersonKind;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentDetails;
import org.soarin.timesheet.student.StudentService;
import org.soarin.timesheet.support.IntegrationTest;
import org.soarin.timesheet.timelog.TimeEntry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Kiosk name entry: typing "first last" instead of scanning (see {@code KioskService.scanByName}).
 * Most tests here are about privacy - what the kiosk does NOT reveal.
 */
class KioskNameEntryTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private SeasonService season;

    @Autowired
    private NoticeService notices;

    @Autowired
    private StudentService people;

    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");

    private Student ada;

    @BeforeEach
    void setUp() {
        createAdmin("chris");
        setNow("2026-03-10T15:00");
        ada = createStudent("1001", "Ada", "Lovelace");
        entries.save(TimeEntry.manual(ada, newYork("2026-03-10T09:00"), newYork("2026-03-10T11:00"))); // 2h today
    }

    private ResultActions type(String text) throws Exception {
        return mvc.perform(post("/api/kiosk/scan").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("studentId", text))));
    }

    private TimeEntry latestEntry(Student s) {
        return entries.findFirstByStudentIdOrderBySignedInAtDesc(s.getId()).orElseThrow();
    }

    // ---- signing in and out by name ----------------------------------------------------------

    @Test
    void signInByNameShowsOnlyTheOutcomeAndFirstNamePlusInitial() throws Exception {
        type("Ada Lovelace")
                .andExpect(jsonPath("$.status").value("SIGNED_IN"))
                .andExpect(jsonPath("$.displayName").value("Ada L."))
                // The person typing might not be Ada: no hours, season progress or notice.
                .andExpect(jsonPath("$.todayHours").value(nullValue()))
                .andExpect(jsonPath("$.todayMinutes").value(nullValue()))
                .andExpect(jsonPath("$.season").value(nullValue()))
                .andExpect(jsonPath("$.notice").value(nullValue()));

        TimeEntry entry = latestEntry(ada);
        assertThat(entry.isOpen()).isTrue();
        assertThat(entry.isSignedInByName()).isTrue();
        assertThat(entry.isSignedOutByName()).isFalse();
    }

    @Test
    void capitalsAndExtraSpacesDoNotMatter() throws Exception {
        type("   aDA    lovelace  ").andExpect(jsonPath("$.status").value("SIGNED_IN"));
    }

    @Test
    void signOutByNameIsMarkedToo() throws Exception {
        type("Ada Lovelace").andExpect(jsonPath("$.status").value("SIGNED_IN"));
        clock.advance(Duration.ofSeconds(20));
        type("Ada Lovelace").andExpect(jsonPath("$.status").value("ALREADY_SIGNED_IN")); // 60 s rule applies
        clock.advance(Duration.ofHours(2));
        type("Ada Lovelace").andExpect(jsonPath("$.status").value("SIGNED_OUT"))
                .andExpect(jsonPath("$.todayHours").value(nullValue()));

        TimeEntry entry = latestEntry(ada);
        assertThat(entry.isSignedInByName()).isTrue();
        assertThat(entry.isSignedOutByName()).isTrue();
    }

    @Test
    void badgeScansStillShowHoursAndAreNotMarked() throws Exception {
        type("1001").andExpect(jsonPath("$.status").value("SIGNED_IN"))
                .andExpect(jsonPath("$.todayHours").value("2h 00m"));
        assertThat(latestEntry(ada).isSignedInByName()).isFalse();
    }

    @Test
    void aShowOnceNoticeIsNotUsedUpByANameSignIn() throws Exception {
        notices.set(ada.getId(), "Welcome back!", true, null, "chris");

        type("Ada Lovelace").andExpect(jsonPath("$.notice").value(nullValue()));
        assertThat(notices.info(ada.getId())).isPresent(); // still waiting for Ada's own badge scan

        clock.advance(Duration.ofHours(1));
        type("1001").andExpect(jsonPath("$.status").value("SIGNED_OUT"));
        clock.advance(Duration.ofHours(1));
        type("1001").andExpect(jsonPath("$.notice").value("Welcome back!"));
    }

    @Test
    void mentorsCanSignInByNameToo() throws Exception {
        people.create(new StudentDetails("M-100", "Sam", "Smith", null), PersonKind.MENTOR, "chris");
        type("Sam Smith").andExpect(jsonPath("$.status").value("SIGNED_IN"))
                .andExpect(jsonPath("$.displayName").value("Sam S."));
    }

    // ---- what the kiosk must NOT reveal --------------------------------------------------------

    @Test
    void noMatchAndSeveralMatchesGiveTheSameAnswerAndRecordNothing() throws Exception {
        createStudent("2001", "Sam", "Lee");
        createStudent("2002", "Sam", "Lee");
        long before = entries.count();

        String nobody = type("Nobody Here").andExpect(jsonPath("$.status").value("UNKNOWN_NAME"))
                .andReturn().getResponse().getContentAsString();
        String twoSams = type("Sam Lee").andExpect(jsonPath("$.status").value("UNKNOWN_NAME"))
                .andReturn().getResponse().getContentAsString();

        assertThat(twoSams).isEqualTo(nobody); // identical responses: nothing to learn
        assertThat(nobody).doesNotContain("Lee").doesNotContain("Sam");
        assertThat(entries.count()).isEqualTo(before);
    }

    @Test
    void extraSpacesInTheStoredNameDoNotMatterEither() throws Exception {
        // Admin pages and CSV imports keep inner spaces as typed, e.g. a double space.
        Student mary = createStudent("3001", "Mary  Ann", "Smith");

        type("Mary Ann Smith").andExpect(jsonPath("$.status").value("SIGNED_IN"))
                // The kiosk shows the stored first name as it is, plus the last initial.
                .andExpect(jsonPath("$.displayName").value(mary.kioskDisplayName()));
        assertThat(latestEntry(mary).isSignedInByName()).isTrue();
    }

    @Test
    void storedNamesThatDifferOnlyInSpacingCountAsTheSameName() throws Exception {
        createStudent("3001", "Mary  Ann", "Smith");
        createStudent("3002", "Mary Ann", "Smith");
        long before = entries.count();

        // Two people match once spaces are tidied, so it's ambiguous: nobody is signed in.
        type("Mary Ann Smith").andExpect(jsonPath("$.status").value("UNKNOWN_NAME"));
        assertThat(entries.count()).isEqualTo(before);
    }

    @Test
    void partOfANameIsNotEnough() throws Exception {
        type("Ada Love").andExpect(jsonPath("$.status").value("UNKNOWN_NAME"));
        type("Lovelace Ada").andExpect(jsonPath("$.status").value("UNKNOWN_NAME"));
        // One word is treated as an ID attempt, so it can't match a name at all.
        type("Ada").andExpect(jsonPath("$.status").value("UNKNOWN_ID"));
    }

    @Test
    void deactivatedPeopleCanNotSignInByName() throws Exception {
        people.setActive(ada.getId(), false, "chris");
        type("Ada Lovelace").andExpect(jsonPath("$.status").value("UNKNOWN_NAME"));
    }

    @Test
    void theMessageNeverRepeatsWhatWasTyped() throws Exception {
        type("Nobody Here").andExpect(jsonPath("$.message").value(not(containsString("Nobody"))));
    }

    // ---- the admin switch ------------------------------------------------------------------------

    @Test
    void onByDefaultAndAdminsCanTurnItOff() throws Exception {
        assertThat(season.kioskNameEntryAllowed()).isTrue();

        mvc.perform(post("/admin/settings/kiosk-names").with(CHRIS).with(csrf()).param("allowed", "false"))
                .andExpect(status().is3xxRedirection());
        assertThat(season.kioskNameEntryAllowed()).isFalse();

        long before = entries.count();
        type("Ada Lovelace").andExpect(jsonPath("$.status").value("NAME_ENTRY_OFF"))
                .andExpect(jsonPath("$.displayName").value(nullValue()));
        assertThat(entries.count()).isEqualTo(before);
        type("1001").andExpect(jsonPath("$.status").value("SIGNED_IN")); // badges still work

        mvc.perform(get("/admin/settings").with(CHRIS))
                .andExpect(content().string(containsString("Sign in by typing a full name")));
    }

    @Test
    void mentorLoginsCanNotChangeTheSwitch() throws Exception {
        createMentor("mona");
        mvc.perform(post("/admin/settings/kiosk-names").with(user("mona").roles("MENTOR")).with(csrf())
                        .param("allowed", "false"))
                .andExpect(status().isForbidden());
        assertThat(season.kioskNameEntryAllowed()).isTrue();
    }

    // ---- admins can see which entries were typed --------------------------------------------------

    @Test
    void timesheetAndWhoIsInMarkNameEntries() throws Exception {
        type("Ada Lovelace").andExpect(jsonPath("$.status").value("SIGNED_IN"));

        mvc.perform(get("/admin/students/" + ada.getId() + "/timesheet").with(CHRIS))
                .andExpect(content().string(containsString(">by name<")));
        mvc.perform(get("/admin/timesheets").with(CHRIS))
                .andExpect(content().string(containsString(">by name<")));
    }

    // ---- small helpers -----------------------------------------------------------------------------

    @Test
    void whatCountsAsAName() {
        assertThat(KioskService.looksLikeName("Ada Lovelace")).isTrue();
        assertThat(KioskService.looksLikeName("  1001  ")).isFalse();
        assertThat(KioskService.looksLikeName("ADA")).isFalse();
        assertThat(KioskService.looksLikeName(null)).isFalse();
        assertThat(KioskService.normalizeFullName("  Mary  Ann\tSMITH ")).isEqualTo("mary ann smith");
    }
}
