package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.forms.FormService;
import org.soarin.timesheet.reports.ReportRange;
import org.soarin.timesheet.reports.ReportService;
import org.soarin.timesheet.season.SeasonService;
import org.soarin.timesheet.student.PersonKind;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentDetails;
import org.soarin.timesheet.student.StudentService;
import org.soarin.timesheet.support.IntegrationTest;
import org.soarin.timesheet.timelog.TimeEntry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Mentor time: mentors scan in like students but are kept out of every student-only feature
 * (see {@code V7__mentor_time.sql}).
 */
class MentorTimeTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private StudentService people;

    @Autowired
    private ReportService reports;

    @Autowired
    private SeasonService season;

    @Autowired
    private FormService forms;

    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");
    private static final RequestPostProcessor MONA = user("mona").roles("MENTOR");

    private Student ada;
    private Student sam;

    @BeforeEach
    void setUp() {
        createAdmin("chris");
        createMentor("mona");
        setNow("2026-11-20T12:00");
        ada = createStudent("1001", "Ada", "Lovelace");
        sam = people.create(new StudentDetails("M-100", "Sam", "Smith"), PersonKind.MENTOR, "chris");
        entries.save(TimeEntry.manual(ada, newYork("2026-11-16T15:00"), newYork("2026-11-16T17:00")));
        entries.save(TimeEntry.manual(sam, newYork("2026-11-16T15:00"), newYork("2026-11-16T18:00")));
    }

    private static final ReportRange WEEK = new ReportRange(LocalDate.parse("2026-11-16"), LocalDate.parse("2026-11-20"));

    // ---- managing mentors -------------------------------------------------------------------

    @Test
    void addAMentorFromTheMentorsPage() throws Exception {
        mvc.perform(post("/admin/mentors").with(CHRIS).with(csrf())
                        .param("studentNumber", "m-200").param("firstName", "Pat").param("lastName", "Jones"))
                .andExpect(redirectedUrl("/admin/mentors"));

        Student pat = students.findByStudentNumber("M-200").orElseThrow();
        assertThat(pat.getKind()).isEqualTo(PersonKind.MENTOR);
        mvc.perform(get("/admin/mentors").with(CHRIS)).andExpect(content().string(containsString("Jones")));
        mvc.perform(get("/admin/students").with(CHRIS)).andExpect(content().string(not(containsString("Jones"))));
    }

    @Test
    void badgeIdsAreUniqueAcrossStudentsAndMentors() throws Exception {
        mvc.perform(post("/admin/mentors").with(CHRIS).with(csrf())
                        .param("studentNumber", "1001").param("firstName", "Pat").param("lastName", "Jones"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("mentor", "studentNumber"));
    }

    @Test
    void studentAndMentorPagesDontCross() throws Exception {
        mvc.perform(get("/admin/students/" + sam.getId() + "/edit").with(CHRIS)).andExpect(status().isNotFound());
        mvc.perform(get("/admin/mentors/" + ada.getId() + "/edit").with(CHRIS)).andExpect(status().isNotFound());
        mvc.perform(get("/admin/mentors/" + sam.getId() + "/edit").with(CHRIS)).andExpect(status().isOk());
    }

    // ---- group mentors (issue #46) -----------------------------------------------------------

    @Test
    void aMentorCanBeTickedIntoGroupsOnTheirEditPage() throws Exception {
        org.soarin.timesheet.groups.StudentGroup build = createGroup("Build");

        mvc.perform(get("/admin/mentors/" + sam.getId() + "/edit").with(CHRIS))
                .andExpect(content().string(containsString("Group mentor for")));
        mvc.perform(post("/admin/mentors/" + sam.getId()).with(CHRIS).with(csrf())
                        .param("studentNumber", "M-100").param("firstName", "Sam").param("lastName", "Smith")
                        .param("groupIds", String.valueOf(build.getId())).param("_groupIds", "on"))
                .andExpect(redirectedUrl("/admin/mentors"));

        assertThat(students.findWithGroupsById(sam.getId()).orElseThrow().getGroups())
                .extracting(org.soarin.timesheet.groups.StudentGroup::getName).containsExactly("Build");
        // The Mentors list shows the groups they mentor.
        mvc.perform(get("/admin/mentors").with(CHRIS)).andExpect(content().string(containsString("Build")));
    }

    @Test
    void groupPagesShowGroupMentorsSeparatelyFromMembers() throws Exception {
        org.soarin.timesheet.groups.StudentGroup build = createGroup("Build");
        putInGroups(ada, build);
        putInGroups(sam, build);

        // Groups list: 1 active member (the student), plus a "Mentors:" line.
        assertThat(groupService.list()).singleElement().satisfies(row -> {
            assertThat(row.activeMembers()).isEqualTo(1);
            assertThat(row.mentors()).containsExactly("Sam Smith");
        });
        mvc.perform(get("/admin/groups").with(MONA))
                .andExpect(content().string(containsString("Mentors: Sam Smith")));

        // Members page: the student in the table, the mentor on their own line (no badge ID shown).
        assertThat(groupService.members(build.getId())).extracting(Student::getLastName).containsExactly("Lovelace");
        assertThat(groupService.mentors(build.getId())).extracting(Student::getLastName).containsExactly("Smith");
        mvc.perform(get("/admin/groups/" + build.getId() + "/members").with(MONA))
                .andExpect(content().string(containsString("Mentors:")))
                .andExpect(content().string(containsString("Sam Smith")))
                .andExpect(content().string(not(containsString("M-100"))));
    }

    /**
     * A group with a mentor but no students: the Members page lists the mentor and says there are
     * no STUDENTS yet. It used to say "Nobody is in this group yet." right under the Mentors line,
     * which contradicted it (issue #64).
     */
    @Test
    void mentorOnlyGroupSaysNoStudentsYet() throws Exception {
        org.soarin.timesheet.groups.StudentGroup build = createGroup("Build");
        putInGroups(sam, build);

        mvc.perform(get("/admin/groups/" + build.getId() + "/members").with(MONA))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Sam Smith")))
                .andExpect(content().string(containsString("No students in this group yet.")))
                .andExpect(content().string(not(containsString("Nobody"))));
    }

    @Test
    void groupMentorsGetNoRequirementAndStayOutOfStudentFeatures() throws Exception {
        org.soarin.timesheet.groups.StudentGroup build = createGroup("Build");
        putInGroups(ada, build);
        putInGroups(sam, build);
        createSeason("Season", org.soarin.timesheet.season.SeasonType.COMPETITION, "2026-11-01", "2026-12-31", 1, 10);
        season.setKioskShowsSeasonProgress(true, "chris");

        assertThat(season.kioskProgressFor(students.findWithGroupsById(sam.getId()).orElseThrow())).isEmpty();
        assertThat(season.requirementReport(null).rows()).extracting(r -> r.student().getLastName())
                .containsExactly("Lovelace");
        forms.createType("Safety Quiz", null, 0, "chris");
        assertThat(forms.grid(new FormService.GridFilter(build.getId(), null, false)).rows())
                .extracting(r -> r.student().getLastName()).containsExactly("Lovelace");
        // At the kiosk a group mentor still gets no season line.
        mvc.perform(post("/api/kiosk/scan").contentType(MediaType.APPLICATION_JSON).content("{\"studentId\":\"m-100\"}"))
                .andExpect(jsonPath("$.status").value("SIGNED_IN"))
                .andExpect(jsonPath("$.season").value(nullValue()));
        // Their hours are still in Mentor time.
        assertThat(reports.teamTime(WEEK, PersonKind.MENTOR).rows()).extracting(r -> r.student().getLastName())
                .containsExactly("Smith");
    }

    // ---- kiosk ------------------------------------------------------------------------------

    @Test
    void mentorsScanAtTheKioskButNeverGetASeasonLine() throws Exception {
        createSeason("Season", org.soarin.timesheet.season.SeasonType.COMPETITION, "2026-11-01", "2026-12-31", 1, 10);
        season.setKioskShowsSeasonProgress(true, "chris");

        mvc.perform(post("/api/kiosk/scan").contentType(MediaType.APPLICATION_JSON).content("{\"studentId\":\"m-100\"}"))
                .andExpect(jsonPath("$.status").value("SIGNED_IN"))
                .andExpect(jsonPath("$.displayName").value("Sam S."))
                .andExpect(jsonPath("$.todayHours").value("0h 00m"))
                .andExpect(jsonPath("$.season").value(nullValue()));
    }

    // ---- reports keep students and mentors apart --------------------------------------------

    @Test
    void mentorTimeReportHasOnlyMentors() {
        ReportService.TeamTimeReport mentors = reports.teamTime(WEEK, PersonKind.MENTOR);
        assertThat(mentors.rows()).extracting(r -> r.student().getLastName()).containsExactly("Smith");
        assertThat(mentors.total()).isEqualTo(Duration.ofHours(3));

        ReportService.TeamTimeReport team = reports.teamTime(WEEK);
        assertThat(team.rows()).extracting(r -> r.student().getLastName()).containsExactly("Lovelace");
        assertThat(team.total()).isEqualTo(Duration.ofHours(2));

        assertThat(reports.daily(WEEK).days().get(0).studentsPresent()).isEqualTo(1);
        assertThat(reports.daily(WEEK).total()).isEqualTo(Duration.ofHours(2));
        assertThat(reports.roster(StudentService.Filter.ALL)).extracting(Student::getLastName).containsExactly("Lovelace");
    }

    @Test
    void mentorsAreLeftOutOfFormsAndRequirements() {
        forms.createType("Safety Quiz", null, 0, "chris");
        assertThat(forms.grid(new FormService.GridFilter(null, null, false)).rows())
                .extracting(r -> r.student().getLastName()).containsExactly("Lovelace");

        createSeason("Season", org.soarin.timesheet.season.SeasonType.COMPETITION, "2026-11-01", "2026-12-31", 1, 10);
        assertThat(season.requirementReport(null).rows()).extracting(r -> r.student().getLastName()).containsExactly("Lovelace");
    }

    @Test
    void mentorTimePageAndCsv() throws Exception {
        mvc.perform(get("/admin/reports/mentors").param("from", "2026-11-16").param("to", "2026-11-20").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Smith, Sam")))
                .andExpect(content().string(not(containsString("Lovelace"))));

        String csv = new String(mvc.perform(get("/admin/reports/mentors.csv")
                        .param("from", "2026-11-16").param("to", "2026-11-20").with(CHRIS))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(csv).contains("Smith,Sam,M-100,,,active,3.00").doesNotContain("Lovelace");
    }

    @Test
    void rosterImportRefusesAMentorsBadgeId() throws Exception {
        MockMultipartFile csv = new MockMultipartFile("file", "r.csv", "text/csv",
                "student_number,first_name,last_name\nM-100,Sneaky,Rename\n".getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart("/admin/students/import").file(csv).with(CHRIS).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("belongs to a mentor")));
        Student still = students.findById(sam.getId()).orElseThrow();
        assertThat(still.getFirstName()).isEqualTo("Sam");
        assertThat(still.getKind()).isEqualTo(PersonKind.MENTOR);
    }

    // ---- shared features work for mentors ---------------------------------------------------

    @Test
    void mentorTimesheetAndDashboard() throws Exception {
        mvc.perform(get("/admin/students/" + sam.getId() + "/timesheet").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Mentor details")))
                .andExpect(content().string(containsString("3h 00m")));
        mvc.perform(get("/admin").with(CHRIS))
                .andExpect(content().string(containsString("active mentors")));
    }

    // ---- mentor logins (read-only) ----------------------------------------------------------

    @Test
    void mentorLoginsCanViewButNotChange() throws Exception {
        mvc.perform(get("/admin/mentors").with(MONA)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Add mentor"))));
        mvc.perform(get("/admin/reports/mentors").with(MONA)).andExpect(status().isOk());

        mvc.perform(get("/admin/mentors/new").with(MONA)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/mentors/" + sam.getId() + "/edit").with(MONA)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/reports/mentors.csv").with(MONA)).andExpect(status().isForbidden());
        mvc.perform(post("/admin/mentors").with(MONA).with(csrf())
                .param("studentNumber", "M-9").param("firstName", "X").param("lastName", "Y")).andExpect(status().isForbidden());
        mvc.perform(post("/admin/mentors/" + sam.getId() + "/deactivate").with(MONA).with(csrf())).andExpect(status().isForbidden());
        assertThat(students.findById(sam.getId()).orElseThrow().isActive()).isTrue();
    }
}
