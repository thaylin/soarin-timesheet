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
}
