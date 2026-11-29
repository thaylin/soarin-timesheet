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
 * </ul>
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

    public int getVersion() {
        return version;
    }
}
