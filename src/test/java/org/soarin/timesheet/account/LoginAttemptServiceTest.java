package org.soarin.timesheet.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.support.MutableClock;

/** Unit tests for the sign-in lock-out ({@link LoginAttemptService}), using a hand-controlled clock. */
class LoginAttemptServiceTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-28T20:00:00Z"));
    private final LoginAttemptService attempts = new LoginAttemptService(clock);

    private void fail(String username, int times) {
        for (int i = 0; i < times; i++) {
            attempts.recordFailure(username);
        }
    }

    @Test
    void fourFailuresDoNotLock() {
        fail("chris", 4);
        assertThat(attempts.isLocked("chris")).isFalse();
    }

    @Test
    void fifthFailureLocksForFiveMinutes() {
        fail("chris", 5);
        assertThat(attempts.isLocked("chris")).isTrue();

        clock.advance(Duration.ofMinutes(4).plusSeconds(59));
        assertThat(attempts.isLocked("chris")).isTrue();

        clock.advance(Duration.ofSeconds(1));
        assertThat(attempts.isLocked("chris")).isFalse();
    }

    @Test
    void successResetsTheCount() {
        fail("chris", 4);
        attempts.recordSuccess("chris");
        fail("chris", 4);
        assertThat(attempts.isLocked("chris")).isFalse();
    }

    @Test
    void usernamesAreCaseInsensitiveAndIndependent() {
        fail("Chris", 5);
        assertThat(attempts.isLocked(" chris ")).isTrue();
        assertThat(attempts.isLocked("someone-else")).isFalse();
    }

    @Test
    void unknownUsernamesLockTooSoLockoutDoesNotRevealWhichAccountsExist() {
        fail("no-such-user", 5);
        assertThat(attempts.isLocked("no-such-user")).isTrue();
    }

    @Test
    void oldFailuresAreForgotten() {
        fail("chris", 4);
        clock.advance(LoginAttemptService.FORGET_AFTER);
        fail("chris", 4);
        assertThat(attempts.isLocked("chris")).isFalse();
    }

    // ---- floods of made-up usernames (the memory limit must not become a loophole) ------------

    /** Fails once with each of {@code count} made-up usernames. */
    private void flood(int count) {
        for (int i = 0; i < count; i++) {
            attempts.recordFailure("junk-" + i);
        }
    }

    @Test
    void aFloodCanNotWipeAnActiveLockOut() {
        fail("chris", 5);
        flood(LoginAttemptService.MAX_TRACKED_USERNAMES + 50);
        assertThat(attempts.isLocked("chris")).isTrue();
    }

    @Test
    void aFloodCanNotResetARecentCount() {
        fail("chris", 4);
        flood(LoginAttemptService.MAX_TRACKED_USERNAMES + 50);
        fail("chris", 1);
        assertThat(attempts.isLocked("chris")).isTrue(); // 4 + 1 = locked, the flood didn't help
    }

    @Test
    void duringAFloodUntrackedNamesAreTreatedAsLocked() {
        flood(LoginAttemptService.MAX_TRACKED_USERNAMES);
        // Full of recent entries: fail closed for names it can't track.
        assertThat(attempts.isLocked("pat")).isTrue();

        // Once the flood's entries are stale, they're dropped and things return to normal.
        clock.advance(LoginAttemptService.FORGET_AFTER);
        assertThat(attempts.isLocked("pat")).isFalse();
        fail("pat", 1);
        assertThat(attempts.isLocked("pat")).isFalse();
    }
}
