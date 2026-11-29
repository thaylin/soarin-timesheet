package org.soarin.timesheet.kiosk;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.notices.NoticeService;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The kiosk notice in the scan response ({@code "notice"}): only on a real sign-in, never on
 * sign-out, a repeat scan or an unknown ID.
 */
class KioskNoticeTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private NoticeService notices;

    private Student ada;

    @BeforeEach
    void setUp() {
        setNow("2026-03-10T15:00");
        ada = createStudent("1001", "Ada", "Lovelace");
    }

    private ResultActions scan(String id) throws Exception {
        return mvc.perform(post("/api/kiosk/scan").contentType(MediaType.APPLICATION_JSON)
                .content("{\"studentId\":\"" + id + "\"}"));
    }

    @Test
    void noNoticeByDefault() throws Exception {
        scan("1001").andExpect(jsonPath("$.status").value("SIGNED_IN"))
                .andExpect(jsonPath("$.notice").value(nullValue()));
    }

    @Test
    void shownOnSignInOnly() throws Exception {
        notices.set(ada.getId(), "Please see Mr. Lee before starting", false, null, "chris");

        scan("1001").andExpect(jsonPath("$.status").value("SIGNED_IN"))
                .andExpect(jsonPath("$.notice").value("Please see Mr. Lee before starting"));

        // A repeat scan within 60 seconds: no notice.
        clock.advance(Duration.ofSeconds(10));
        scan("1001").andExpect(jsonPath("$.status").value("ALREADY_SIGNED_IN"))
                .andExpect(jsonPath("$.notice").value(nullValue()));

        // Signing out: no notice.
        clock.advance(Duration.ofHours(2));
        scan("1001").andExpect(jsonPath("$.status").value("SIGNED_OUT"))
                .andExpect(jsonPath("$.notice").value(nullValue()));

        // Next sign-in: shown again (it's "until removed").
        clock.advance(Duration.ofHours(1));
        scan("1001").andExpect(jsonPath("$.status").value("SIGNED_IN"))
                .andExpect(jsonPath("$.notice").value("Please see Mr. Lee before starting"));
    }

    @Test
    void showOnceIsShownAtTheNextSignInOnly() throws Exception {
        notices.set(ada.getId(), "Welcome back!", true, null, "chris");

        scan("1001").andExpect(jsonPath("$.notice").value("Welcome back!"));
        clock.advance(Duration.ofHours(1));
        scan("1001").andExpect(jsonPath("$.status").value("SIGNED_OUT"));
        clock.advance(Duration.ofHours(1));
        scan("1001").andExpect(jsonPath("$.status").value("SIGNED_IN"))
                .andExpect(jsonPath("$.notice").value(nullValue()));
    }

    @Test
    void unknownIdsNeverGetANotice() throws Exception {
        scan("9999").andExpect(jsonPath("$.status").value("UNKNOWN_ID"))
                .andExpect(jsonPath("$.notice").value(nullValue()));
    }

    @Test
    void theNoticeIsPlainTextInTheJson() throws Exception {
        // kiosk.js shows it with textContent, so markup is displayed, never run.
        notices.set(ada.getId(), "<b>Hi</b> & welcome", false, null, "chris");
        scan("1001").andExpect(jsonPath("$.notice").value("<b>Hi</b> & welcome"));
    }
}
