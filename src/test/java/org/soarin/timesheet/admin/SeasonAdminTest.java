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

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.season.Season;
import org.soarin.timesheet.season.SeasonRepository;
import org.soarin.timesheet.season.SeasonType;
import org.soarin.timesheet.season.SeasonYearsService;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Settings -> Seasons pages ({@link SeasonAdminController}, issue #48) and the report's season picker. */
class SeasonAdminTest extends IntegrationTest {

    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");
    private static final RequestPostProcessor MONA = user("mona").roles("MENTOR");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private SeasonRepository seasons;

    @Autowired
    private SeasonYearsService years;

    @BeforeEach
    void accounts() {
        createAdmin("chris");
        createMentor("mona");
        setNow("2026-06-01T12:00");
    }

    private String html(org.springframework.test.web.servlet.RequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void addASeasonThenItsHours() throws Exception {
        mvc.perform(post("/admin/seasons").with(CHRIS).with(csrf())
                        .param("name", "2026 Off-season").param("type", "OFF_SEASON")
                        .param("start", "2026-05-01").param("end", "2026-12-31"))
                .andExpect(status().is3xxRedirection());
        Season s = seasons.findAll().get(0);
        assertThat(s.getType()).isEqualTo(SeasonType.OFF_SEASON);

        mvc.perform(post("/admin/seasons/" + s.getId() + "/hours").with(CHRIS).with(csrf())
                        .param("fromYear", "1", "2", "").param("hours", "20", "40", ""))
                .andExpect(redirectedUrl("/admin/seasons/" + s.getId() + "/edit"))
                .andExpect(flash().attribute("message", "Hours saved."));
        assertThat(seasons.findById(s.getId()).orElseThrow().rulesSummary()).isEqualTo("Year 1: 20 h; year 2 and up: 40 h");

        assertThat(html(get("/admin/seasons").with(CHRIS)))
                .contains("2026 Off-season", "Off-season", "active", "Year 1: 20 h; year 2 and up: 40 h");
        assertThat(html(get("/admin/seasons/" + s.getId() + "/edit").with(CHRIS)))
                .contains("Copy hours from the last season of the same type", "value=\"40\"");
    }

    @Test
    void badHoursAreShownWithWhatWasTyped() throws Exception {
        Season s = createSeason("2026 Off", SeasonType.OFF_SEASON, "2026-05-01", "2026-12-31");
        String page = html(post("/admin/seasons/" + s.getId() + "/hours").with(CHRIS).with(csrf())
                .param("fromYear", "1", "1").param("hours", "20", "33"));
        assertThat(page).contains("appears twice").contains("value=\"33\"");
        assertThat(seasons.findById(s.getId()).orElseThrow().hasRules()).isFalse();
    }

    @Test
    void overlappingDatesAreRefusedWithAMessage() throws Exception {
        createSeason("2026 Off", SeasonType.OFF_SEASON, "2026-05-01", "2026-12-31");
        assertThat(html(post("/admin/seasons").with(CHRIS).with(csrf())
                .param("name", "Clash").param("type", "COMPETITION").param("start", "2026-12-15").param("end", "2027-04-30")))
                .contains("overlap");
        assertThat(seasons.count()).isEqualTo(1);
    }

    @Test
    void theCarriedOverSeasonMustBeGivenATypeWhenSaved() throws Exception {
        // Like the season V15 carries over from before the update.
        Season s = createSeason("Season", SeasonType.NOT_SET, "2026-05-01", "2026-12-31");
        assertThat(html(get("/admin/seasons").with(CHRIS))).contains("Not set");
        assertThat(html(post("/admin/seasons/" + s.getId()).with(CHRIS).with(csrf())
                .param("name", "Season").param("type", "").param("start", "2026-05-01").param("end", "2026-12-31")))
                .contains("Please choose the season type");
    }

    @Test
    void correctYearsOfServiceForASeason() throws Exception {
        Student ada = createStudent("1001", "Ada", "Lovelace", 2);
        Season past = createSeason("2025 Off", SeasonType.OFF_SEASON, "2025-05-01", "2025-12-31", 1, 20);

        assertThat(html(get("/admin/seasons/" + past.getId() + "/years").with(CHRIS)))
                .contains("Lovelace, Ada").contains("not yet");

        mvc.perform(post("/admin/seasons/" + past.getId() + "/years").with(CHRIS).with(csrf())
                        .param("was_" + ada.getId(), "2").param("y_" + ada.getId(), "1"))
                .andExpect(flash().attribute("message", "Years of service corrected for 1 student."));
        assertThat(years.yearsFor(past, students.findById(ada.getId()).orElseThrow())).isEqualTo(1);
        assertThat(html(get("/admin/seasons/" + past.getId() + "/years").with(CHRIS)))
                .contains("corrected by chris")
                .contains("name=\"was_" + ada.getId() + "\" value=\"1\"");
    }

    /**
     * The stale-tab case from review: the page was opened while everyone was "Not set", years were
     * then filled in elsewhere, and the admin fixes one student in the old tab. Untouched rows
     * (still showing "Not set") must not become "Not set" corrections.
     */
    @Test
    void anOldYearsPageOnlySavesTheRowsTheAdminChanged() throws Exception {
        setNow("2026-06-01T12:00");
        Student ada = createStudent("1001", "Ada", "Lovelace", null);
        Student grace = createStudent("1002", "Grace", "Hopper", null);
        Season off = createSeason("2026 Off", SeasonType.OFF_SEASON, "2026-05-01", "2026-12-31", 1, 20);
        // The page shows both as Not set. Meanwhile years of service are filled in elsewhere:
        for (Student s : List.of(ada, grace)) {
            Student loaded = students.findById(s.getId()).orElseThrow();
            loaded.setYearsOfService(2);
            students.save(loaded);
        }
        // The admin changes only Grace (to 3) in the old tab: Ada's untouched "Not set" must be ignored.
        // Grace was shown as "Not set" but is 2 now, so that change is refused as out of date.
        mvc.perform(post("/admin/seasons/" + off.getId() + "/years").with(CHRIS).with(csrf())
                        .param("was_" + ada.getId(), "").param("y_" + ada.getId(), "")
                        .param("was_" + grace.getId(), "").param("y_" + grace.getId(), "3"))
                .andExpect(flash().attribute("error", org.hamcrest.Matchers.containsString("changed since you opened this page")));
        assertThat(years.yearsFor(off, students.findById(ada.getId()).orElseThrow())).isEqualTo(2);
        assertThat(years.yearsFor(off, students.findById(grace.getId()).orElseThrow())).isEqualTo(2);

        // Untouched rows alone: nothing is saved, nothing becomes "Not set".
        mvc.perform(post("/admin/seasons/" + off.getId() + "/years").with(CHRIS).with(csrf())
                        .param("was_" + ada.getId(), "").param("y_" + ada.getId(), "")
                        .param("was_" + grace.getId(), "2").param("y_" + grace.getId(), "3"))
                .andExpect(flash().attribute("message", "Years of service corrected for 1 student."));
        assertThat(years.yearsFor(off, students.findById(ada.getId()).orElseThrow())).isEqualTo(2);
        assertThat(years.frozenRows(off).get(ada.getId()).getCorrectedBy()).isNull();
        assertThat(years.yearsFor(off, students.findById(grace.getId()).orElseThrow())).isEqualTo(3);
    }

    @Test
    void deleteNeedsTheTickBox() throws Exception {
        Season s = createSeason("2026 Off", SeasonType.OFF_SEASON, "2026-05-01", "2026-12-31");
        mvc.perform(post("/admin/seasons/" + s.getId() + "/delete").with(CHRIS).with(csrf()))
                .andExpect(redirectedUrl("/admin/seasons/" + s.getId() + "/edit"));
        assertThat(seasons.count()).isEqualTo(1);
        mvc.perform(post("/admin/seasons/" + s.getId() + "/delete").with(CHRIS).with(csrf()).param("confirm", "true"))
                .andExpect(redirectedUrl("/admin/seasons"));
        assertThat(seasons.count()).isZero();
    }

    @Test
    void theReportUsesTheActiveSeasonOrThePickedOne() throws Exception {
        createStudent("1001", "Ada", "Lovelace", 1);
        createStudent("1002", "Nell", "Example", null);
        Season past = createSeason("2025 Off", SeasonType.OFF_SEASON, "2025-05-01", "2025-12-31", 1, 20);
        createSeason("2026 Off", SeasonType.OFF_SEASON, "2026-05-01", "2026-12-31", 1, 30);

        assertThat(html(get("/admin/reports/requirements").with(CHRIS)))
                .contains("Required shop time: <span>2026 Off</span>")
                .contains("30h 00m")
                .contains("Years of service not set");
        // Opened WITH a query parameter (the picker) - as an admin and as a read-only mentor.
        assertThat(html(get("/admin/reports/requirements").param("season", past.getId().toString()).with(CHRIS)))
                .contains("Required shop time: <span>2025 Off</span>").contains("20h 00m");
        assertThat(html(get("/admin/reports/requirements").param("season", past.getId().toString()).with(MONA)))
                .contains("2025 Off").doesNotContain("Download CSV");
        mvc.perform(get("/admin/reports/requirements.csv").param("season", past.getId().toString()).with(CHRIS))
                .andExpect(status().isOk());
    }

    @Test
    void inAGapTheReportSaysNoSeasonIsActive() throws Exception {
        createSeason("2025 Off", SeasonType.OFF_SEASON, "2025-05-01", "2025-12-31", 1, 20);
        mvc.perform(get("/admin/reports/requirements").with(CHRIS)).andExpect(status().isOk())
                .andExpect(content().string(containsString("No season is active right now")))
                .andExpect(content().string(containsString("2025 Off (Off-season)")));
    }

    @Test
    void mentorsCannotOpenOrChangeSeasons() throws Exception {
        Season s = createSeason("2026 Off", SeasonType.OFF_SEASON, "2026-05-01", "2026-12-31");
        mvc.perform(get("/admin/seasons").with(MONA)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/seasons/" + s.getId() + "/edit").with(MONA)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/seasons/" + s.getId() + "/years").with(MONA)).andExpect(status().isForbidden());
        mvc.perform(post("/admin/seasons/" + s.getId() + "/hours").with(MONA).with(csrf())
                .param("fromYear", "1").param("hours", "5")).andExpect(status().isForbidden());
        mvc.perform(post("/admin/seasons/" + s.getId() + "/delete").with(MONA).with(csrf())
                .param("confirm", "true")).andExpect(status().isForbidden());
        assertThat(seasons.count()).isEqualTo(1);
    }
}
