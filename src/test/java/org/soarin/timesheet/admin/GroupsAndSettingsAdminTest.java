package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.groups.StudentGroup;
import org.soarin.timesheet.groups.StudentGroupRepository;
import org.soarin.timesheet.season.SeasonService;
import org.soarin.timesheet.season.SeasonType;
import org.soarin.timesheet.season.ShopSettings;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.soarin.timesheet.timelog.TimeEntry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** The Groups and Settings pages, group checkboxes on the student form, and the required shop time report. */
class GroupsAndSettingsAdminTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private StudentGroupRepository groups;

    @Autowired
    private SeasonService season;

    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");
    private static final RequestPostProcessor MONA = user("mona").roles("MENTOR");

    private Student ada;

    @BeforeEach
    void setUp() {
        createAdmin("chris");
        createMentor("mona");
        ada = createStudent("1001", "Ada", "Lovelace");
    }

    // ---- groups -----------------------------------------------------------------------------

    @Test
    void addEditAndDeleteAGroup() throws Exception {
        mvc.perform(post("/admin/groups").with(CHRIS).with(csrf()).param("name", "Build"))
                .andExpect(redirectedUrl("/admin/groups"));
        StudentGroup build = groups.findByNameIgnoreCase("build").orElseThrow();

        mvc.perform(post("/admin/groups/" + build.getId()).with(CHRIS).with(csrf()).param("name", "Build team"))
                .andExpect(redirectedUrl("/admin/groups"));
        assertThat(groups.findById(build.getId()).orElseThrow().getName()).isEqualTo("Build team");

        mvc.perform(post("/admin/groups/" + build.getId() + "/delete").with(CHRIS).with(csrf()))
                .andExpect(redirectedUrl("/admin/groups"));
        assertThat(groups.count()).isZero();
    }

    /** Issue #48: groups no longer have hours - the pages don't offer or show them. */
    @Test
    void groupPagesNoLongerMentionGroupHours() throws Exception {
        StudentGroup build = createGroup("Build");
        mvc.perform(get("/admin/groups").with(CHRIS)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Required hours</th>"))));
        mvc.perform(get("/admin/groups/" + build.getId() + "/edit").with(CHRIS)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("name=\"requiredHours\""))))
                .andExpect(content().string(containsString("Settings &rarr; Seasons")));
    }

    @Test
    void duplicateGroupNameShowsAnError() throws Exception {
        createGroup("Build");
        mvc.perform(post("/admin/groups").with(CHRIS).with(csrf()).param("name", "build"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("already a group")));
    }

    /** Issue #36: the Students list has a Groups column, for admins and for read-only mentor logins. */
    @Test
    void studentsListShowsEachStudentsGroups() throws Exception {
        StudentGroup programming = createGroup("Programming");
        StudentGroup build = createGroup("Build");
        putInGroups(ada, programming, build);
        createStudent("1002", "Grace", "Hopper"); // in no group: shown as "-"

        for (RequestPostProcessor who : new RequestPostProcessor[] {CHRIS, MONA}) {
            mvc.perform(get("/admin/students").with(who))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("<th>Groups</th>")))
                    // Alphabetical, comma-separated.
                    .andExpect(content().string(containsString("Build, Programming")));
        }
        assertThat(groupService.groupNamesFor(java.util.List.of(ada.getId())))
                .containsEntry(ada.getId(), java.util.List.of("Build", "Programming"));
        assertThat(groupService.groupNamesFor(java.util.List.of())).isEmpty();
    }

    // ---- student form checkboxes ------------------------------------------------------------

    @Test
    void tickingAndUntickingGroupsOnTheStudentForm() throws Exception {
        StudentGroup build = createGroup("Build");
        StudentGroup outreach = createGroup("Outreach");

        mvc.perform(post("/admin/students/" + ada.getId()).with(CHRIS).with(csrf())
                        .param("studentNumber", "1001").param("firstName", "Ada").param("lastName", "Lovelace")
                        .param("groupIds", String.valueOf(build.getId()), String.valueOf(outreach.getId()))
                        .param("_groupIds", "on"))
                .andExpect(redirectedUrl("/admin/students"));
        assertThat(students.findWithGroupsById(ada.getId()).orElseThrow().getGroups()).hasSize(2);

        // Every box unticked: browsers send only the hidden "_groupIds" marker -> no groups.
        mvc.perform(post("/admin/students/" + ada.getId()).with(CHRIS).with(csrf())
                        .param("studentNumber", "1001").param("firstName", "Ada").param("lastName", "Lovelace")
                        .param("_groupIds", "on"))
                .andExpect(redirectedUrl("/admin/students"));
        assertThat(students.findWithGroupsById(ada.getId()).orElseThrow().getGroups()).isEmpty();
    }

    @Test
    void csvImportLeavesGroupsAlone() throws Exception {
        StudentGroup build = createGroup("Build");
        putInGroups(ada, build);
        MockMultipartFile csv = new MockMultipartFile("file", "r.csv", "text/csv",
                "student_number,first_name,last_name\n1001,Ada,King\n".getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart("/admin/students/import").file(csv).with(CHRIS).with(csrf())).andExpect(status().isOk());

        Student after = students.findWithGroupsById(ada.getId()).orElseThrow();
        assertThat(after.getLastName()).isEqualTo("King");
        assertThat(after.getGroups()).extracting(StudentGroup::getName).containsExactly("Build");
    }

    // ---- settings ---------------------------------------------------------------------------

    @Test
    void settingsShowsTheActiveSeasonAndTogglesTheKiosk() throws Exception {
        mvc.perform(get("/admin/settings").with(CHRIS)).andExpect(status().isOk())
                .andExpect(content().string(containsString("No season is active today")))
                .andExpect(content().string(containsString("none have been set up yet")));

        createSeason("2026 Build Season", SeasonType.COMPETITION, "2026-01-05", "2026-04-15");
        mvc.perform(post("/admin/settings/kiosk").with(CHRIS).with(csrf()).param("show", "true"))
                .andExpect(redirectedUrl("/admin/settings"));

        mvc.perform(get("/admin/settings").with(CHRIS)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Active now: <strong>2026 Build Season</strong>")));
        ShopSettings settings = season.settings();
        assertThat(settings.isKioskShowsSeasonProgress()).isTrue();
    }

    // ---- required shop time report ----------------------------------------------------------

    @Test
    void requirementReportAskForASeasonFirst() throws Exception {
        mvc.perform(get("/admin/reports/requirements").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("No seasons have been set up yet")));
        mvc.perform(get("/admin/reports/requirements.csv").with(CHRIS)).andExpect(status().isBadRequest());
    }

    @Test
    void requirementReportAndCsv() throws Exception {
        createSeason("Test", SeasonType.OFF_SEASON, "2026-01-01", "2026-01-10", 1, 10);
        setNow("2026-01-05T20:00");
        ada.setYearsOfService(1);
        students.save(ada);
        putInGroups(ada, createGroup("Build"));
        entries.save(TimeEntry.manual(ada, newYork("2026-01-02T15:00"), newYork("2026-01-02T21:00")));

        mvc.perform(get("/admin/reports/requirements").with(CHRIS))
                .andExpect(content().string(containsString("Lovelace, Ada")))
                .andExpect(content().string(containsString("On track")));

        MvcResult result = mvc.perform(get("/admin/reports/requirements.csv").with(CHRIS)).andExpect(status().isOk()).andReturn();
        assertThat(new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8))
                .contains("last_name,first_name,student_number,years_of_service,groups,required_hours,hours_done,hours_remaining,expected_by_now,status")
                .contains("Lovelace,Ada,1001,1,Build,10.00,6.00,4.00,5.00,On track");
    }

    // ---- mentors ----------------------------------------------------------------------------

    @Test
    void mentorsCanViewGroupsAndTheRequirementReportButNotChangeThem() throws Exception {
        StudentGroup build = createGroup("Build");

        mvc.perform(get("/admin/groups").with(MONA)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Add group"))));
        mvc.perform(get("/admin/groups/" + build.getId() + "/members").with(MONA)).andExpect(status().isOk());
        mvc.perform(get("/admin/reports/requirements").with(MONA)).andExpect(status().isOk());

        mvc.perform(get("/admin/groups/new").with(MONA)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/groups/" + build.getId() + "/edit").with(MONA)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/settings").with(MONA)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/reports/requirements.csv").with(MONA)).andExpect(status().isForbidden());
        mvc.perform(post("/admin/groups").with(MONA).with(csrf()).param("name", "X")).andExpect(status().isForbidden());
        mvc.perform(post("/admin/groups/" + build.getId() + "/delete").with(MONA).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/admin/settings/kiosk").with(MONA).with(csrf()).param("show", "true")).andExpect(status().isForbidden());
        assertThat(groups.count()).isEqualTo(1);
        assertThat(season.settings().isKioskShowsSeasonProgress()).isFalse();
    }
}
