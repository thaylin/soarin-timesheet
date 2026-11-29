package org.soarin.timesheet.kiosk;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Stops the kiosk being used to <b>guess IDs or names</b>.
 *
 * <h2>Why</h2>
 * The kiosk API is public on the shop network. Without a limit, a script could try every
 * possible student ID (or name) and learn each match's first name + last initial - in effect
 * rebuilding the roster - and sign people in and out. With 6-digit IDs that takes hours.
 *
 * <h2>How</h2>
 * Only <em>unrecognized</em> scans count ({@link ScanOutcome#UNKNOWN_ID} / {@link ScanOutcome#UNKNOWN_NAME}).
 * After {@value #MAX_UNKNOWN} of them from one computer within {@link #WINDOW}, every scan from
 * that computer is refused for {@link #PAUSE} ("Too many unrecognized scans"). Real sign-ins never
 * count, so a busy queue of students is never slowed down.
 * <p>
 * During a pause <b>all</b> scans from that computer are refused, including valid ones: if valid
 * badges still worked, "refused" vs "signed in" would tell a guesser which IDs are real.
 * Someone could deliberately pause the kiosk for two minutes by scanning junk - they could also
 * just unplug it; the log line below shows when it happens.
 * <p>
 * "One computer" = its network address. Behind the HTTPS proxy that's the real client address
 * (Tomcat reads the proxy's X-Forwarded-For - see {@code server.forward-headers-strategy}).
 * In memory only; restarting the app clears it.
 */
@Component
public class KioskThrottle {

    private static final Logger log = LoggerFactory.getLogger(KioskThrottle.class);

    /** Unrecognized scans allowed from one computer per {@link #WINDOW}. */
    static final int MAX_UNKNOWN = 15;
    static final Duration WINDOW = Duration.ofMinutes(2);
    static final Duration PAUSE = Duration.ofMinutes(2);

    /** Memory safety valve (a shop network has a handful of computers). */
    private static final int MAX_CLIENTS = 1_000;

    private record State(int unknowns, Instant windowStart, Instant pausedUntil) {

        boolean pausedAt(Instant now) {
            return pausedUntil != null && now.isBefore(pausedUntil);
        }
    }

    private final Map<String, State> clients = new ConcurrentHashMap<>();
    private final Clock clock;

    public KioskThrottle(Clock clock) {
        this.clock = clock;
    }

    /** True while scans from this computer are paused. */
    public boolean isPaused(String client) {
        State state = clients.get(client);
        return state != null && state.pausedAt(clock.instant());
    }

    /** Counts one unrecognized scan; starts a pause when there have been too many. */
    public void recordUnknown(String client) {
        Instant now = clock.instant();
        if (clients.size() >= MAX_CLIENTS) {
            clients.values().removeIf(s -> !s.pausedAt(now) && !now.isBefore(s.windowStart().plus(WINDOW)));
        }
        State updated = clients.compute(client, (key, previous) -> {
            boolean newWindow = previous == null || !now.isBefore(previous.windowStart().plus(WINDOW));
            int unknowns = (newWindow ? 0 : previous.unknowns()) + 1;
            Instant windowStart = newWindow ? now : previous.windowStart();
            if (unknowns >= MAX_UNKNOWN) {
                return new State(0, now, now.plus(PAUSE));
            }
            return new State(unknowns, windowStart, previous == null ? null : previous.pausedUntil());
        });
        if (updated.pausedUntil() != null && updated.pausedUntil().equals(now.plus(PAUSE))) {
            // No IDs or names here - just the computer's network address.
            log.warn("Kiosk: {} unrecognized scans from {} - scans from it paused for {} minutes",
                    MAX_UNKNOWN, client, PAUSE.toMinutes());
        }
    }

    /** Forgets everything (used by tests). */
    public void reset() {
        clients.clear();
    }
}
