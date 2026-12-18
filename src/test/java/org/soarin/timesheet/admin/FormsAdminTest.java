package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.forms.FormRecordRepository;
import org.soarin.timesheet.forms.FormService;
import org.soarin.timesheet.forms.FormType;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** The forms grid, its CSV, the form types pages, and mentors' read-only view. */
class FormsAdminTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private FormService forms;

    @Autowired
    private FormRecordRepository records;

    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");
    private static final RequestPostProcessor MONA = user("mona").roles("MENTOR");

    private Student ada;
    private FormType safety;

    @BeforeEach
    void setUp() {
        createAdmin("chris");
        createMentor("mona");
        ada = createStudent("1001", "Ada", "Lovelace");
        safety = forms.createType("Shop Safety Quiz", null, 0, "chris");
    }

    private String key() {
        return ada.getId() + ":" + safety.getId();
    }

    @Test
    void gridRendersAndSavesTicks() throws Exception {
        mvc.perform(get("/admin/forms").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Lovelace, Ada")))
                .andExpect(content().string(containsString("Shop Safety Quiz")));

        mvc.perform(post("/admin/forms").with(CHRIS).with(csrf()).param("done", key()).param("q", "love").param("missing", "true"))
                .andExpect(redirectedUrl("/admin/forms?q=love&missing=true"))
                .andExpect(flash().attribute("message", containsString("1 ticked")));
        assertThat(records.findForStudent(ada.getId())).hasSize(1);

        // Untick: it was ticked when the page was shown ("was"), and isn't sent as "done" now.
        mvc.perform(post("/admin/forms").with(CHRIS).with(csrf()).param("was", key()))
                .andExpect(redirectedUrl("/admin/forms"));
        assertThat(records.findForStudent(ada.getId())).isEmpty();
    }

    @Test
    void garbledCellsAreReportedNotGuessed() throws Exception {
        mvc.perform(post("/admin/forms").with(CHRIS).with(csrf()).param("done", "nonsense"))
                .andExpect(redirectedUrl("/admin/forms"))
                .andExpect(flash().attribute("error", containsString("reload")));
        assertThat(records.findForStudent(ada.getId())).isEmpty();
    }

    @Test
    void csvMarksTurnedInFormsAndNeutralizesFormulaLookingFormNames() throws Exception {
        forms.createType("=SUM(A1)", null, 5, "chris");
        forms.saveGrid(List.of(), List.of(FormService.Cell.parse(key())), "chris");

        MvcResult result = mvc.perform(get("/admin/forms.csv").with(CHRIS)).andExpect(status().isOk()).andReturn();
        String csv = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);

        assertThat(csv).startsWith("﻿last_name,first_name,student_number,Shop Safety Quiz,'=SUM(A1),missing")
                .contains("Lovelace,Ada,1001,yes,,1");
    }

    @Test
    void manageFormTypes() throws Exception {
        mvc.perform(post("/admin/forms/types").with(CHRIS).with(csrf())
                        .param("name", "Photo Release").param("description", "Parent signs").param("sortOrder", "2"))
                .andExpect(redirectedUrl("/admin/forms/types"));
        FormType photo = forms.allTypes().stream().filter(t -> t.getName().equals("Photo Release")).findFirst().orElseThrow();

        mvc.perform(post("/admin/forms/types/" + photo.getId()).with(CHRIS).with(csrf())
                        .param("name", "Photo Release").param("sortOrder", "two"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("whole number")));
        assertThat(forms.getType(photo.getId()).getSortOrder()).isEqualTo(2);

        mvc.perform(post("/admin/forms/types/" + photo.getId() + "/archive").with(CHRIS).with(csrf()))
                .andExpect(redirectedUrl("/admin/forms/types"));
        assertThat(forms.getType(photo.getId()).isActive()).isFalse();
        mvc.perform(post("/admin/forms/types/" + photo.getId() + "/delete").with(CHRIS).with(csrf()))
                .andExpect(redirectedUrl("/admin/forms/types"));
        assertThat(forms.allTypes()).extracting(FormType::getName).doesNotContain("Photo Release");
    }

    @Test
    void deletingAFormInUseIsRefused() throws Exception {
        forms.saveGrid(List.of(), List.of(FormService.Cell.parse(key())), "chris");

        mvc.perform(post("/admin/forms/types/" + safety.getId() + "/delete").with(CHRIS).with(csrf()))
                .andExpect(flash().attribute("error", containsString("Archive it instead")));
        assertThat(forms.allTypes()).hasSize(1);
    }

    @Test
    void studentEditPageShowsTheirForms() throws Exception {
        forms.saveGrid(List.of(), List.of(FormService.Cell.parse(key())), "chris");

        mvc.perform(get("/admin/students/" + ada.getId() + "/edit").with(CHRIS))
                .andExpect(content().string(containsString("Shop Safety Quiz")))
                .andExpect(content().string(containsString("recorded by chris")));
    }

    @Test
    void mentorsSeeTheGridReadOnly() throws Exception {
        mvc.perform(get("/admin/forms").with(MONA))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("disabled")))
                .andExpect(content().string(containsString("Read-only")))
                .andExpect(content().string(not(containsString(">Save<"))))
                .andExpect(content().string(not(containsString("Download CSV"))));

        mvc.perform(post("/admin/forms").with(MONA).with(csrf()).param("done", key())).andExpect(status().isForbidden());
        mvc.perform(get("/admin/forms.csv").with(MONA)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/forms/types").with(MONA)).andExpect(status().isForbidden());
        mvc.perform(post("/admin/forms/types").with(MONA).with(csrf()).param("name", "X")).andExpect(status().isForbidden());
        assertThat(records.findForStudent(ada.getId())).isEmpty();
    }

    /**
     * The "Forms" list on a student's Edit page says "Done:" / "Not done:" in words. It used to
     * show tick and cross symbols, which the Pi's browser can draw as empty boxes (issue #63).
     */
    @Test
    void studentEditPageSaysDoneOrNotDoneInWords() throws Exception {
        forms.createType("Consent and Release", null, 1, "chris");
        forms.saveGrid(List.of(), List.of(FormService.Cell.parse(key())), "chris"); // Safety Quiz turned in

        mvc.perform(get("/admin/students/" + ada.getId() + "/edit").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(">Done:</span>")))
                .andExpect(content().string(containsString(">Not done:</span>")))
                .andExpect(content().string(not(containsString("✔")))) // heavy check mark
                .andExpect(content().string(not(containsString("✘")))); // heavy ballot X
    }
}
