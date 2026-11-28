package org.soarin.timesheet.admin;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.soarin.timesheet.time.ShopCalendar;
import org.springframework.stereotype.Component;

/**
 * Formatting helpers for the admin templates.
 *
 * <p>Templates can call methods on any Spring bean with {@code ${@beanName.method(...)}}, e.g.
 * {@code th:text="${@adminFormat.dateTime(account.lastLoginAt)}"}. Times are stored as UTC
 * instants, so they must be converted to the shop's time zone before showing them to people.
 */
@Component("adminFormat")
public class AdminFormat {

    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("MMM d, yyyy h:mm a", Locale.US);

    private final ShopCalendar calendar;

    public AdminFormat(ShopCalendar calendar) {
        this.calendar = calendar;
    }

    /** e.g. "Nov 28, 2026 4:57 PM" in shop-local time, or "-" if there's no value. */
    public String dateTime(Instant instant) {
        return instant == null ? "-" : DATE_TIME.format(instant.atZone(calendar.zone()));
    }
}
