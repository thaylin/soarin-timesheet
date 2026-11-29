package org.soarin.timesheet.reports;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Objects;

/**
 * The shop days a report covers, from {@code from} to {@code to} <b>inclusive</b> (both are
 * shop-local dates, America/New_York). The record checks itself when created, so any
 * {@code ReportRange} you hold is valid.
 *
 * @param from first day included
 * @param to   last day included
 */
public record ReportRange(LocalDate from, LocalDate to) {

    /** Longest range a report may cover - a full year plus a day for leap years. */
    public static final int MAX_DAYS = 366;

    /**
     * Quick choices offered above every report. Each turns "today" into a range.
     */
    public enum Preset {
        THIS_WEEK("This week"),
        LAST_7_DAYS("Last 7 days"),
        THIS_MONTH("This month"),
        LAST_MONTH("Last month"),
        LAST_30_DAYS("Last 30 days");

        private final String label;

        Preset(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        /** The range this preset means on {@code today}. Weeks start on Monday. */
        public ReportRange on(LocalDate today) {
            return switch (this) {
                case THIS_WEEK -> new ReportRange(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), today);
                case LAST_7_DAYS -> new ReportRange(today.minusDays(6), today);
                case THIS_MONTH -> new ReportRange(today.withDayOfMonth(1), today);
                case LAST_MONTH -> {
                    LocalDate firstOfLastMonth = today.minusMonths(1).withDayOfMonth(1);
                    yield new ReportRange(firstOfLastMonth, firstOfLastMonth.with(TemporalAdjusters.lastDayOfMonth()));
                }
                case LAST_30_DAYS -> new ReportRange(today.minusDays(29), today);
            };
        }
    }

    /** Validates the range. A Java record's "compact constructor" runs on every {@code new ReportRange(...)}. */
    public ReportRange {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (from.isAfter(to)) {
            throw new ReportException("The start date must be on or before the end date.");
        }
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS) {
            throw new ReportException("Please choose a range of at most " + MAX_DAYS + " days.");
        }
    }

    /**
     * Works out the range from a report page's query string: a preset wins; otherwise the given
     * dates; missing pieces default to "this month so far".
     */
    public static ReportRange resolve(Preset preset, LocalDate from, LocalDate to, LocalDate today) {
        if (preset != null) {
            return preset.on(today);
        }
        LocalDate last = to != null ? to : today;
        LocalDate first = from != null ? from : last.withDayOfMonth(1);
        return new ReportRange(first, last);
    }

    /** How many days the range covers. */
    public long days() {
        return ChronoUnit.DAYS.between(from, to) + 1;
    }

    /** e.g. "2026-11-01-to-2026-11-28", for download file names. */
    public String fileLabel() {
        return from + "-to-" + to;
    }
}
