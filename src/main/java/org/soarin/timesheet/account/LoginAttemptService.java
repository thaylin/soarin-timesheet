package org.soarin.timesheet.account;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

/**
 * Slows down password guessing: after {@value #MAX_FAILURES} wrong passwords in a row for a
 * username, sign-in for that username is blocked for {@link #LOCK_DURATION}.
 *
 * <p>Why: the admin page is on the same network as the students. Without a limit, someone could
 * try thousands of passwords. Five tries then a 5-minute wait makes that impractical while
 * barely inconveniencing a real admin who mistypes.
 *
 * <p>Counts are kept in memory only, so restarting the app clears them - that's fine for a
 * single small server. Usernames that don't exist are tracked exactly like real ones, so the
 * lock-out doesn't reveal which usernames are real. Failures older than {@link #FORGET_AFTER}
 * (with no lock-out running) are forgotten, so a typo last month doesn't count today.
 *
 * <h2>Memory limit, without a loophole</h2>
 * At most {@value #MAX_TRACKED_USERNAMES} usernames are tracked, so a flood of made-up names can't
 * use up the Pi's memory. When the table is full, only <em>stale</em> entries are dropped (no lock
 * running and no failure for {@link #FORGET_AFTER}). Active lock-outs and recent counts are never
 * dropped - otherwise an attacker could make 4 guesses, flood junk names to wipe the table, and
 * guess again forever. If the table is still full after that (only during a flood), it
 * <b>fails closed</b>: usernames it isn't already tracking are treated as locked until the flood
 * stops. That may briefly block real admins too, which is the safe way round.
 *
 * <p>Fed by {@link LoginEvents}; enforced by {@link LoginThrottleFilter}.
 */
@Service
public class LoginAttemptService {

    public static final int MAX_FAILURES = 5;
    public static final Duration LOCK_DURATION = Duration.ofMinutes(5);

    /** Failures with no newer failure for this long (and no lock running) are forgotten. */
    public static final Duration FORGET_AFTER = Duration.ofMinutes(15);

    /** Safety valve so a flood of made-up usernames can't use up the Pi's memory. */
    static final int MAX_TRACKED_USERNAMES = 10_000;

    private record Attempts(int failures, Instant lastFailure, Instant lockedUntil) {

        boolean lockedAt(Instant now) {
            return lockedUntil != null && now.isBefore(lockedUntil);
        }

        boolean staleAt(Instant now) {
            return !lockedAt(now) && !now.isBefore(lastFailure.plus(FORGET_AFTER));
        }
    }

    private final Map<String, Attempts> attempts = new ConcurrentHashMap<>();
    private final Clock clock;

    public LoginAttemptService(Clock clock) {
        this.clock = clock;
    }

    /** Records a wrong password; locks the username once it reaches {@value #MAX_FAILURES} in a row. */
    public void recordFailure(String rawUsername) {
        String username = AdminAccount.normalizeUsername(rawUsername);
        Instant now = clock.instant();
        if (!attempts.containsKey(username) && isFull(now)) {
            return; // flood: don't track new names (isLocked treats them as locked meanwhile)
        }
        attempts.compute(username, (key, previous) -> {
            boolean fresh = previous == null || previous.staleAt(now);
            int failures = (fresh ? 0 : previous.failures()) + 1;
            Instant lockedUntil = fresh ? null : previous.lockedUntil();
            return failures >= MAX_FAILURES
                    ? new Attempts(0, now, now.plus(LOCK_DURATION))
                    : new Attempts(failures, now, lockedUntil);
        });
    }

    /** Clears the count after a successful sign-in. */
    public void recordSuccess(String rawUsername) {
        attempts.remove(AdminAccount.normalizeUsername(rawUsername));
    }

    /** True while the username is in its lock-out period (or, during a flood, if it isn't tracked). */
    public boolean isLocked(String rawUsername) {
        Instant now = clock.instant();
        Attempts entry = attempts.get(AdminAccount.normalizeUsername(rawUsername));
        if (entry != null) {
            return entry.lockedAt(now);
        }
        return isFull(now);
    }

    /** True if the table is at its limit even after dropping stale entries. */
    private boolean isFull(Instant now) {
        if (attempts.size() < MAX_TRACKED_USERNAMES) {
            return false;
        }
        attempts.values().removeIf(entry -> entry.staleAt(now));
        return attempts.size() >= MAX_TRACKED_USERNAMES;
    }
}
