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
 * lock-out doesn't reveal which usernames are real.
 *
 * <p>Fed by {@link LoginEvents}; enforced by {@link LoginThrottleFilter}.
 */
@Service
public class LoginAttemptService {

    public static final int MAX_FAILURES = 5;
    public static final Duration LOCK_DURATION = Duration.ofMinutes(5);

    /** Safety valve so a flood of made-up usernames can't use up the Pi's memory. */
    private static final int MAX_TRACKED_USERNAMES = 10_000;

    private record Attempts(int failures, Instant lockedUntil) {
    }

    private final Map<String, Attempts> attempts = new ConcurrentHashMap<>();
    private final Clock clock;

    public LoginAttemptService(Clock clock) {
        this.clock = clock;
    }

    /** Records a wrong password; locks the username once it reaches {@value #MAX_FAILURES} in a row. */
    public void recordFailure(String rawUsername) {
        if (attempts.size() >= MAX_TRACKED_USERNAMES) {
            attempts.clear();
        }
        String username = AdminAccount.normalizeUsername(rawUsername);
        Instant now = clock.instant();
        attempts.compute(username, (key, previous) -> {
            int failures = (previous == null ? 0 : previous.failures()) + 1;
            return failures >= MAX_FAILURES
                    ? new Attempts(0, now.plus(LOCK_DURATION))
                    : new Attempts(failures, previous == null ? null : previous.lockedUntil());
        });
    }

    /** Clears the count after a successful sign-in. */
    public void recordSuccess(String rawUsername) {
        attempts.remove(AdminAccount.normalizeUsername(rawUsername));
    }

    /** True while the username is in its lock-out period. */
    public boolean isLocked(String rawUsername) {
        Attempts entry = attempts.get(AdminAccount.normalizeUsername(rawUsername));
        return entry != null && entry.lockedUntil() != null && clock.instant().isBefore(entry.lockedUntil());
    }
}
