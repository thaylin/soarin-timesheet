package org.soarin.timesheet.kiosk;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.season.SeasonService;
import org.soarin.timesheet.season.SeasonType;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.soarin.timesheet.timelog.TimeEntry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** The optional season-progress line in the kiosk's scan response. Off unless an admin turns it on. */
class KioskSeasonProgressTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private SeasonService season;

    private Student ada;

    @BeforeEach
    void setUp() {
        createSeason("2026 Build Season", SeasonType.COMPETITION, "2026-01-01", "2026-03-31", 1, 60);
        setNow("2026-01-15T15:00");
        ada = createStudent("1001", "Ada", "Lovelace", 1);
        putInGroups(ada, createGroup("Build"));
        entries.save(TimeEntry.manual(ada, newYork("2026-01-10T15:00"), newYork("2026-01-10T19:00")));
    }

    private org.springframework.test.web.servlet.ResultActions scan() throws Exception {
        return mvc.perform(post("/api/kiosk/scan").contentType(MediaType.APPLICATION_JSON).content("{\"studentId\":\"1001\"}"));
    }

    @Test
    void noSeasonLineByDefault() throws Exception {
        scan().andExpect(jsonPath("$.status").value("SIGNED_IN"))
                .andExpect(jsonPath("$.season").value(nullValue()));
    }

    @Test
    void seasonLineWhenTurnedOn() throws Exception {
        season.setKioskShowsSeasonProgress(true, "chris");

        scan().andExpect(jsonPath("$.season.name").value("2026 Build Season"))
                .andExpect(jsonPath("$.season.done").value("4h 00m"))
                .andExpect(jsonPath("$.season.required").value("60h 00m"))
                .andExpect(jsonPath("$.season.remaining").value("56h 00m"))
                .andExpect(jsonPath("$.season.met").value(false));
    }

    /** Issue #48: "Not set" years of service means no line at the kiosk (that's for admins to fix). */
    @Test
    void noSeasonLineWhenYearsOfServiceIsNotSet() throws Exception {
        season.setKioskShowsSeasonProgress(true, "chris");
        Student nell = createStudent("1002", "Nell", "Example", null);
        mvc.perform(post("/api/kiosk/scan").contentType(MediaType.APPLICATION_JSON).content("{\"studentId\":\"1002\"}"))
                .andExpect(jsonPath("$.status").value("SIGNED_IN"))
                .andExpect(jsonPath("$.season").value(nullValue()));
    }

    @Test
    void unknownIdsNeverGetASeasonLine() throws Exception {
        season.setKioskShowsSeasonProgress(true, "chris");
        mvc.perform(post("/api/kiosk/scan").contentType(MediaType.APPLICATION_JSON).content("{\"studentId\":\"9999\"}"))
                .andExpect(jsonPath("$.status").value("UNKNOWN_ID"))
                .andExpect(jsonPath("$.season").value(nullValue()));
    }
}
