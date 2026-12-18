package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.groups.StudentGroup;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * "Save and add another" on the Add student page: scan a badge, type the name, press Enter, repeat
 * (see {@code StudentAdminController.create}).
 */
class AddAnotherStudentTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");

    private StudentGroup build;

    @BeforeEach
    void setUp() {
        createAdmin("chris");
        build = createGroup("Build", 60);
    }

    private String page(String url) throws Exception {
        return mvc.perform(get(url).with(CHRIS)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    /** The &lt;input&gt; tag for the badge ID, so we can check its attributes. */
    private static String badgeInput(String html) {
        int at = html.indexOf("name=\"studentNumber\"");
        return html.substring(html.lastIndexOf("<input", at), html.indexOf('>', at) + 1);
    }

    @Test
    void theAddPageIsReadyForAScan() throws Exception {
        String html = page("/admin/students/new");

        assertThat(badgeInput(html)).contains("autofocus");
        // "Add student" is the default (first) button; "Save and add another" is offered next to it.
        assertThat(html.indexOf("class=\"primary\">Add student<")).isPositive()
                .isLessThan(html.indexOf(">Save and add another<"));
    }

    @Test
    void theEditPageDoesNotGrabTheCursor() throws Exception {
        long id = createStudent("1001", "Ada", "Lovelace").getId();
        assertThat(badgeInput(page("/admin/students/" + id + "/edit"))).doesNotContain("autofocus");
    }

    @Test
    void saveAndAddAnotherComesBackToAnEmptyFormKeepingYearAndGroups() throws Exception {
        MvcResult saved = mvc.perform(post("/admin/students").with(CHRIS).with(csrf())
                        .param("studentNumber", "1001").param("firstName", "Ada").param("lastName", "Lovelace")
                        .param("yearsOfService", "2").param("gradeLevel", "SOPHOMORE").param("groupIds", build.getId().toString())
                        .param("addAnother", "true"))
                .andExpect(redirectedUrl("/admin/students/new"))
                .andExpect(flash().attribute("message", "Added Ada Lovelace. Scan the next badge."))
                .andReturn();
        assertThat(students.findByStudentNumber("1001")).isPresent();

        // Follow the redirect, carrying the "flash" attributes like a browser would.
        String html = mvc.perform(get("/admin/students/new").with(CHRIS).flashAttrs(saved.getFlashMap()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(html).contains("Added Ada Lovelace. Scan the next badge.");
        assertThat(badgeInput(html)).contains("autofocus").contains("value=\"\"");
        // years of service and grade kept: those options are pre-selected
        assertThat(html).containsPattern("<option[^>]*value=\"2\"[^>]*selected[^>]*>2</option>");
        assertThat(html).containsPattern("<option[^>]*value=\"SOPHOMORE\"[^>]*selected[^>]*>Sophomore</option>");
        // group kept: the Build checkbox is ticked (attributes can come in any order)
        assertThat(html).containsPattern("<input(?=[^>]*name=\"groupIds\")(?=[^>]*value=\"" + build.getId() + "\")(?=[^>]*checked)[^>]*>");
        // Now "Save and add another" is the default button, so Enter keeps the batch going.
        assertThat(html.indexOf(">Save and add another<")).isPositive()
                .isLessThan(html.indexOf(">Save and finish<"));
    }

    @Test
    void saveAndFinishGoesToTheList() throws Exception {
        mvc.perform(post("/admin/students").with(CHRIS).with(csrf())
                        .param("studentNumber", "1002").param("firstName", "Bob").param("lastName", "Builder"))
                .andExpect(redirectedUrl("/admin/students"))
                .andExpect(flash().attribute("message", "Added Bob Builder."));
    }

    @Test
    void aBadgeThatIsAlreadyUsedIsShownAsAnErrorAndTheBatchCarriesOn() throws Exception {
        createStudent("1001", "Ada", "Lovelace");

        String html = mvc.perform(post("/admin/students").with(CHRIS).with(csrf())
                        .param("studentNumber", "1001").param("firstName", "Someone").param("lastName", "Else")
                        .param("addAnother", "true"))
                .andExpect(status().isOk()) // the form again, with the error next to the badge box
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("field-error");
        assertThat(html.indexOf(">Save and add another<")).isPositive()
                .isLessThan(html.indexOf(">Save and finish<"));
        assertThat(students.count()).isEqualTo(1);
    }
}
