package org.soarin.timesheet.season;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Team-wide settings - there is exactly <b>one</b> row (id 1), created by
 * {@code V5__groups_and_season.sql}. Edit it on the admin Settings page (through
 * {@link SeasonService}).
 *
 * <ul>
 *   <li>The <b>season</b>: a name (e.g. "2026–27 Season") and start/end dates. Required hours are
 *       counted inside these dates.</li>
 *   <li>Whether the kiosk shows each student's season progress. Off by default.</li>
 *   <li>Whether people may sign in at the kiosk by typing their name (V10).</li>
 *   <li>The team's <b>branding</b> (V12): name, FIRST team number and banner colours. These are
 *       read and changed through {@code branding.BrandingService}, which validates them - the
 *       colours end up in a stylesheet served to every page, so only checked {@code #rrggbb}
 *       codes may ever be stored. (The team logo is in its own table, {@code team_logo}.)</li>
 * </ul>
 *
 * <p>{@code @Version} turns on <i>optimistic locking</i>: Hibernate adds
 * {@code WHERE version = ?} to every UPDATE, so if two admins save at the same moment the second
 * one fails instead of silently overwriting the first (see {@code V3__optimistic_locking.sql}).
 */
@Entity
@Table(name = "shop_settings")
public class ShopSettings {

    /** The id of the only row. */
    public static final short ID = 1;

    @Id
    private Short id;

    @Column(name = "season_name", length = 60)
    private String seasonName;

    @Column(name = "season_start")
    private LocalDate seasonStart;

    @Column(name = "season_end")
    private LocalDate seasonEnd;

    @Column(name = "kiosk_shows_season_progress", nullable = false)
    private boolean kioskShowsSeasonProgress;

    /** May people type their full name at the kiosk instead of their ID? (V10, on by default) */
    @Column(name = "kiosk_name_entry", nullable = false)
    private boolean kioskNameEntry = true;

    /** The team name as typed, e.g. "Soarin". Shown in capitals - see {@code BrandingService}. (V12) */
    @Column(name = "team_name", nullable = false, length = 30)
    private String teamName = "Soarin";

    /** The FIRST Robotics team number, or {@code null} if not set. (V12) */
    @Column(name = "team_number")
    private Integer teamNumber;

    /** Banner background colour, {@code #rrggbb}. (V12) */
    @Column(name = "banner_background", nullable = false, length = 7)
    private String bannerBackground = "#17202b";

    /** Banner text colour, {@code #rrggbb}. (V12) */
    @Column(name = "banner_text", nullable = false, length = 7)
    private String bannerText = "#ffffff";

    /** Accent colour for buttons and links, {@code #rrggbb}. (V12) */
    @Column(name = "accent_colour", nullable = false, length = 7)
    private String accentColour = "#1f5fae";

    @Version
    @Column(nullable = false)
    private int version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ShopSettings() {
        // for JPA
    }

    void setSeason(String name, LocalDate start, LocalDate end) {
        this.seasonName = name;
        this.seasonStart = start;
        this.seasonEnd = end;
    }

    void setKioskShowsSeasonProgress(boolean show) {
        this.kioskShowsSeasonProgress = show;
    }

    void setKioskNameEntry(boolean allowed) {
        this.kioskNameEntry = allowed;
    }

    /**
     * Sets the team name and number. Public because {@code BrandingService} lives in another
     * package - <b>only call it from there</b>, which validates the values first.
     */
    public void setTeam(String name, Integer number) {
        this.teamName = name;
        this.teamNumber = number;
    }

    /**
     * Sets the banner colours (each a validated {@code #rrggbb}). Public for the same reason as
     * {@link #setTeam} - <b>only call it from {@code BrandingService}</b>.
     */
    public void setBannerColours(String background, String text, String accent) {
        this.bannerBackground = background;
        this.bannerText = text;
        this.accentColour = accent;
    }

    /** True once an admin has set the season dates. */
    public boolean hasSeason() {
        return seasonStart != null && seasonEnd != null;
    }

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    public String getSeasonName() {
        return seasonName;
    }

    /** The season name, or "Season" if none was given. */
    public String seasonLabel() {
        return seasonName == null || seasonName.isBlank() ? "Season" : seasonName;
    }

    public LocalDate getSeasonStart() {
        return seasonStart;
    }

    public LocalDate getSeasonEnd() {
        return seasonEnd;
    }

    public boolean isKioskShowsSeasonProgress() {
        return kioskShowsSeasonProgress;
    }

    public boolean isKioskNameEntry() {
        return kioskNameEntry;
    }

    public String getTeamName() {
        return teamName;
    }

    public Integer getTeamNumber() {
        return teamNumber;
    }

    public String getBannerBackground() {
        return bannerBackground;
    }

    public String getBannerText() {
        return bannerText;
    }

    public String getAccentColour() {
        return accentColour;
    }

    public int getVersion() {
        return version;
    }
}
