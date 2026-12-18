package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.soarin.timesheet.qualification.CompeteDecisionRepository;
import org.soarin.timesheet.season.Season;
import org.soarin.timesheet.season.SeasonType;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * The competition qualification pages ({@link QualificationAdminController}, issue #49): admins only,
 * opened with and without {@code ?season=} (Thymeleaf restricted mode), the decision form and the
 * logged CSV. The rules themselves are tested in {@code QualificationServiceTest}.
 */
@ExtendWith(OutputCaptureExtension.class)
class QualificationAdminTest extends IntegrationTest {

    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");
    private static final RequestPostProcessor MONA = user("mona").roles("MENTOR");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CompeteDecisionRepository decisions;

    private Season comp;
    private Student newbie;

    @BeforeEach
    void setUp() {
        createAdmin("chris");
        createMentor("mona");
        setNow("2026-06-01T12:00");
        Student ada = createStudent("1001", "Ada", "Lovelace", 1);
        jdbc.update("UPDATE student SET created_at = ? WHERE id = ?", Timestamp.from(newYork("2026-03-01T12:00")), ada.getId());
        createSeason("2026 Off-season", SeasonType.OFF_SEASON, "2026-05-01", "2026-12-15", 1, 20);
        comp = createSeason("2027 Competition", SeasonType.COMPETITION, "2027-01-05", "2027-04-30");
        newbie = createStudent("1004", "Hedy", "Lamarr", 1);
        jdbc.update("UPDATE student SET created_at = ? WHERE id = ?", Timestamp.from(newYork("2026-12-20T12:00")), newbie.getId());
        setNow("2027-01-02T12:00");
    }

    private String html(RequestBuilder request) throws Exception {
        return mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void adminSeesTheReportWithAndWithoutASeasonInTheUrl() throws Exception {
        String page = html(get("/admin/reports/qualification").with(CHRIS));
        assertThat(page).contains("2027 Competition", "2026 Off-season", "Lovelace, Ada",
                "Not qualified", "New member: needs a decision");

        String picked = html(get("/admin/reports/qualification").param("season", comp.getId().toString()).with(CHRIS));
        assertThat(picked).contains("Competition qualification: <span>2027 Competition</span>", "Lamarr, Hedy");
    }

    @Test
    void withoutACompetitionSeasonThePageExplainsWhatToDo() throws Exception {
        seasonService.delete(comp.getId(), "test");
        assertThat(html(get("/admin/reports/qualification").with(CHRIS))).contains("Add a Competition season first");
    }

    @Test
    void mentorsCannotOpenTheReportOrItsCsvAndDontSeeTheCard() throws Exception {
        mvc.perform(get("/admin/reports/qualification").with(MONA)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/reports/qualification").param("season", comp.getId().toString()).with(MONA))
                .andExpect(status().isForbidden());
        mvc.perform(get("/admin/reports/qualification.csv").with(MONA)).andExpect(status().isForbidden());
        mvc.perform(post("/admin/reports/qualification/decision").with(MONA).with(csrf())
                        .param("seasonId", comp.getId().toString()).param("studentId", newbie.getId().toString())
                        .param("choice", "MAY_COMPETE_ADMIN"))
                .andExpect(status().isForbidden());
        assertThat(decisions.count()).isZero();

        assertThat(html(get("/admin/reports").with(MONA))).doesNotContain("Competition qualification");
        assertThat(html(get("/admin/reports").with(CHRIS))).contains("Competition qualification");
    }

    @Test
    void recordingADecisionShowsWhoDecided() throws Exception {
        mvc.perform(post("/admin/reports/qualification/decision").with(CHRIS).with(csrf())
                        .param("seasonId", comp.getId().toString()).param("studentId", newbie.getId().toString())
                        .param("choice", "MAY_COMPETE_JOINED_LATE"))
                .andExpect(redirectedUrl("/admin/reports/qualification?season=" + comp.getId()))
                .andExpect(flash().attribute("message", "Decision saved."));

        String page = html(get("/admin/reports/qualification").param("season", comp.getId().toString()).with(CHRIS));
        assertThat(page).contains("decided by <span>chris</span>", "May compete: joined during competition season");

        mvc.perform(post("/admin/reports/qualification/decision").with(CHRIS).with(csrf())
                        .param("seasonId", comp.getId().toString()).param("studentId", newbie.getId().toString())
                        .param("choice", ""))
                .andExpect(flash().attribute("message", "Decision cleared."));
        assertThat(decisions.count()).isZero();
    }

    @Test
    void anUnknownChoiceChangesNothing() throws Exception {
        mvc.perform(post("/admin/reports/qualification/decision").with(CHRIS).with(csrf())
                        .param("seasonId", comp.getId().toString()).param("studentId", newbie.getId().toString())
                        .param("choice", "BECAUSE_I_SAID_SO"))
                .andExpect(flash().attribute("error", "Pick one of the choices in the list. Nothing was changed."));
        assertThat(decisions.count()).isZero();
    }

    @Test
    void csvDownloadIsLoggedWithoutResults(CapturedOutput output) throws Exception {
        byte[] body = mvc.perform(get("/admin/reports/qualification.csv").param("season", comp.getId().toString()).with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"soarin-qualification-season-" + comp.getId() + ".csv\""))
                .andReturn().getResponse().getContentAsByteArray();
        String csv = new String(body, StandardCharsets.UTF_8);
        assertThat(csv).contains("last_name,first_name,student_number,years_of_service,required_hours,hours_done,"
                + "hours_still_needed,result,calculated_result,decision,decided_by,decided_at");
        assertThat(csv).contains("Lamarr,Hedy,1004,1,20.00,0.00,20.00,New member: needs a decision,New member: needs a decision,,,");

        assertThat(output.getAll()).contains("Admin 'chris' exported the competition qualification report for season " + comp.getId());
        assertThat(output.getAll()).doesNotContain("Lamarr", "New member: needs a decision");
    }
}
