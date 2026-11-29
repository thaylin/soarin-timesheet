package org.soarin.timesheet.account;

import java.time.Clock;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Everything to do with admin accounts: the one-time first-run setup, creating accounts,
 * passwords, and activating/deactivating.
 *
 * <h2>Safety rules enforced here (not just in the web pages)</h2>
 * <ul>
 *   <li>Setup can only create an account while there are <em>no</em> accounts at all - and two
 *       people submitting the setup form at the same moment can't both succeed.</li>
 *   <li>Passwords must pass {@link PasswordPolicy} and are stored only as hashes.</li>
 *   <li>You can't deactivate your own account, and the last active admin can't be deactivated
 *       (otherwise nobody could sign in to fix things).</li>
 * </ul>
 *
 * <p>Every change is written to the application log with <em>who</em> did it (the admin's
 * username - adults' usernames are not student records) and the internal account id.
 */
@Service
public class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);

    /** Lower-case letters, digits, dot, underscore, dash; 3-50 characters. Matches the DB check. */
    private static final Pattern USERNAME = Pattern.compile("[a-z0-9._-]{3,50}");

    private final AdminAccountRepository accounts;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public AccountService(AdminAccountRepository accounts, PasswordEncoder passwordEncoder,
                          JdbcTemplate jdbc, Clock clock) {
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** True until the first admin account has been created through the setup screen. */
    @Transactional(readOnly = true)
    public boolean isSetupRequired() {
        return accounts.count() == 0;
    }

    /**
     * Creates the very first admin account (the one-time setup screen).
     *
     * <p>The table is locked first so that if two people submit the setup form at the same
     * moment, the second one waits, then sees an account already exists and is refused.
     *
     * @throws AccountException if setup was already done, or the details are invalid
     */
    @Transactional
    public AdminAccount createFirstAdmin(String username, String displayName, String password) {
        // LOCK TABLE lasts until this transaction ends. JdbcTemplate shares the transaction's
        // database connection, so the lock and the insert below are in the same transaction.
        jdbc.execute("LOCK TABLE admin_account IN EXCLUSIVE MODE");
        if (accounts.count() > 0) {
            throw new AccountException("Setup has already been completed. Please sign in.");
        }
        AdminAccount created = newAccount(username, displayName, password, AccountRole.ADMIN);
        log.info("First-run setup: created admin account '{}' (id {})", created.getUsername(), created.getId());
        return created;
    }

    /**
     * Creates another account (from the admin "Accounts" page).
     *
     * @param actorUsername who is doing this, for the log
     */
    @Transactional
    public AdminAccount createAccount(String username, String displayName, String password,
                                      AccountRole role, String actorUsername) {
        AdminAccount created = newAccount(username, displayName, password, role);
        log.info("Admin '{}' created account '{}' (id {}, role {})",
                actorUsername, created.getUsername(), created.getId(), role);
        return created;
    }

    /** One account by internal id. @throws AccountException if there is no such account */
    @Transactional(readOnly = true)
    public AdminAccount get(long accountId) {
        return find(accountId);
    }

    /** Lists all accounts, active ones first. */
    @Transactional(readOnly = true)
    public List<AdminAccount> listAccounts() {
        return accounts.findAllByOrderByActiveDescUsernameAsc();
    }

    /**
     * Lets a signed-in admin change their own password. They must type their current password,
     * so someone who walks up to an unattended, signed-in computer can't lock the owner out.
     */
    @Transactional
    public void changeOwnPassword(String username, String currentPassword, String newPassword) {
        AdminAccount account = accounts.findByUsername(AdminAccount.normalizeUsername(username))
                .orElseThrow(() -> new AccountException("Account not found."));
        if (currentPassword == null || !passwordEncoder.matches(currentPassword, account.getPasswordHash())) {
            throw new AccountException("Your current password is not correct.");
        }
        requireAcceptablePassword(newPassword, account.getUsername());
        account.changePasswordHash(passwordEncoder.encode(newPassword));
        log.info("Admin '{}' changed their own password", account.getUsername());
    }

    /**
     * Sets a new password for <em>someone else's</em> account (e.g. they forgot theirs). Tell them
     * the new password in person and ask them to change it after signing in.
     *
     * <p>Refuses to reset the actor's own account: that must go through
     * {@link #changeOwnPassword}, which asks for the current password. Otherwise anyone at an
     * unattended, signed-in computer could take over the owner's account via the reset page.
     */
    @Transactional
    public void resetPassword(long accountId, String newPassword, String actorUsername) {
        AdminAccount account = find(accountId);
        if (isSelf(account, actorUsername)) {
            throw new AccountException(
                    "To change your own password, use \"Change password\" (it asks for your current password).");
        }
        requireAcceptablePassword(newPassword, account.getUsername());
        account.changePasswordHash(passwordEncoder.encode(newPassword));
        log.info("Admin '{}' reset the password of account '{}' (id {})",
                actorUsername, account.getUsername(), account.getId());
    }

    /**
     * Activates or deactivates an account. A deactivated account can't sign in, and anyone
     * currently signed in with it is signed out on their next click (see {@link ActiveAccountFilter}).
     *
     * <h2>Why deactivation locks the table</h2>
     * Imagine the last two admins each click "Deactivate" on the other at the same moment.
     * Without a lock, both transactions would count "2 active admins", both would pass the
     * last-admin check, and both would commit - leaving <em>nobody</em> able to sign in (and the
     * setup screen wouldn't come back either, because accounts still exist).
     *
     * <p>So before counting, we take an EXCLUSIVE lock on {@code admin_account} (other
     * transactions can still read it, but not change it or take the same lock). The second
     * deactivation waits until the first commits, then counts again and sees only one active admin
     * left, so it is refused. Deactivations are rare, so the brief wait doesn't matter.
     */
    @Transactional
    public void setActive(long accountId, boolean active, String actorUsername) {
        if (!active) {
            // Must happen before we load or count anything, so we read the latest committed state.
            jdbc.execute("LOCK TABLE admin_account IN EXCLUSIVE MODE");
        }
        AdminAccount account = find(accountId);
        if (!active) {
            if (isSelf(account, actorUsername)) {
                throw new AccountException("You can't deactivate your own account.");
            }
            if (account.isActive() && account.getRole() == AccountRole.ADMIN
                    && accounts.countByRoleAndActiveTrue(AccountRole.ADMIN) <= 1) {
                throw new AccountException("You can't deactivate the last active admin.");
            }
        }
        account.setActive(active);
        log.info("Admin '{}' {} account '{}' (id {})", actorUsername,
                active ? "reactivated" : "deactivated", account.getUsername(), account.getId());
    }

    /**
     * Changes what an account may do: {@link AccountRole#ADMIN} (everything) or
     * {@link AccountRole#MENTOR} (read-only). The person is signed out on their next click so the new
     * role takes effect immediately (see {@link ActiveAccountFilter}).
     *
     * <p>Same safety rules - and the same table lock, for the same reason - as {@link #setActive}:
     * you can't change your own role, and the last active admin can't be turned into a mentor (two
     * admins demoting each other at the same moment can't both succeed).
     */
    @Transactional
    public void setRole(long accountId, AccountRole role, String actorUsername) {
        if (role == null) {
            throw new AccountException("Please choose a role.");
        }
        jdbc.execute("LOCK TABLE admin_account IN EXCLUSIVE MODE");
        AdminAccount account = find(accountId);
        if (account.getRole() == role) {
            return;
        }
        if (isSelf(account, actorUsername)) {
            throw new AccountException("You can't change your own role.");
        }
        if (account.getRole() == AccountRole.ADMIN && account.isActive()
                && accounts.countByRoleAndActiveTrue(AccountRole.ADMIN) <= 1) {
            throw new AccountException("You can't make the last active admin a mentor.");
        }
        account.setRole(role);
        log.info("Admin '{}' changed the role of account '{}' (id {}) to {}", actorUsername,
                account.getUsername(), account.getId(), role);
    }

    /**
     * Called after a successful sign-in (see {@link LoginEvents}). Uses a single-column update so
     * a sign-in can never write back a stale {@code active} value (see
     * {@link AdminAccountRepository#updateLastLoginAt}).
     */
    @Transactional
    public void recordSuccessfulLogin(String username) {
        accounts.updateLastLoginAt(AdminAccount.normalizeUsername(username), clock.instant());
    }

    // ---- helpers --------------------------------------------------------------------------

    /** True if {@code account} belongs to the person doing the action. */
    private static boolean isSelf(AdminAccount account, String actorUsername) {
        return account.getUsername().equals(AdminAccount.normalizeUsername(actorUsername));
    }

    private AdminAccount find(long accountId) {
        return accounts.findById(accountId).orElseThrow(() -> new AccountException("Account not found."));
    }

    private AdminAccount newAccount(String rawUsername, String rawDisplayName, String password, AccountRole role) {
        String username = AdminAccount.normalizeUsername(rawUsername);
        if (!USERNAME.matcher(username).matches()) {
            throw new AccountException(
                    "Username must be 3-50 characters: letters, digits, dots, dashes or underscores.");
        }
        String displayName = rawDisplayName == null ? "" : rawDisplayName.strip();
        if (displayName.isEmpty() || displayName.length() > 100) {
            throw new AccountException("Please enter a display name (up to 100 characters).");
        }
        requireAcceptablePassword(password, username);
        if (accounts.existsByUsername(username)) {
            throw new AccountException("That username is already taken.");
        }
        return accounts.save(new AdminAccount(username, displayName, passwordEncoder.encode(password), role));
    }

    private static void requireAcceptablePassword(String password, String username) {
        PasswordPolicy.problemWith(password, username).ifPresent(problem -> {
            throw new AccountException(problem);
        });
    }
}
