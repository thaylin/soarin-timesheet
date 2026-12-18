package org.soarin.timesheet.branding;

import java.time.Instant;
import java.util.Locale;

/**
 * A read-only snapshot of the team's branding, made by {@link BrandingService#current()} and used
 * by the page templates, the kiosk and {@code theme.css}.
 *
 * <p>It's a Java {@code record}: an immutable bundle of values with getters named after the
 * fields ({@code teamName()}, {@code teamNumber()} ...). Being plain values (not a JPA entity) it
 * can be used safely while a page is rendered, after the database transaction has ended.
 *
 * @param teamName         as typed by the admin, e.g. "Soarin" (use {@link #displayName()} to show it)
 * @param teamNumber       the FIRST team number, or {@code null}
 * @param bannerBackground banner background colour, {@code #rrggbb}
 * @param bannerText       banner text colour, {@code #rrggbb}
 * @param accent           buttons and links, {@code #rrggbb}
 * @param logoUploadedAt   when the logo was uploaded, or {@code null} if there is no logo
 */
public record Branding(String teamName, Integer teamNumber, String bannerBackground, String bannerText,
                       String accent, Instant logoUploadedAt) {

    /**
     * The team name in capitals, e.g. "SOARIN" (issue #35: always shown in caps). Done here rather
     * than with CSS {@code text-transform} because it's also used in places CSS can't reach, such
     * as the browser tab title. {@code Locale.ROOT} makes the result the same on every computer
     * (in a Turkish locale, plain {@code toUpperCase()} turns "i" into "İ").
     */
    public String displayName() {
        return teamName.toUpperCase(Locale.ROOT);
    }

    /**
     * The banner text: "SOARIN · Team 1234", or just "SOARIN" when no number is set. Built from the
     * two separate settings so they're never typed as one combined text.
     */
    public String banner() {
        return teamNumber == null ? displayName() : displayName() + " · Team " + teamNumber;
    }

    /** True if a logo has been uploaded. */
    public boolean hasLogo() {
        return logoUploadedAt != null;
    }

    /**
     * Changes whenever a new logo is uploaded. Added to the logo URL ({@code ?v=...}) so browsers
     * fetch the new picture instead of showing a remembered old one.
     */
    public String logoVersion() {
        return logoUploadedAt == null ? "0" : Long.toString(logoUploadedAt.toEpochMilli());
    }

    /**
     * Changes whenever the colours change (it's just the three codes without the "#"). Added to the
     * {@code theme.css} URL so the kiosk can tell the colours changed and reload the stylesheet.
     */
    public String themeVersion() {
        return (bannerBackground + bannerText + accent).replace("#", "");
    }
}
