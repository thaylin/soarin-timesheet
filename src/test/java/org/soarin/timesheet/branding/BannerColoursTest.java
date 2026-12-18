package org.soarin.timesheet.branding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Unit tests for {@link BannerColours} and the small parsing helpers of {@link BrandingService}:
 * only plain colour codes get through, contrast is calculated the WCAG way, and team numbers are
 * read sensibly. No Spring or database needed.
 */
class BannerColoursTest {

    @Test
    void colourCodesAreTidiedUp() {
        assertThat(BannerColours.normalise("#1F5FAE", "Accent")).isEqualTo("#1f5fae");
        assertThat(BannerColours.normalise("  #00ff00 ", "Accent")).isEqualTo("#00ff00");
    }

    /**
     * The colours end up in a stylesheet on every page, so anything that isn't exactly "#" + six hex
     * digits must be refused - especially attempts to sneak extra CSS in.
     */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"red", "#fff", "#12345", "#1234567", "#12345g", "1f5fae", "rgb(0,0,0)",
            "#000000;}body{display:none", "#000000 x", "#00000\u0000", "url(https://example.org/x.png)"})
    void anythingButASixDigitColourCodeIsRefused(String value) {
        assertThatThrownBy(() -> BannerColours.normalise(value, "Banner text"))
                .isInstanceOf(BrandingException.class)
                .hasMessageContaining("Banner text must be a colour code");
    }

    @Test
    void contrastFollowsTheWcagFormula() {
        assertThat(BannerColours.contrast("#000000", "#ffffff")).isCloseTo(21.0, within(0.01));
        assertThat(BannerColours.contrast("#ffffff", "#000000")).isCloseTo(21.0, within(0.01));
        assertThat(BannerColours.contrast("#777777", "#777777")).isCloseTo(1.0, within(0.001));
        // A well-known reference value: #767676 on white is just above 4.5:1.
        assertThat(BannerColours.contrast("#767676", "#ffffff")).isCloseTo(4.54, within(0.01));
    }

    @Test
    void theDefaultColoursPassTheirOwnChecks() {
        assertThat(BannerColours.contrast(BannerColours.DEFAULT_BACKGROUND, BannerColours.DEFAULT_TEXT))
                .isGreaterThanOrEqualTo(BannerColours.MIN_CONTRAST);
        assertThat(BannerColours.contrast(BannerColours.DEFAULT_ACCENT, "#ffffff"))
                .isGreaterThanOrEqualTo(BannerColours.MIN_CONTRAST);
    }

    @Test
    void everyPresetIsAValidColourCode() {
        assertThat(BannerColours.PRESETS).isNotEmpty();
        BannerColours.PRESETS.forEach(p ->
                assertThat(BannerColours.normalise(p.hex(), p.name())).isEqualTo(p.hex()));
    }

    @Test
    void darkerShadeIsEightyPercent() {
        assertThat(BannerColours.darker("#ffffff")).isEqualTo("#cccccc");
        assertThat(BannerColours.darker("#000000")).isEqualTo("#000000");
        assertThat(BannerColours.darker("#1f5fae")).isEqualTo("#194c8b");
    }

    @Test
    void themeCssContainsOnlyTheColourVariables() {
        Branding b = new Branding("Soarin", null, "#0b2545", "#ffffff", "#b3121b", null);
        assertThat(BrandingService.themeCss(b))
                .contains("--banner-bg: #0b2545;")
                .contains("--banner-text: #ffffff;")
                .contains("--accent: #b3121b;")
                .contains("--accent-dark: #8f0e16;");
    }

    // ---- team name / number display (Branding) and parsing (BrandingService) ----------------

    @Test
    void bannerIsTheNameInCapitalsPlusTheNumber() {
        assertThat(new Branding("Soarin", 1234, "#000000", "#ffffff", "#1f5fae", null).banner())
                .isEqualTo("SOARIN · Team 1234");
        assertThat(new Branding("Robo Hawks", null, "#000000", "#ffffff", "#1f5fae", null).banner())
                .isEqualTo("ROBO HAWKS");
        // Locale.ROOT: an "i" is always capitalised as a plain "I", whatever the server's language.
        assertThat(new Branding("iron", null, "#000000", "#ffffff", "#1f5fae", null).displayName())
                .isEqualTo("IRON");
    }

    @Test
    void teamNumbersAreReadSensibly() {
        assertThat(BrandingService.parseTeamNumber("1234")).isEqualTo(1234);
        assertThat(BrandingService.parseTeamNumber(" #1234 ")).isEqualTo(1234);
        assertThat(BrandingService.parseTeamNumber("99999")).isEqualTo(99999);
        assertThat(BrandingService.parseTeamNumber("")).isNull();
        assertThat(BrandingService.parseTeamNumber("   ")).isNull();
        assertThat(BrandingService.parseTeamNumber(null)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "00", "-5", "+12", "12.5", "100000", "12a", "team 12", "1 234"})
    void badTeamNumbersAreRefused(String value) {
        assertThatThrownBy(() -> BrandingService.parseTeamNumber(value))
                .isInstanceOf(BrandingException.class)
                .hasMessageContaining("whole number between 1 and 99999");
    }
}
