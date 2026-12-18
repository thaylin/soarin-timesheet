package org.soarin.timesheet.admin;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.soarin.timesheet.timelog.TimeEntry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Tests the Reports pages and CSV downloads ({@link ReportAdminController}) through HTTP. */
class ReportAdminTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");

    private Student ada;

    @BeforeEach
    void setUp() {
        setNow("2026-11-25T12:00");
        createAdmin("chris");
        ada = createStudent("1001", "Ada", "Lovelace");
        entries.save(TimeEntry.manual(ada, newYork("2026-11-16T15:00"), newYork("2026-11-16T18:30")));
    }

    private String body(MvcResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    @Test
    void reportPagesRender() throws Exception {
        mvc.perform(get("/admin/reports").with(CHRIS)).andExpect(status().isOk());
        mvc.perform(get("/admin/reports/team").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Lovelace, Ada")))
                .andExpect(content().string(containsString("3h 30m")));
        mvc.perform(get("/admin/reports/daily").param("preset", "LAST_MONTH").with(CHRIS)).andExpect(status().isOk());
        mvc.perform(get("/admin/reports/roster").param("show", "ALL").with(CHRIS)).andExpect(status().isOk());
    }

    @Test
    void teamTimeCsv() throws Exception {
        MvcResult result = mvc.perform(get("/admin/reports/team.csv")
                        .param("from", "2026-11-16").param("to", "2026-11-20").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", startsWith("text/csv")))
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"soarin-team-time-2026-11-16-to-2026-11-20.csv\""))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn();

        String csv = body(result);
        org.assertj.core.api.Assertions.assertThat(csv)
                .startsWith("﻿last_name,first_name,student_number,years_of_service,grade_level,status,hours,")
                .contains("Lovelace,Ada,1001,,,active,3.50,1,1,0,2026-11-16 15:00");
    }

    @Test
    void namesThatLookLikeFormulasAreNeutralizedInDownloads() throws Exception {
        createStudent("1002", "=HYPERLINK(\"http://evil\")", "Mallory");

        MvcResult result = mvc.perform(get("/admin/reports/roster.csv").with(CHRIS)).andExpect(status().isOk()).andReturn();

        org.assertj.core.api.Assertions.assertThat(body(result))
                .contains("'=HYPERLINK")
                .doesNotContain(",=HYPERLINK");
    }

    @Test
    void rosterCsvMatchesTheImportFormat() throws Exception {
        MvcResult result = mvc.perform(get("/admin/reports/roster.csv").with(CHRIS))
                .andExpect(header().string("Content-Disposition", containsString("soarin-roster-active-2026-11-25.csv")))
                .andReturn();
        org.assertj.core.api.Assertions.assertThat(body(result))
                .startsWith("﻿student_number,first_name,last_name,years_of_service,grade_level,status\r\n1001,Ada,Lovelace,,,active");
    }

    @Test
    void dailyCsv() throws Exception {
        MvcResult result = mvc.perform(get("/admin/reports/daily.csv")
                        .param("from", "2026-11-16").param("to", "2026-11-17").with(CHRIS))
                .andExpect(status().isOk()).andReturn();
        org.assertj.core.api.Assertions.assertThat(body(result))
                .contains("2026-11-16,MON,1,3.50")
                .contains("2026-11-17,TUE,0,0.00");
    }

    @Test
    void individualCsvUsesTheInternalIdInTheFileName() throws Exception {
        MvcResult result = mvc.perform(get("/admin/students/" + ada.getId() + "/timesheet.csv")
                        .param("from", "2026-11-16").param("to", "2026-11-20").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        containsString("soarin-timesheet-student-" + ada.getId() + "-2026-11-16-to-2026-11-20.csv")))
                .andExpect(header().string("Content-Disposition", not(containsString("Lovelace"))))
                .andReturn();
        org.assertj.core.api.Assertions.assertThat(body(result))
                .contains("2026-11-16,2026-11-16 15:00,2026-11-16 18:30,3.50,corrected by admin,no");
    }

    @Test
    void badRangesShowAMessageOnPagesAndAre400ForDownloads() throws Exception {
        mvc.perform(get("/admin/reports/team").param("from", "2026-11-20").param("to", "2026-11-01").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("start date must be on or before")));
        mvc.perform(get("/admin/reports/team.csv").param("from", "2025-01-01").param("to", "2026-11-01").with(CHRIS))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unknownStudentIs404() throws Exception {
        mvc.perform(get("/admin/students/999999/timesheet.csv").with(CHRIS)).andExpect(status().isNotFound());
    }

    @Test
    void reportsAndDownloadsRequireSignIn() throws Exception {
        mvc.perform(get("/admin/reports/team")).andExpect(redirectedUrlPattern("**/admin/login"));
        mvc.perform(get("/admin/reports/team.csv")).andExpect(redirectedUrlPattern("**/admin/login"));
        mvc.perform(get("/admin/reports/roster.csv")).andExpect(redirectedUrlPattern("**/admin/login"));
        mvc.perform(get("/admin/students/" + ada.getId() + "/timesheet.csv")).andExpect(redirectedUrlPattern("**/admin/login"));
    }
}
