package org.soarin.timesheet.kiosk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Protections on the public kiosk API: guessing IDs/names is throttled ({@link KioskThrottle}) and
 * oversized requests are refused ({@link KioskRequestSizeFilter}).
 */
class KioskAbuseTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        createStudent("1001", "Ada", "Lovelace");
    }

    /** A scan from the computer at {@code ip}. */
    private ResultActions scan(String ip, String id) throws Exception {
        return mvc.perform(post("/api/kiosk/scan").contentType(MediaType.APPLICATION_JSON)
                .content("{\"studentId\":\"" + id + "\"}")
                .with(request -> {
                    request.setRemoteAddr(ip);
                    return request;
                }));
    }

    private void guess(String ip, int times) throws Exception {
        for (int i = 0; i < times; i++) {
            scan(ip, "9" + i).andExpect(jsonPath("$.status").value("UNKNOWN_ID"));
        }
    }

    // ---- guessing --------------------------------------------------------------------------------

    @Test
    void tooManyUnrecognizedScansPauseThatComputer() throws Exception {
        guess("192.168.1.20", KioskThrottle.MAX_UNKNOWN);

        // Now everything from that computer is refused - even a real badge, so a guesser can't
        // tell real IDs from fake ones by the answer.
        scan("192.168.1.20", "1001").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.status").value("ERROR"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("wait two minutes")));
        assertThat(entries.count()).isZero();

        // Other computers are unaffected.
        scan("192.168.1.30", "1001").andExpect(jsonPath("$.status").value("SIGNED_IN"));

        // After the pause it works again.
        clock.advance(KioskThrottle.PAUSE);
        clock.advance(Duration.ofMinutes(1)); // past the 60-second repeat-scan window too
        scan("192.168.1.20", "1001").andExpect(jsonPath("$.status").value("SIGNED_OUT"));
    }

    @Test
    void typedNamesCountAsGuessesToo() throws Exception {
        for (int i = 0; i < KioskThrottle.MAX_UNKNOWN; i++) {
            scan("192.168.1.20", "Nobody Number" + i).andExpect(jsonPath("$.status").value("UNKNOWN_NAME"));
        }
        scan("192.168.1.20", "Ada Lovelace").andExpect(status().isTooManyRequests());
    }

    @Test
    void realScansNeverCount() throws Exception {
        for (int i = 0; i < KioskThrottle.MAX_UNKNOWN * 2; i++) {
            scan("192.168.1.20", "1001");          // sign-ins, repeats and sign-outs
            clock.advance(Duration.ofSeconds(61));
        }
        scan("192.168.1.20", "1001").andExpect(status().isOk());
    }

    @Test
    void theCountStartsAgainAfterTheWindow() throws Exception {
        guess("192.168.1.20", KioskThrottle.MAX_UNKNOWN - 1);
        clock.advance(KioskThrottle.WINDOW);
        guess("192.168.1.20", KioskThrottle.MAX_UNKNOWN - 1);
        scan("192.168.1.20", "1001").andExpect(jsonPath("$.status").value("SIGNED_IN"));
    }

    // ---- oversized requests ----------------------------------------------------------------------

    @Test
    void oversizedRequestsAreRefusedBeforeBeingRead() throws Exception {
        String huge = "{\"studentId\":\"" + "1".repeat(KioskRequestSizeFilter.MAX_BYTES) + "\"}";
        mvc.perform(post("/api/kiosk/scan").contentType(MediaType.APPLICATION_JSON).content(huge))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.status").value("ERROR"));
        assertThat(entries.count()).isZero();
    }

    @Test
    void normalScansAreWellUnderTheLimit() throws Exception {
        scan("192.168.1.20", "1001").andExpect(jsonPath("$.status").value("SIGNED_IN"));
    }
}
