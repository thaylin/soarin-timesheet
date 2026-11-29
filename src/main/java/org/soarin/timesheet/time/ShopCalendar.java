package org.soarin.timesheet.time;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Objects;

/**
 * Converts between stored instants (UTC) and the shop's local calendar day.
 *
 * <p>A shop day runs from local midnight to the next local midnight in the configured zone
 * (America/New_York by default), so it is 23 hours long on the spring-forward DST day and
 * 25 hours long on the fall-back day. Day ranges are half-open: {@code [startOfDay, endOfDay)}.
 */
public final class ShopCalendar {

    private final ZoneId zone;

    public ShopCalendar(ZoneId zone) {
        this.zone = Objects.requireNonNull(zone, "zone");
    }

    public ZoneId zone() {
        return zone;
    }

    /** The local shop date on which the given instant falls. */
    public LocalDate shopDate(Instant instant) {
        return instant.atZone(zone).toLocalDate();
    }

    /** First instant of the given shop day (local midnight). */
    public Instant startOfDay(LocalDate date) {
        return date.atStartOfDay(zone).toInstant();
    }

    /** Exclusive end of the given shop day, i.e. the next local midnight. */
    public Instant endOfDay(LocalDate date) {
        return startOfDay(date.plusDays(1));
    }

    /**
     * Converts a shop-local wall-clock time (what an admin types, e.g. "Nov 1, 1:30 AM") to an
     * exact instant.
     *
     * <p>Two daylight-saving cases need a decision, because the wall-clock time is ambiguous:
     * <ul>
     *   <li><b>Spring forward</b> (2:00-2:59 AM doesn't exist): the time is moved forward by the
     *       length of the gap, so 2:30 AM becomes 3:30 AM EDT.</li>
     *   <li><b>Fall back</b> (1:00-1:59 AM happens twice): the <em>first</em> one (EDT) is used.</li>
     * </ul>
     * Both are what {@link ZonedDateTime#of(LocalDateTime, ZoneId)} does. The shop is almost never
     * open at those hours, so this is a tie-breaker rather than a real-world concern.
     */
    public Instant atShopTime(LocalDateTime localDateTime) {
        return ZonedDateTime.of(localDateTime, zone).toInstant();
    }

    /** The shop-local wall-clock time of an instant (for pre-filling admin forms). */
    public LocalDateTime toShopTime(Instant instant) {
        return LocalDateTime.ofInstant(instant, zone);
    }

    /** How much of {@code [start, end)} falls inside the given shop day. */
    public Duration overlapWithDay(Instant start, Instant end, LocalDate date) {
        Instant dayStart = startOfDay(date);
        Instant dayEnd = endOfDay(date);
        Instant from = start.isAfter(dayStart) ? start : dayStart;
        Instant to = end.isBefore(dayEnd) ? end : dayEnd;
        return to.isAfter(from) ? Duration.between(from, to) : Duration.ZERO;
    }
}
