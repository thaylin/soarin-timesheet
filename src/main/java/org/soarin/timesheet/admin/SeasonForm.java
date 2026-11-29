package org.soarin.timesheet.admin;

import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;

/**
 * The season fields on the Settings page. {@code <input type="date">} sends {@code 2026-01-05};
 * {@code @DateTimeFormat(iso = DATE)} turns that into a {@link LocalDate}.
 */
public class SeasonForm {

    private String name;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate start;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate end;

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
