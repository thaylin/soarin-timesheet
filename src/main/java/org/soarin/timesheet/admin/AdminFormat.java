package org.soarin.timesheet.admin;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.soarin.timesheet.time.ShopCalendar;
import org.soarin.timesheet.timelog.CloseReason;
import org.springframework.stereotype.Component;

/**
 * Formatting helpers for the admin templates.
 *
 * <p>Templates can call methods on any Spring bean with {@code ${@beanName.method(...)}}, e.g.
 * {@code th:text="${@adminFormat.dateTime(account.lastLoginAt)}"}. Times are stored as UTC
 * instants, so they must be converted to the shop's time zone before showing them to people -
 * always do that here, never in a template.
 */
@Component("adminFormat")
public class AdminFormat {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("MMM d, yyyy h:mm a", Locale.US);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US);

    private final ShopCalendar calendar;

    public AdminFormat(ShopCalendar calendar) {
        this.calendar = calendar;
    }

    /** e.g. "Nov 28, 2026 4:57 PM" in shop-local time, or "-" if there's no value. */
    public String dateTime(Instant instant) {
        return instant == null ? "-" : DATE_TIME.format(instant.atZone(calendar.zone()));
    }

    /** e.g. "4:57 PM" in shop-local time, or "-". */
    public String time(Instant instant) {
        return instant == null ? "-" : TIME.format(instant.atZone(calendar.zone()));
    }

    /** e.g. "Nov 28, 2026" - the shop-local date of an instant, or "-". */
    public String date(Instant instant) {
        return instant == null ? "-" : DATE.format(instant.atZone(calendar.zone()));
    }

    /** e.g. "Sat, Nov 28, 2026". */
    public String day(LocalDate date) {
        return date == null ? "-" : DAY.format(date);
    }

    /** e.g. "2h 05m" (same format as the kiosk), or "-". */
    public String duration(Duration duration) {
        if (duration == null) {
            return "-";
        }
        long minutes = duration.toMinutes();
        return String.format("%dh %02dm", minutes / 60, minutes % 60);
    }

    /** "start - end" for a pair of times, with "still signed in" for an open entry; "-" if both missing. */
    public String span(Instant in, Instant out) {
        if (in == null && out == null) {
            return "-";
        }
        return dateTime(in) + " – " + (out == null ? "still signed in" : time(out));
    }

    /** How an entry ended, in words, for timesheet tables. */
    public String status(CloseReason closeReason, boolean needsReview) {
        if (closeReason == null) {
            return "Signed in now";
        }
        return switch (closeReason) {
            case SCAN -> "Scanned out";
            case AUTO_MIDNIGHT -> needsReview ? "Auto signed out at midnight – needs review" : "Auto signed out (confirmed)";
            case MANUAL -> "Corrected by admin";
        };
    }
}
