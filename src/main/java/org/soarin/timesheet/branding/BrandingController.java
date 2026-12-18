package org.soarin.timesheet.branding;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * The public branding URLs. Reachable <b>without signing in</b> (see {@code SecurityConfig}), because
 * the kiosk and the admin login page need them. Nothing here is private: it's the team name,
 * number, colours and logo that are on screen anyway. They are GET-only; changes go through the
 * admin Settings page.
 *
 * <table>
 *   <caption>URLs</caption>
 *   <tr><td>GET /branding/theme.css</td><td>the banner colours as CSS variables ({@link BrandingService#themeCss})</td></tr>
 *   <tr><td>GET /branding/logo.png</td><td>the team logo (small PNG), or 404 if none</td></tr>
 *   <tr><td>GET /branding/info</td><td>JSON for the kiosk page ({@link BrandingInfo})</td></tr>
 * </table>
 *
 * <p>Spring Security adds {@code Cache-Control: no-store} to every response, so browsers always
 * fetch the current version - a change in Settings shows up on the next page load.
 *
 * <p>({@code @RestController}: return values are sent as the response body - records become JSON,
 * strings are sent as-is - instead of being treated as template names.)
 */
@RestController
public class BrandingController {

    private final BrandingService branding;

    public BrandingController(BrandingService branding) {
        this.branding = branding;
    }

    /**
     * What the kiosk page needs to draw its banner. URLs are relative (no leading "/") so they work
     * however the app is reached, like the kiosk's other requests.
     *
     * @param teamName   in capitals, e.g. "SOARIN"
     * @param teamNumber the FIRST team number, or {@code null}
     * @param banner     the full banner text, e.g. "SOARIN · Team 1234"
     * @param logoUrl    where to load the logo from (changes when a new one is uploaded), or {@code null}
     * @param themeUrl   the stylesheet URL (changes when the colours change)
     */
    public record BrandingInfo(String teamName, Integer teamNumber, String banner, String logoUrl, String themeUrl) {
    }

    @GetMapping(value = "/branding/theme.css", produces = "text/css")
    public String themeCss() {
        return BrandingService.themeCss(branding.current());
    }

    @GetMapping("/branding/logo.png")
    public ResponseEntity<byte[]> logo() {
        TeamLogo logo = branding.logo().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(logo.getContent());
    }

    @GetMapping(value = "/branding/info", produces = MediaType.APPLICATION_JSON_VALUE)
    public BrandingInfo info() {
        Branding b = branding.current();
        return new BrandingInfo(b.displayName(), b.teamNumber(), b.banner(),
                b.hasLogo() ? "branding/logo.png?v=" + b.logoVersion() : null,
                "branding/theme.css?v=" + b.themeVersion());
    }
}
