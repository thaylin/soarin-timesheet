package org.soarin.timesheet.account;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Unit tests for {@link PasswordPolicy}. */
class PasswordPolicyTest {

    @Test
    void acceptsALongPassphrase() {
        assertThat(PasswordPolicy.problemWith("robots build on saturdays", "chris")).isEmpty();
    }

    @Test
    void rejectsShortPasswords() {
        assertThat(PasswordPolicy.problemWith("short1!", "chris")).hasValueSatisfying(
                message -> assertThat(message).contains("at least 12"));
        assertThat(PasswordPolicy.problemWith(null, "chris")).isPresent();
    }

    @Test
    void rejectsPasswordsLongerThanBcryptCanHandle() {
        assertThat(PasswordPolicy.problemWith("x".repeat(65), "chris")).hasValueSatisfying(
                message -> assertThat(message).contains("too long"));
    }

    @Test
    void rejectsPasswordEqualToUsername() {
        assertThat(PasswordPolicy.problemWith("Coach.Smith.2026", "coach.smith.2026")).isPresent();
    }
}
