package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.kiosk.KioskService;
import org.soarin.timesheet.kiosk.ScanOutcome;
import org.soarin.timesheet.student.GradeLevel;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentService;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Tests the student admin pages ({@link StudentAdminController}) through HTTP, as a signed-in admin. */
class StudentAdminTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private KioskService kiosk;

    @Autowired
    private StudentService studentService;

    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");

    @BeforeEach
    void signInAsChris() {
        createAdmin("chris");
    }

    @Test
    void addAStudent() throws Exception {
        mvc.perform(post("/admin/students").with(CHRIS).with(csrf())
                        .param("studentNumber", " ab-12 ")
                        .param("firstName", "Ada")
                        .param("lastName", "Lovelace")
                        .param("yearsOfService", "3")
                        .param("gradeLevel", "JUNIOR"))
                .andExpect(redirectedUrl("/admin/students"));

        Student saved = students.findByStudentNumber("AB-12").orElseThrow();
        assertThat(saved.getFirstName()).isEqualTo("Ada");
        assertThat(saved.getYearsOfService()).isEqualTo(3);
        assertThat(saved.getGradeLevel()).isEqualTo(GradeLevel.JUNIOR);
        assertThat(saved.isActive()).isTrue();
    }

    @Test
    void yearsOfServiceAndGradeMayBeNotSet() throws Exception {
        mvc.perform(post("/admin/students").with(CHRIS).with(csrf())
                        .param("studentNumber", "1").param("firstName", "A").param("lastName", "B")
                        .param("yearsOfService", "").param("gradeLevel", ""))
                .andExpect(redirectedUrl("/admin/students"));
        Student saved = students.findByStudentNumber("1").orElseThrow();
        assertThat(saved.getYearsOfService()).isNull();
        assertThat(saved.getGradeLevel()).isNull();
    }

    @Test
    void yearsOfServiceOutsideOneToTwelveIsRefused() throws Exception {
        for (String bad : new String[] {"0", "13", "22"}) {
            mvc.perform(post("/admin/students").with(CHRIS).with(csrf())
                            .param("studentNumber", "1").param("firstName", "A").param("lastName", "B")
                            .param("yearsOfService", bad))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("Years of service must be between 1 and 12")));
        }
        assertThat(students.count()).isZero();
    }

    @Test
    void theAddFormStartsAtYearOneAndOffersEveryGrade() throws Exception {
        String html = mvc.perform(get("/admin/students/new").with(CHRIS))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).containsPattern("<option[^>]*value=\"1\"[^>]*selected[^>]*>1</option>");
        assertThat(html).contains(">Not set</option>", ">Freshman</option>", ">Sophomore</option>",
                ">Junior</option>", ">Senior</option>");
    }

    @Test
    void theEditFormShowsNotSetForAStudentWithoutYears() throws Exception {
        long id = createStudent("1001", "Ada", "Lovelace").getId();
        String html = mvc.perform(get("/admin/students/" + id + "/edit").with(CHRIS))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        // No numbered option is pre-selected, so the browser shows the first one: "Not set".
        assertThat(html).doesNotContainPattern("<option[^>]*value=\"\\d+\"[^>]*selected");
    }

    @Test
    void theListShowsYearsAndGradeAndCanFilterToNotSet() throws Exception {
        Student ada = createStudent("1001", "Ada", "Lovelace");
        ada.setYearsOfService(2);
        ada.setGradeLevel(GradeLevel.SOPHOMORE);
        students.save(ada);
        createStudent("1002", "Grace", "Hopper");             // years not set

        String all = mvc.perform(get("/admin/students").with(CHRIS))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(all).contains("Lovelace", "Hopper", "Sophomore", "Not set")
                .contains("1 active student has years of service not set.");

        // Opened WITH query parameters, like the filter's own link (guards against Thymeleaf
        // restricted-mode errors that only show up when parameters are present).
        String filtered = mvc.perform(get("/admin/students")
                        .param("q", "").param("show", "ACTIVE").param("yearsNotSet", "true").with(CHRIS))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(filtered).contains("Hopper").doesNotContain("Lovelace")
                .containsPattern("<input(?=[^>]*name=\"yearsNotSet\")(?=[^>]*checked)[^>]*>");
    }

    @Test
    void mentorsCanViewTheListWithTheFilterButNotTheReminder() throws Exception {
        createMentor("mona");
        createStudent("1002", "Grace", "Hopper");
        String html = mvc.perform(get("/admin/students").param("yearsNotSet", "true")
                        .with(user("mona").roles("MENTOR")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("Hopper").doesNotContain("years of service not set.")
                .doesNotContain("Advance years of service");
    }

    @Test
    void editingAStudentSavesYearsAndGrade() throws Exception {
        long id = createStudent("1001", "Ada", "Lovelace").getId();
        mvc.perform(post("/admin/students/" + id).with(CHRIS).with(csrf())
                        .param("studentNumber", "1001").param("firstName", "Ada").param("lastName", "Lovelace")
                        .param("yearsOfService", "4").param("gradeLevel", "SENIOR"))
                .andExpect(redirectedUrl("/admin/students"));
        Student saved = students.findById(id).orElseThrow();
        assertThat(saved.getYearsOfService()).isEqualTo(4);
        assertThat(saved.getGradeLevel()).isEqualTo(GradeLevel.SENIOR);
    }

    @Test
    void invalidInputShowsErrorsAndSavesNothing() throws Exception {
        mvc.perform(post("/admin/students").with(CHRIS).with(csrf())
                        .param("studentNumber", "12 34!")
                        .param("firstName", "")
                        .param("lastName", "Lovelace"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("student", "studentNumber", "firstName"));
        assertThat(students.count()).isZero();
    }

    @Test
    void duplicateStudentIdIsRejectedEvenIfTheOtherStudentIsInactive() throws Exception {
        Student old = createStudent("123456", "Former", "Member");
        old.setActive(false);
        students.save(old);

        mvc.perform(post("/admin/students").with(CHRIS).with(csrf())
                        .param("studentNumber", "123456").param("firstName", "New").param("lastName", "Person"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("student", "studentNumber"));
        assertThat(students.count()).isEqualTo(1);
    }

    @Test
    void changingTheStudentIdKeepsTheirTimeHistory() throws Exception {
        Student ada = createStudent("111", "Ada", "Lovelace");
        assertThat(kiosk.scan("111").outcome()).isEqualTo(ScanOutcome.SIGNED_IN);

        mvc.perform(post("/admin/students/" + ada.getId()).with(CHRIS).with(csrf())
                        .param("studentNumber", "222").param("firstName", "Ada").param("lastName", "Lovelace"))
                .andExpect(redirectedUrl("/admin/students"));

        clock.advance(Duration.ofHours(1));
        assertThat(kiosk.scan("111").outcome()).isEqualTo(ScanOutcome.UNKNOWN_ID);
        assertThat(kiosk.scan("222").outcome()).isEqualTo(ScanOutcome.SIGNED_OUT); // same open entry
    }

    @Test
    void editingToAnotherStudentsIdIsRejected() throws Exception {
        createStudent("111", "Ada", "Lovelace");
        Student grace = createStudent("222", "Grace", "Hopper");

        mvc.perform(post("/admin/students/" + grace.getId()).with(CHRIS).with(csrf())
                        .param("studentNumber", "111").param("firstName", "Grace").param("lastName", "Hopper"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("student", "studentNumber"));
        assertThat(students.findById(grace.getId()).orElseThrow().getStudentNumber()).isEqualTo("222");
    }

    @Test
    void deactivatedStudentIsNotRecognizedAtTheKioskUntilReactivated() throws Exception {
        Student ada = createStudent("111", "Ada", "Lovelace");

        mvc.perform(post("/admin/students/" + ada.getId() + "/deactivate").with(CHRIS).with(csrf()))
                .andExpect(redirectedUrl("/admin/students/" + ada.getId() + "/edit"));
        assertThat(kiosk.scan("111").outcome()).isEqualTo(ScanOutcome.UNKNOWN_ID);

        mvc.perform(post("/admin/students/" + ada.getId() + "/reactivate").with(CHRIS).with(csrf()));
        assertThat(kiosk.scan("111").outcome()).isEqualTo(ScanOutcome.SIGNED_IN);
    }

    /** Same protection as admin accounts: an edit based on stale data can't undo a deactivation. */
    @Test
    void aStaleEditCannotUndoAStudentDeactivation() {
        Student ada = createStudent("111", "Ada", "Lovelace");
        Student loadedBeforeDeactivation = students.findById(ada.getId()).orElseThrow();

        studentService.setActive(ada.getId(), false, "chris");

        loadedBeforeDeactivation.updateDetails("111", "Ada", "King", null, null);
        assertThatThrownBy(() -> students.save(loadedBeforeDeactivation))
                .isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(students.findById(ada.getId()).orElseThrow().isActive()).isFalse();
    }

    @Test
    void searchFindsByNameOrIdAndFiltersByStatus() throws Exception {
        createStudent("111", "Ada", "Lovelace");
        createStudent("222", "Grace", "Hopper");
        Student alan = createStudent("333", "Alan", "Turing");
        alan.setActive(false);
        students.save(alan);

        mvc.perform(get("/admin/students").param("q", "LOVE").with(CHRIS))
                .andExpect(model().attribute("students", hasSize(1)));
        mvc.perform(get("/admin/students").param("q", "222").with(CHRIS))
                .andExpect(model().attribute("students", hasSize(1)));
        mvc.perform(get("/admin/students").param("q", "grace hopper").with(CHRIS))
                .andExpect(model().attribute("students", hasSize(1)));
        mvc.perform(get("/admin/students").with(CHRIS))
                .andExpect(model().attribute("students", hasSize(2)));
        mvc.perform(get("/admin/students").param("show", "INACTIVE").with(CHRIS))
                .andExpect(model().attribute("students", hasSize(1)));
        mvc.perform(get("/admin/students").param("show", "ALL").with(CHRIS))
                .andExpect(model().attribute("students", hasSize(3)));
    }

    @Test
    void searchTreatsWildcardCharactersLiterally() {
        createStudent("111", "Ada", "Lovelace");
        assertThat(studentService.search("%", StudentService.Filter.ALL)).isEmpty();
        assertThat(studentService.search("_", StudentService.Filter.ALL)).isEmpty();
        assertThat(studentService.search("", StudentService.Filter.ALL)).hasSize(1);
    }

    @Test
    void uploadingACsvImportsStudents() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "roster.csv", "text/csv",
                "student_number,first_name,last_name\n111,Ada,Lovelace\n222,Grace,Hopper\n".getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart("/admin/students/import").file(file).with(CHRIS).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Import complete")));
        assertThat(students.count()).isEqualTo(2);
    }

    @Test
    void uploadWithErrorsShowsThemAndImportsNothing() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "roster.csv", "text/csv",
                "student_number,first_name,last_name\n111,Ada,Lovelace\nbad id!,Grace,Hopper\n".getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart("/admin/students/import").file(file).with(CHRIS).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Nothing was imported")))
                .andExpect(content().string(containsString("Line 3")));
        assertThat(students.count()).isZero();
    }

    @Test
    void csvTemplateDownloads() throws Exception {
        mvc.perform(get("/admin/students/import/template.csv").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("students-template.csv")))
                .andExpect(content().string(containsString("student_number,first_name,last_name,years_of_service,grade_level")));
    }
}
