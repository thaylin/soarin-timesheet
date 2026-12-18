package org.soarin.timesheet.branding;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Colour rules for the banner (issue #45): which colour codes are allowed, and whether two
 * colours are readable together.
 *
 * <h2>Why so strict?</h2>
 * The chosen colours are written into {@code /branding/theme.css}, a stylesheet loaded by
 * <b>every</b> page - including the public kiosk. If an admin could type any text there, they (or
 * someone with a stolen admin password) could inject styling or content into every screen. So the
 * only thing ever accepted is a plain colour code: {@code #} followed by exactly six hex digits.
 * Anything else is refused before it gets near the database (which double-checks with a CHECK
 * constraint, see {@code V12__team_branding.sql}).
 *
 * <h2>Contrast</h2>
 * Text must stay readable. We use the WCAG 2 "contrast ratio" (the web accessibility standard):
 * 1:1 is identical colours, 21:1 is black on white, and {@value #MIN_CONTRAST}:1 is the minimum for
 * normal text. Combinations below that are refused with an explanation.
 *
 * <p>Only static methods (no state), hence {@code final} with a private constructor.
 */
public final class BannerColours {

    /** Minimum WCAG contrast ratio we accept for text (WCAG "AA" level for normal text). */
    public static final double MIN_CONTRAST = 4.5;

    /** The original look of the app: dark slate banner, white text, blue accent. */
    public static final String DEFAULT_BACKGROUND = "#17202b";
    public static final String DEFAULT_TEXT = "#ffffff";
    public static final String DEFAULT_ACCENT = "#1f5fae";

    /** {@code #} and six hex digits, either case. Nothing else - no names, no {@code rgb()}, no spaces. */
    private static final Pattern HEX = Pattern.compile("^#[0-9a-fA-F]{6}$");

    /**
     * A suggested colour shown on the Settings page.
     *
     * @param name  what the admin sees, e.g. "Navy"
     * @param hex   the colour code, {@code #rrggbb}
     */
    public record Preset(String name, String hex) {
    }

    /**
     * Common team colours, offered as suggestions in the colour pickers (an HTML {@code <datalist>}).
     * Admins can still pick any other colour - it's validated the same way.
     */
    public static final List<Preset> PRESETS = List.of(
            new Preset("Slate (default banner)", DEFAULT_BACKGROUND),
            new Preset("Black", "#000000"),
            new Preset("White", "#ffffff"),
            new Preset("Navy", "#0b2545"),
            new Preset("Royal blue", "#1f5fae"),
            new Preset("Sky blue", "#4ea1ff"),
            new Preset("Red", "#b3121b"),
            new Preset("Maroon", "#6d1a26"),
            new Preset("Green", "#1b7f3b"),
            new Preset("Forest green", "#14532d"),
            new Preset("Purple", "#5b2a86"),
            new Preset("Orange", "#e66a00"),
            new Preset("Gold", "#f2b705"),
            new Preset("Silver", "#c0c6cc"),
            new Preset("Charcoal", "#333a40"));

    private BannerColours() {
    }

    /**
     * Checks and tidies a colour code: trims spaces and lower-cases it ({@code "#1F5FAE "} becomes
     * {@code "#1f5fae"}).
     *
     * @param value what the admin sent
     * @param label the field's name for the error message, e.g. "Banner background"
     * @throws BrandingException if it isn't exactly {@code #} plus six hex digits
     */
    public static String normalise(String value, String label) {
        String trimmed = value == null ? "" : value.strip();
        if (!HEX.matcher(trimmed).matches()) {
            throw new BrandingException(label + " must be a colour code like #1f5fae.");
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    /**
     * The WCAG contrast ratio between two colours, from 1.0 (same colour) to 21.0 (black/white).
     * Both must already be valid {@code #rrggbb} codes.
     */
    public static double contrast(String hexA, String hexB) {
        double a = luminance(hexA);
        double b = luminance(hexB);
        double lighter = Math.max(a, b);
        double darker = Math.min(a, b);
        // The +0.05 is part of the WCAG formula (it accounts for screen glare).
        return (lighter + 0.05) / (darker + 0.05);
    }

    /**
     * A darker shade of a colour (each channel × 0.8), used for button hover/borders. Computed so
     * admins only have to choose one accent colour.
     */
    public static String darker(String hex) {
        int rgb = Integer.parseInt(hex.substring(1), 16);
        int r = (int) Math.round(((rgb >> 16) & 0xFF) * 0.8);
        int g = (int) Math.round(((rgb >> 8) & 0xFF) * 0.8);
        int b = (int) Math.round((rgb & 0xFF) * 0.8);
        return String.format(Locale.ROOT, "#%02x%02x%02x", r, g, b);
    }

    /**
     * "Relative luminance" from WCAG 2: how bright a colour looks to the human eye, 0 (black) to 1
     * (white). Green looks much brighter than blue, hence the different weights.
     */
    static double luminance(String hex) {
        int rgb = Integer.parseInt(hex.substring(1), 16);
        return 0.2126 * channel((rgb >> 16) & 0xFF)
                + 0.7152 * channel((rgb >> 8) & 0xFF)
                + 0.0722 * channel(rgb & 0xFF);
    }

    /** Undoes the screen's gamma curve for one colour channel (0-255), as the WCAG formula says. */
    private static double channel(int value) {
        double c = value / 255.0;
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }
}
