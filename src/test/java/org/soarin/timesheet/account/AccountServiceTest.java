package org.soarin.timesheet.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Integration tests for {@link AccountService} against real PostgreSQL. */
class AccountServiceTest extends IntegrationTest {

    @Autowired
    private AdminAccountRepository accounts;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void setupIsRequiredOnlyUntilTheFirstAccountExists() {
        assertThat(accountService.isSetupRequired()).isTrue();

        accountService.createFirstAdmin("chris", "Chris", TEST_PASSWORD);

        assertThat(accountService.isSetupRequired()).isFalse();
    }

    @Test
    void setupCannotRunTwice() {
        accountService.createFirstAdmin("chris", "Chris", TEST_PASSWORD);

        assertThatThrownBy(() -> accountService.createFirstAdmin("intruder", "Intruder", TEST_PASSWORD))
                .isInstanceOf(AccountException.class)
                .hasMessageContaining("already been completed");
        assertThat(accounts.count()).isEqualTo(1);
    }

    @Test
    void passwordIsStoredOnlyAsAHash() {
        AdminAccount account = accountService.createFirstAdmin("chris", "Chris", TEST_PASSWORD);

        String stored = accounts.findById(account.getId()).orElseThrow().getPasswordHash();
        assertThat(stored).startsWith("{bcrypt}").doesNotContain(TEST_PASSWORD);
        assertThat(passwordEncoder.matches(TEST_PASSWORD, stored)).isTrue();
    }

    @Test
    void usernamesAreLowerCasedAndMustBeUnique() {
        AdminAccount account = accountService.createFirstAdmin("  Chris ", "Chris", TEST_PASSWORD);
        assertThat(account.getUsername()).isEqualTo("chris");

        assertThatThrownBy(() -> createAdmin("CHRIS"))
                .isInstanceOf(AccountException.class)
                .hasMessageContaining("already taken");
    }

    @Test
    void rejectsBadUsernamesAndWeakPasswords() {
        assertThatThrownBy(() -> accountService.createFirstAdmin("a b", "X", TEST_PASSWORD))
                .isInstanceOf(AccountException.class).hasMessageContaining("Username");
        assertThatThrownBy(() -> accountService.createFirstAdmin("chris", "Chris", "short"))
                .isInstanceOf(AccountException.class).hasMessageContaining("at least 12");
        assertThatThrownBy(() -> accountService.createFirstAdmin("chris", "  ", TEST_PASSWORD))
                .isInstanceOf(AccountException.class).hasMessageContaining("display name");
        assertThat(accounts.count()).isZero();
    }

    @Test
    void changingOwnPasswordRequiresTheCurrentOne() {
        createAdmin("chris");

        assertThatThrownBy(() -> accountService.changeOwnPassword("chris", "wrong password!!", "a brand new passphrase"))
                .isInstanceOf(AccountException.class).hasMessageContaining("current password");

        accountService.changeOwnPassword("chris", TEST_PASSWORD, "a brand new passphrase");
        String stored = accounts.findByUsername("chris").orElseThrow().getPasswordHash();
        assertThat(passwordEncoder.matches("a brand new passphrase", stored)).isTrue();
    }

    @Test
    void anAdminCanResetSomeoneElsesPassword() {
        createAdmin("chris");
        AdminAccount pat = createAdmin("pat");

        accountService.resetPassword(pat.getId(), "temporary passphrase", "chris");

        String stored = accounts.findById(pat.getId()).orElseThrow().getPasswordHash();
        assertThat(passwordEncoder.matches("temporary passphrase", stored)).isTrue();
    }

    @Test
    void youCannotResetYourOwnPasswordWithoutTheCurrentOne() {
        AdminAccount chris = createAdmin("chris");

        assertThatThrownBy(() -> accountService.resetPassword(chris.getId(), "attacker chosen passphrase", "CHRIS"))
                .isInstanceOf(AccountException.class)
                .hasMessageContaining("Change password");
        String stored = accounts.findById(chris.getId()).orElseThrow().getPasswordHash();
        assertThat(passwordEncoder.matches(TEST_PASSWORD, stored)).isTrue();
    }

    @Test
    void youCannotDeactivateYourself() {
        AdminAccount chris = createAdmin("chris");
        createAdmin("pat");

        assertThatThrownBy(() -> accountService.setActive(chris.getId(), false, "chris"))
                .isInstanceOf(AccountException.class).hasMessageContaining("your own");
    }

    @Test
    void theLastActiveAdminCannotBeDeactivated() {
        AdminAccount chris = createAdmin("chris");
        AdminAccount pat = createAdmin("pat");
        accountService.setActive(pat.getId(), false, "chris");

        // Only chris is active now. Even another admin (here a deactivated one acting via the
        // service directly) must not be able to remove the last active admin.
        assertThatThrownBy(() -> accountService.setActive(chris.getId(), false, "pat"))
                .isInstanceOf(AccountException.class).hasMessageContaining("last active admin");
    }

    @Test
    void deactivatedAccountsCanBeReactivated() {
        createAdmin("chris");
        AdminAccount pat = createAdmin("pat");

        accountService.setActive(pat.getId(), false, "chris");
        assertThat(accounts.findById(pat.getId()).orElseThrow().isActive()).isFalse();

        accountService.setActive(pat.getId(), true, "chris");
        assertThat(accounts.findById(pat.getId()).orElseThrow().isActive()).isTrue();
    }
}
