package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.branding.Branding;
import org.soarin.timesheet.branding.BrandingService;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Team branding through the admin Settings page (issues #35, #44, #45): team name and FIRST number,
 * banner colours and logo - and that the kiosk and the admin top bar pick them up. The detailed
 * colour and image rules are unit-tested in {@code branding.BannerColoursTest} and
 * {@code branding.TeamLogoProcessingTest}; this class checks the pages, the public URLs and who may
 * change what.
 */
class BrandingSettingsAdminTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private BrandingService branding;

    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");
    private static final RequestPostProcessor MONA = user("mona").roles("MENTOR");

    @BeforeEach
    void setUp() {
        createAdmin("chris");
        createMentor("mona");
    }

    /** A logo with a transparent background and a red square in the middle. */
    private static byte[] transparentPng(int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(width / 4, height / 4, width / 2, height / 2);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private void saveTeam(String name, String number) throws Exception {
        mvc.perform(post("/admin/settings/team").with(CHRIS).with(csrf())
                .param("teamName", name).param("teamNumber", number));
    }

    // ---- team name and number (#35) ---------------------------------------------------------

    @Test
    void byDefaultTheBannerSaysSoarinInCapitals() throws Exception {
        mvc.perform(get("/admin").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<title>Dashboard · SOARIN Admin</title>")))
                .andExpect(content().string(containsString(">SOARIN</span>")))
                // The colour stylesheet is loaded on every admin page.
                .andExpect(content().string(containsString("/branding/theme.css?v=")))
                .andExpect(content().string(not(containsString("brand-logo"))));
    }

    @Test
    void savingTheNameAndNumberUpdatesTheBannerAndTitles() throws Exception {
        mvc.perform(post("/admin/settings/team").with(CHRIS).with(csrf())
                        .param("teamName", "  Robo Hawks ").param("teamNumber", "#4321"))
                .andExpect(redirectedUrl("/admin/settings"))
                .andExpect(flash().attribute("message", "Team name and number saved."));

        Branding saved = branding.current();
        assertThat(saved.teamName()).isEqualTo("Robo Hawks"); // stored as typed (trimmed)
        assertThat(saved.teamNumber()).isEqualTo(4321);

        // Admin top bar and tab title: built from the two fields, name in capitals.
        mvc.perform(get("/admin/students").with(CHRIS))
                .andExpect(content().string(containsString("ROBO HAWKS · Team 4321")))
                .andExpect(content().string(containsString("<title>Students · ROBO HAWKS Admin</title>")));
        // The kiosk's banner data.
        mvc.perform(get("/branding/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teamName").value("ROBO HAWKS"))
                .andExpect(jsonPath("$.teamNumber").value(4321))
                .andExpect(jsonPath("$.banner").value("ROBO HAWKS · Team 4321"))
                .andExpect(jsonPath("$.logoUrl").value(nullValue()));

        // Emptying the number shows the name only.
        saveTeam("Robo Hawks", "");
        mvc.perform(get("/branding/info")).andExpect(jsonPath("$.banner").value("ROBO HAWKS"));
        assertThat(branding.current().teamNumber()).isNull();
    }

    @Test
    void badNamesAndNumbersAreRefusedAndNothingChanges() throws Exception {
        saveTeam("Soarin", "1234");

        mvc.perform(post("/admin/settings/team").with(CHRIS).with(csrf()).param("teamName", "   ").param("teamNumber", "1"))
                .andExpect(redirectedUrl("/admin/settings"))
                .andExpect(flash().attribute("error", "Please enter the team name."));
        mvc.perform(post("/admin/settings/team").with(CHRIS).with(csrf())
                        .param("teamName", "x".repeat(31)).param("teamNumber", "1"))
                .andExpect(flash().attribute("error", containsString("at most 30 characters")));
        mvc.perform(post("/admin/settings/team").with(CHRIS).with(csrf())
                        .param("teamName", "Line\nbreak").param("teamNumber", "1"))
                .andExpect(flash().attribute("error", containsString("line breaks")));
        mvc.perform(post("/admin/settings/team").with(CHRIS).with(csrf())
                        .param("teamName", "Soarin").param("teamNumber", "lots"))
                .andExpect(flash().attribute("error", containsString("whole number")));

        Branding unchanged = branding.current();
        assertThat(unchanged.teamName()).isEqualTo("Soarin");
        assertThat(unchanged.teamNumber()).isEqualTo(1234);
    }

    @Test
    void theTeamNameIsShownAsTextNeverAsHtml() throws Exception {
        saveTeam("<b>Bold</b>", "");
        mvc.perform(get("/admin").with(CHRIS))
                .andExpect(content().string(containsString("&lt;B&gt;BOLD&lt;/B&gt;")))
                .andExpect(content().string(not(containsString("<B>BOLD</B>"))));
    }

    @Test
    void theLoginPageShowsTheTeamToo() throws Exception {
        saveTeam("Robo Hawks", "4321");
        mvc.perform(get("/admin/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("ROBO HAWKS · Team 4321")))
                .andExpect(content().string(containsString("Sign in · ROBO HAWKS Admin")));
    }

    // ---- banner colours (#45) ---------------------------------------------------------------

    @Test
    void savedColoursAreServedInThemeCss() throws Exception {
        mvc.perform(get("/branding/theme.css"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/css"))
                .andExpect(content().string(containsString("--banner-bg: #17202b;")));

        mvc.perform(post("/admin/settings/colours").with(CHRIS).with(csrf())
                        .param("bannerBackground", "#0B2545").param("bannerText", "#FFFFFF").param("accent", "#b3121b"))
                .andExpect(redirectedUrl("/admin/settings"))
                .andExpect(flash().attribute("message", "Banner colours saved."));

        mvc.perform(get("/branding/theme.css"))
                .andExpect(content().string(containsString("--banner-bg: #0b2545;")))
                .andExpect(content().string(containsString("--banner-text: #ffffff;")))
                .andExpect(content().string(containsString("--accent: #b3121b;")));
        // The stylesheet URL changes with the colours, so the kiosk notices and reloads it.
        mvc.perform(get("/branding/info")).andExpect(jsonPath("$.themeUrl").value("branding/theme.css?v=0b2545ffffffb3121b"));
        mvc.perform(get("/admin").with(CHRIS))
                .andExpect(content().string(containsString("/branding/theme.css?v=0b2545ffffffb3121b")));

        mvc.perform(post("/admin/settings/colours/reset").with(CHRIS).with(csrf()))
                .andExpect(redirectedUrl("/admin/settings"));
        mvc.perform(get("/branding/theme.css")).andExpect(content().string(containsString("--banner-bg: #17202b;")));
    }

    @Test
    void unreadableOrInvalidColoursAreRefused() throws Exception {
        // Light grey text on white: contrast about 1.4:1.
        mvc.perform(post("/admin/settings/colours").with(CHRIS).with(csrf())
                        .param("bannerBackground", "#ffffff").param("bannerText", "#dddddd").param("accent", "#1f5fae"))
                .andExpect(flash().attribute("error", containsString("hard to read")));
        // Yellow accent: white button text on it would be unreadable.
        mvc.perform(post("/admin/settings/colours").with(CHRIS).with(csrf())
                        .param("bannerBackground", "#000000").param("bannerText", "#ffffff").param("accent", "#ffff00"))
                .andExpect(flash().attribute("error", containsString("accent colour is too light")));
        // Trying to sneak extra CSS into theme.css.
        mvc.perform(post("/admin/settings/colours").with(CHRIS).with(csrf())
                        .param("bannerBackground", "#000000;} body { display: none").param("bannerText", "#ffffff")
                        .param("accent", "#1f5fae"))
                .andExpect(flash().attribute("error", containsString("must be a colour code")));

        mvc.perform(get("/branding/theme.css"))
                .andExpect(content().string(containsString("--banner-bg: #17202b;")))
                .andExpect(content().string(not(containsString("display"))));
    }

    // ---- logo (#44) -------------------------------------------------------------------------

    @Test
    void uploadedLogoIsShrunkKeepsTransparencyAndIsShownEverywhere() throws Exception {
        MockMultipartFile file = new MockMultipartFile("logo", "logo.png", "image/png", transparentPng(500, 500));
        mvc.perform(multipart("/admin/settings/logo").file(file).with(CHRIS).with(csrf()))
                .andExpect(redirectedUrl("/admin/settings"))
                .andExpect(flash().attribute("message", "Logo saved."));

        // Public (the kiosk shows it): no sign-in needed.
        byte[] served = mvc.perform(get("/branding/logo.png"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andReturn().getResponse().getContentAsByteArray();
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(served));
        assertThat(image.getWidth()).isEqualTo(80);
        assertThat(image.getHeight()).isEqualTo(80);
        assertThat((image.getRGB(1, 1) >>> 24) & 0xFF).as("transparent corner").isZero();

        mvc.perform(get("/admin").with(CHRIS))
                .andExpect(content().string(containsString("class=\"brand-logo\"")))
                .andExpect(content().string(containsString("/branding/logo.png?v=")));
        mvc.perform(get("/branding/info")).andExpect(jsonPath("$.logoUrl", startsWith("branding/logo.png?v=")));
        mvc.perform(get("/admin/settings").with(CHRIS))
                .andExpect(content().string(containsString("Replace logo")))
                .andExpect(content().string(containsString("Remove logo")));

        mvc.perform(post("/admin/settings/logo/delete").with(CHRIS).with(csrf()))
                .andExpect(redirectedUrl("/admin/settings"))
                .andExpect(flash().attribute("message", "Logo removed."));
        mvc.perform(get("/branding/logo.png")).andExpect(status().isNotFound());
        mvc.perform(get("/branding/info")).andExpect(jsonPath("$.logoUrl").value(nullValue()));
        mvc.perform(get("/admin").with(CHRIS)).andExpect(content().string(not(containsString("brand-logo"))));
    }

    @Test
    void uploadingAgainReplacesTheLogo() throws Exception {
        mvc.perform(multipart("/admin/settings/logo")
                .file(new MockMultipartFile("logo", "a.png", "image/png", transparentPng(100, 100))).with(CHRIS).with(csrf()));
        mvc.perform(multipart("/admin/settings/logo")
                .file(new MockMultipartFile("logo", "b.png", "image/png", transparentPng(400, 200))).with(CHRIS).with(csrf()));

        BufferedImage image = ImageIO.read(new ByteArrayInputStream(branding.logo().orElseThrow().getContent()));
        assertThat(image.getWidth()).isEqualTo(80);
        assertThat(image.getHeight()).isEqualTo(40);
    }

    @Test
    void aFileThatIsNotALogoIsRefused() throws Exception {
        MockMultipartFile text = new MockMultipartFile("logo", "logo.svg", "image/svg+xml",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"></svg>".getBytes(StandardCharsets.UTF_8));
        mvc.perform(multipart("/admin/settings/logo").file(text).with(CHRIS).with(csrf()))
                .andExpect(redirectedUrl("/admin/settings"))
                .andExpect(flash().attribute("error", containsString("isn't a JPEG or PNG logo")));
        assertThat(branding.logo()).isEmpty();
    }

    // ---- who may do what ----------------------------------------------------------------------

    @Test
    void onlyAdminsCanChangeBranding() throws Exception {
        MockMultipartFile file = new MockMultipartFile("logo", "logo.png", "image/png", transparentPng(50, 50));

        // Mentors are read-only.
        mvc.perform(post("/admin/settings/team").with(MONA).with(csrf()).param("teamName", "Hacked"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/settings/colours").with(MONA).with(csrf())
                        .param("bannerBackground", "#000000").param("bannerText", "#ffffff").param("accent", "#1f5fae"))
                .andExpect(status().isForbidden());
        mvc.perform(multipart("/admin/settings/logo").file(file).with(MONA).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/settings/logo/delete").with(MONA).with(csrf())).andExpect(status().isForbidden());

        // Not signed in: sent to the login page.
        mvc.perform(post("/admin/settings/team").with(csrf()).param("teamName", "Hacked"))
                .andExpect(redirectedUrlPattern("**/admin/login"));

        // Without the CSRF token, even an admin is refused.
        mvc.perform(post("/admin/settings/team").with(CHRIS).param("teamName", "Hacked"))
                .andExpect(status().isForbidden());

        // The public branding URLs are read-only - even for an admin (deny by default).
        mvc.perform(post("/branding/info").with(CHRIS).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/branding/logo.png").with(CHRIS).with(csrf())).andExpect(status().isForbidden());

        assertThat(branding.current().teamName()).isEqualTo("Soarin");
        assertThat(branding.logo()).isEmpty();
    }

    @Test
    void theKioskBannerFilesArePublic() throws Exception {
        mvc.perform(get("/")).andExpect(status().isOk());
        mvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"banner\"")))
                .andExpect(content().string(containsString("kiosk-banner.js")))
                .andExpect(content().string(containsString("branding/theme.css")));
        mvc.perform(get("/kiosk-banner.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("branding/info")));
        mvc.perform(get("/branding/info")).andExpect(status().isOk()).andExpect(jsonPath("$.banner").value("SOARIN"));
        mvc.perform(get("/branding/theme.css")).andExpect(status().isOk());
    }

    @Test
    void mentorsSeeTheBrandedTopBarButNotTheSettingsPage() throws Exception {
        saveTeam("Robo Hawks", "");
        mvc.perform(get("/admin").with(MONA))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("ROBO HAWKS")));
        mvc.perform(get("/admin/settings").with(MONA)).andExpect(status().isForbidden());
    }
}
