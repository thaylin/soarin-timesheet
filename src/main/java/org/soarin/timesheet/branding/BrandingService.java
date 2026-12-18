package org.soarin.timesheet.branding;

import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.soarin.timesheet.season.ShopSettings;
import org.soarin.timesheet.season.ShopSettingsRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The team's branding: name, FIRST team number, banner colours and logo (issues #35, #44, #45).
 * Edited on <b>Admin → Settings → Team and banner</b>; shown in the kiosk heading, the admin top bar
 * and browser tab titles.
 *
 * <h2>Where the values live</h2>
 * Name, number and colours are columns of the single {@link ShopSettings} row; the logo is the
 * single {@link TeamLogo} row. Both were added by {@code V12__team_branding.sql}.
 *
 * <h2>How pages get them</h2>
 * <ul>
 *   <li>Admin templates call {@code ${@brandingService.current()}} - in Thymeleaf, {@code @name}
 *       means "the Spring bean called name", and a {@code @Service} class's bean name is its class
 *       name with a lower-case first letter.</li>
 *   <li>The kiosk page is a static file, so its small script ({@code kiosk-banner.js}) fetches
 *       {@code /branding/info} instead (see {@code BrandingController}).</li>
 *   <li>Colours reach every page through the generated stylesheet {@code /branding/theme.css}
 *       ({@link #themeCss}), because the Content-Security-Policy forbids inline styles.</li>
 * </ul>
 * There's deliberately no cache: reading one row by its key is very quick, and it means a change
 * shows up on the very next page load with nothing to get out of date.
 */
@Service
public class BrandingService {

    private static final Logger log = LoggerFactory.getLogger(BrandingService.class);

    /** Longest team name we accept (matches the database column). */
    public static final int MAX_NAME_LENGTH = 30;

    /** Largest FIRST team number we accept (matches the database CHECK). */
    public static final int MAX_TEAM_NUMBER = 99_999;

    private final ShopSettingsRepository settingsRepository;
    private final TeamLogoRepository logos;
    private final Clock clock;

    /**
     * Spring calls this constructor and passes in ("injects") the repositories and the shared clock
     * - no {@code @Autowired} needed when a class has just one constructor.
     */
    public BrandingService(ShopSettingsRepository settingsRepository, TeamLogoRepository logos, Clock clock) {
        this.settingsRepository = settingsRepository;
        this.logos = logos;
        this.clock = clock;
    }

    // ---- reading ----------------------------------------------------------------------------

    /**
     * The branding right now, as a plain snapshot. {@code readOnly = true} tells Spring and the
     * database no changes are coming, which lets them skip some work.
     */
    @Transactional(readOnly = true)
    public Branding current() {
        ShopSettings s = settings();
        return new Branding(s.getTeamName(), s.getTeamNumber(), s.getBannerBackground(), s.getBannerText(),
                s.getAccentColour(), logos.findUploadedAt().orElse(null));
    }

    /** The stored logo (with its PNG bytes), if one was uploaded. */
    @Transactional(readOnly = true)
    public Optional<TeamLogo> logo() {
        return logos.findById(TeamLogo.ID);
    }

    // ---- team name and number (#35) ---------------------------------------------------------

    /**
     * Sets the team name and FIRST team number.
     *
     * @param name   required, at most {@value #MAX_NAME_LENGTH} characters, stored as typed (shown in capitals)
     * @param number optional; digits only, 1-{@value #MAX_TEAM_NUMBER}. Blank removes it. A leading "#"
     *               is allowed ("#1234"), since people often write team numbers that way.
     * @throws BrandingException if either value isn't acceptable
     */
    @Transactional
    public void updateTeam(String name, String number, String actorUsername) {
        String cleanName = name == null ? "" : name.strip();
        if (cleanName.isEmpty()) {
            throw new BrandingException("Please enter the team name.");
        }
        if (cleanName.length() > MAX_NAME_LENGTH) {
            throw new BrandingException("The team name can be at most " + MAX_NAME_LENGTH + " characters.");
        }
        // Control characters (tabs, line breaks, invisible codes) would make a mess of the banner.
        if (cleanName.chars().anyMatch(Character::isISOControl)) {
            throw new BrandingException("The team name can't contain tabs or line breaks.");
        }
        settings().setTeam(cleanName, parseTeamNumber(number));
        log.info("Admin '{}' set the team name/number", actorUsername);
    }

    /** Reads the team number field: blank means "none". */
    static Integer parseTeamNumber(String number) {
        String text = number == null ? "" : number.strip();
        if (text.startsWith("#")) {
            text = text.substring(1).strip();
        }
        if (text.isEmpty()) {
            return null;
        }
        // Only plain digits (Integer.parseInt would also accept "+12" or "-5"), and at most 5 of them
        // so a very long number can't overflow.
        if (!text.matches("[0-9]{1,5}")) {
            throw new BrandingException("The FIRST team number must be a whole number between 1 and "
                    + MAX_TEAM_NUMBER + " (or leave it empty).");
        }
        int value = Integer.parseInt(text);
        if (value < 1) {
            throw new BrandingException("The FIRST team number must be a whole number between 1 and "
                    + MAX_TEAM_NUMBER + " (or leave it empty).");
        }
        return value;
    }

    // ---- banner colours (#45) ---------------------------------------------------------------

    /**
     * Sets the three banner colours after checking each is a plain colour code and that text stays
     * readable (see {@link BannerColours}): banner text on the banner background, and white button
     * text on the accent colour (links in the accent colour on the light admin pages need the same).
     *
     * @throws BrandingException naming the problem, if anything is refused (nothing is saved then)
     */
    @Transactional
    public void updateColours(String background, String text, String accent, String actorUsername) {
        String bg = BannerColours.normalise(background, "Banner background");
        String fg = BannerColours.normalise(text, "Banner text");
        String ac = BannerColours.normalise(accent, "Accent colour");
        double bannerContrast = BannerColours.contrast(bg, fg);
        if (bannerContrast < BannerColours.MIN_CONTRAST) {
            throw new BrandingException(String.format(Locale.ROOT,
                    "The banner text would be hard to read on that background (contrast %.1f:1, needs at least %.1f:1). "
                            + "Pick a lighter text colour or a darker background (or the other way round).",
                    bannerContrast, BannerColours.MIN_CONTRAST));
        }
        double accentContrast = BannerColours.contrast(ac, "#ffffff");
        if (accentContrast < BannerColours.MIN_CONTRAST) {
            throw new BrandingException(String.format(Locale.ROOT,
                    "That accent colour is too light: white button text and links on the white admin pages "
                            + "would be hard to read (contrast %.1f:1, needs at least %.1f:1). Pick a darker accent.",
                    accentContrast, BannerColours.MIN_CONTRAST));
        }
        settings().setBannerColours(bg, fg, ac);
        log.info("Admin '{}' set the banner colours to {} / {} / {}", actorUsername, bg, fg, ac);
    }

    /** Puts the original colours back. */
    @Transactional
    public void resetColours(String actorUsername) {
        settings().setBannerColours(BannerColours.DEFAULT_BACKGROUND, BannerColours.DEFAULT_TEXT,
                BannerColours.DEFAULT_ACCENT);
        log.info("Admin '{}' reset the banner colours", actorUsername);
    }

    /**
     * The stylesheet served at {@code /branding/theme.css}: only CSS "custom properties" (variables)
     * that {@code admin.css} and {@code kiosk.css} use. Every value comes from a validated
     * {@code #rrggbb} code, so nothing else can ever end up in this file.
     */
    public static String themeCss(Branding b) {
        return "/* Generated from Admin > Settings > Banner colours (BrandingService.themeCss). Do not edit. */\n"
                + ":root {\n"
                + "    --banner-bg: " + b.bannerBackground() + ";\n"
                + "    --banner-text: " + b.bannerText() + ";\n"
                + "    --accent: " + b.accent() + ";\n"
                + "    --accent-dark: " + BannerColours.darker(b.accent()) + ";\n"
                + "}\n";
    }

    // ---- logo (#44) -------------------------------------------------------------------------

    /**
     * Stores (or replaces) the team logo, after shrinking it to at most 80×80 px and removing hidden
     * metadata ({@link TeamLogoProcessing}).
     *
     * @throws BrandingException if the file isn't a usable JPEG or PNG
     */
    @Transactional
    public void saveLogo(byte[] upload, String actorUsername) {
        TeamLogoProcessing.Processed processed = TeamLogoProcessing.process(upload);
        TeamLogo logo = logos.findById(TeamLogo.ID).orElse(null);
        if (logo == null) {
            logos.save(new TeamLogo(processed.png(), processed.width(), processed.height(), actorUsername,
                    clock.instant()));
        } else {
            // A loaded entity is "managed": Hibernate saves changes to it automatically when the
            // transaction commits, so no save() call is needed here.
            logo.replace(processed.png(), processed.width(), processed.height(), actorUsername, clock.instant());
        }
        log.info("Admin '{}' set the team logo ({}x{}, {} bytes)", actorUsername, processed.width(),
                processed.height(), processed.png().length);
    }

    /** Removes the logo, if there is one (the banner then shows just the name and number). */
    @Transactional
    public void removeLogo(String actorUsername) {
        if (logos.existsById(TeamLogo.ID)) {
            logos.deleteById(TeamLogo.ID);
            log.info("Admin '{}' removed the team logo", actorUsername);
        }
    }

    private ShopSettings settings() {
        return settingsRepository.findById(ShopSettings.ID)
                .orElseThrow(() -> new IllegalStateException("shop_settings row missing - did migration V5 run?"));
    }
}
