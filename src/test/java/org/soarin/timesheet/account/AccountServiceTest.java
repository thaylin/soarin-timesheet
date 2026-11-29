package org.soarin.timesheet.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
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
    void anAdminCanTurnAnAccountIntoAMentorAndBack() {
        createAdmin("chris");
        AdminAccount pat = createAdmin("pat");

        accountService.setRole(pat.getId(), AccountRole.MENTOR, "chris");
        assertThat(accounts.findById(pat.getId()).orElseThrow().getRole()).isEqualTo(AccountRole.MENTOR);

        accountService.setRole(pat.getId(), AccountRole.ADMIN, "chris");
        assertThat(accounts.findById(pat.getId()).orElseThrow().getRole()).isEqualTo(AccountRole.ADMIN);
    }

    @Test
    void youCannotChangeYourOwnRole() {
        AdminAccount chris = createAdmin("chris");
        createAdmin("pat");

        assertThatThrownBy(() -> accountService.setRole(chris.getId(), AccountRole.MENTOR, "chris"))
                .isInstanceOf(AccountException.class).hasMessageContaining("your own role");
    }

    @Test
    void theLastActiveAdminCannotBecomeAMentor() {
        AdminAccount chris = createAdmin("chris");
        AdminAccount pat = createAdmin("pat");
        accountService.setActive(pat.getId(), false, "chris");

        assertThatThrownBy(() -> accountService.setRole(chris.getId(), AccountRole.MENTOR, "pat"))
                .isInstanceOf(AccountException.class).hasMessageContaining("last active admin");
        assertThat(accounts.findById(chris.getId()).orElseThrow().getRole()).isEqualTo(AccountRole.ADMIN);
    }

    @Test
    void mentorsDoNotCountAsAdminsForTheLastAdminRule() {
        AdminAccount chris = createAdmin("chris");
        AdminAccount mona = createMentor("mona");

        // mona (a mentor) existing doesn't make it OK to deactivate chris, the only admin...
        assertThatThrownBy(() -> accountService.setActive(chris.getId(), false, "mona"))
                .isInstanceOf(AccountException.class).hasMessageContaining("last active admin");
        // ...but a mentor can always be deactivated.
        accountService.setActive(mona.getId(), false, "chris");
        assertThat(accounts.findById(mona.getId()).orElseThrow().isActive()).isFalse();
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

    /**
     * The last two admins deactivate each other at the same instant. Without the table lock in
     * {@code setActive}, both could see "2 active admins" and both succeed, leaving nobody able to
     * sign in (Codex review on PR #2). A barrier releases both threads together; repeated a few
     * times to give a race every chance to show up.
     */
    @Test
    void lastTwoAdminsDeactivatingEachOtherAtOnceLeavesOneActive() throws Exception {
        for (int round = 0; round < 5; round++) {
            resetDatabaseAndClock();
            AdminAccount alice = createAdmin("alice");
            AdminAccount bob = createAdmin("bob");
            CyclicBarrier startTogether = new CyclicBarrier(2);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<Boolean> aliceRemovesBob = pool.submit(() -> {
                    startTogether.await();
                    return tryDeactivate(bob.getId(), "alice");
                });
                Future<Boolean> bobRemovesAlice = pool.submit(() -> {
                    startTogether.await();
                    return tryDeactivate(alice.getId(), "bob");
                });
                int succeeded = (aliceRemovesBob.get(30, TimeUnit.SECONDS) ? 1 : 0)
                        + (bobRemovesAlice.get(30, TimeUnit.SECONDS) ? 1 : 0);

                assertThat(succeeded).as("round %d: deactivations that succeeded", round).isEqualTo(1);
                assertThat(accounts.countByRoleAndActiveTrue(AccountRole.ADMIN))
                        .as("round %d: active admins left", round).isEqualTo(1);
            } finally {
                pool.shutdownNow();
            }
        }
    }

    /**
     * A request that loaded the account <em>before</em> it was deactivated (here: a stale copy
     * whose password is being changed) must not write {@code active = true} back when it saves
     * (Codex review on PR #3). The version check makes the stale save fail instead.
     */
    @Test
    void aStaleSaveCannotUndoADeactivation() {
        createAdmin("chris");
        AdminAccount pat = createAdmin("pat");
        AdminAccount loadedBeforeDeactivation = accounts.findById(pat.getId()).orElseThrow();

        accountService.setActive(pat.getId(), false, "chris");

        loadedBeforeDeactivation.changePasswordHash(passwordEncoder.encode("a brand new passphrase"));
        assertThatThrownBy(() -> accounts.save(loadedBeforeDeactivation))
                .isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(accounts.findById(pat.getId()).orElseThrow().isActive()).isFalse();
    }

    @Test
    void recordingASignInNeverReactivatesAnAccount() {
        createAdmin("chris");
        AdminAccount pat = createAdmin("pat");
        accountService.setActive(pat.getId(), false, "chris");

        accountService.recordSuccessfulLogin("PAT");

        AdminAccount after = accounts.findById(pat.getId()).orElseThrow();
        assertThat(after.isActive()).isFalse();
        assertThat(after.getLastLoginAt()).isEqualTo(clock.instant());
    }

    /** @return true if the deactivation went through, false if a rule refused it */
    private boolean tryDeactivate(long accountId, String actor) {
        try {
            accountService.setActive(accountId, false, actor);
            return true;
        } catch (AccountException refused) {
            return false;
        }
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
