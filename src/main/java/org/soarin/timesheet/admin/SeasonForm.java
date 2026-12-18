package org.soarin.timesheet.admin;

import java.time.LocalDate;
import org.soarin.timesheet.season.Season;
import org.soarin.timesheet.season.SeasonType;
import org.springframework.format.annotation.DateTimeFormat;

/**
 * The fields of the add/edit season form (Settings &rarr; Seasons, issue #48).
 * {@code <input type="date">} sends {@code 2026-01-05}; {@code @DateTimeFormat(iso = DATE)} turns
 * that into a {@link LocalDate}. Spring turns the type drop-down's text ("OFF_SEASON") into the
 * enum. The rules are checked by {@code SeasonService}.
 */
public class SeasonForm {

    private String name;

    private SeasonType type;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate start;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate end;

    /** Pre-fills the edit form from a saved season. */
    static SeasonForm of(Season season) {
        SeasonForm form = new SeasonForm();
        form.setName(season.getName());
        form.setType(season.getType());
        form.setStart(season.getStartDate());
        form.setEnd(season.getEndDate());
        return form;
    }

    public SeasonType getType() {
        return type;
    }

    public void setType(SeasonType type) {
        this.type = type;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public LocalDate getStart() {
        return start;
    }

    public void setStart(LocalDate start) {
        this.start = start;
    }

    public LocalDate getEnd() {
        return end;
    }

    public void setEnd(LocalDate end) {
        this.end = end;
    }
}
