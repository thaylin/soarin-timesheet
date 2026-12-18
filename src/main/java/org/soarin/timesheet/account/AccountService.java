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
 * passwords, activating/deactivating, and deleting.
 *
 * <h2>Safety rules enforced here (not just in the web pages)</h2>
 * <ul>
 *   <li>Setup can only create an account while there are <em>no</em> accounts at all - and two
 *       people submitting the setup form at the same moment can't both succeed.</li>
 *   <li>Passwords must pass {@link PasswordPolicy} and are stored only as hashes.</li>
 *   <li>You can't deactivate your own account, and the last active admin can't be deactivated
 *       (otherwise nobody could sign in to fix things).</li>
 *   <li>Deleting is a deliberate two-step: only an account that is <em>already deactivated</em> can
 *       be deleted, never your own, and never in a way that leaves no active admin. See
 *       {@link #deleteAccount} for why history is never orphaned.</li>
 *   <li>A deleted account's username is "retired" and can never be used again.</li>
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

    /**
     * An account that was deleted: its username is retired (see {@code V13__retired_usernames.sql}).
     * Shown on the Accounts page so "who was 'jsmith' in this old history entry?" still has an answer.
     */
    public record RetiredAccount(String username, String displayName, AccountRole role,
                                 String deletedBy, java.time.Instant deletedAt) {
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
     * Permanently deletes an account (issue #37). Deactivating stays the normal way to stop
     * someone signing in; deleting is for tidying up accounts that will never be needed again.
     *
     * <h2>Rules</h2>
     * <ul>
     *   <li><b>Deactivate first.</b> Only an inactive account can be deleted. This makes deletion a
     *       deliberate two-step, and it means the existing last-admin lock on deactivation already
     *       guarantees the last active admin can never get here. We still re-check below, in case a
     *       future change ever relaxes the first rule.</li>
     *   <li><b>Not yourself.</b> Same as deactivating.</li>
     * </ul>
     *
     * <h2>Why history is never orphaned</h2>
     * No table has a foreign key to {@code admin_account}: history stores the admin's
     * <em>username as text</em> ({@code time_entry_audit.admin_username}, {@code student_form.recorded_by}).
     * So deleting the row can't fail on, cascade into or blank out any history - those rows keep
     * showing the username exactly as before. The remaining risk is a <em>new</em> account later
     * reusing that username and "inheriting" the old history, so the username (with its display
     * name) is written to {@code retired_username} in the same transaction, and
     * {@link #createAccount} refuses retired usernames.
     *
     * <h2>Locking</h2>
     * Takes the same {@code LOCK TABLE admin_account IN EXCLUSIVE MODE} as {@link #setActive}, so a
     * delete can't race with a reactivation, role change or another delete.
     *
     * <p>Anyone still signed in with the deleted account is signed out on their next click:
     * {@link ActiveAccountFilter} finds no account for their username.
     *
     * @return the deleted account's details (for the confirmation message)
     * @throws AccountException if any rule above is broken
     */
    @Transactional
    public AdminAccount deleteAccount(long accountId, String actorUsername) {
        jdbc.execute("LOCK TABLE admin_account IN EXCLUSIVE MODE");
        AdminAccount account = find(accountId);
        requireDeletable(account, actorUsername);
        // JdbcTemplate.update runs one SQL statement inside the current transaction (it shares the
        // same database connection), so the retirement and the delete commit - or fail - together.
        jdbc.update("INSERT INTO retired_username (username, display_name, role, deleted_by, deleted_at) "
                        + "VALUES (?, ?, ?, ?, ?)",
                account.getUsername(), account.getDisplayName(), account.getRole().name(),
                AdminAccount.normalizeUsername(actorUsername), java.sql.Timestamp.from(clock.instant()));
        // delete() checks the @Version column too: if someone changed the account a moment ago,
        // this fails with OptimisticLockingFailureException and nothing is deleted or retired.
        accounts.delete(account);
        log.info("Admin '{}' deleted account '{}' (id {}); the username is retired", actorUsername,
                account.getUsername(), account.getId());
        return account;
    }

    /**
     * Checks the {@link #deleteAccount} rules without deleting anything, so the confirmation page
     * can refuse early with a clear message. (The delete itself checks again, under the lock.)
     *
     * @throws AccountException if the account can't be deleted
     */
    @Transactional(readOnly = true)
    public AdminAccount checkDeletable(long accountId, String actorUsername) {
        AdminAccount account = find(accountId);
        requireDeletable(account, actorUsername);
        return account;
    }

    /** Deleted accounts, most recently deleted first (see {@link RetiredAccount}). */
    @Transactional(readOnly = true)
    public List<RetiredAccount> listRetired() {
        // A RowMapper turns each result row into a Java object; here a lambda builds the record.
        return jdbc.query("SELECT username, display_name, role, deleted_by, deleted_at FROM retired_username "
                        + "ORDER BY deleted_at DESC, username",
                (rs, rowNum) -> new RetiredAccount(rs.getString("username"), rs.getString("display_name"),
                        AccountRole.valueOf(rs.getString("role")), rs.getString("deleted_by"),
                        rs.getTimestamp("deleted_at").toInstant()));
    }

    private void requireDeletable(AdminAccount account, String actorUsername) {
        if (isSelf(account, actorUsername)) {
            throw new AccountException("You can't delete your own account.");
        }
        if (account.isActive()) {
            throw new AccountException("Deactivate this account first, then delete it.");
        }
        // Defensive: unreachable while only inactive accounts can be deleted, but this keeps the
        // "never zero active admins" promise true even if the rule above changes one day.
        if (account.isActive() && account.getRole() == AccountRole.ADMIN
                && accounts.countByRoleAndActiveTrue(AccountRole.ADMIN) <= 1) {
            throw new AccountException("You can't delete the last active admin.");
        }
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

    /** True if {@code username} belonged to a deleted account (see {@link #deleteAccount}). */
    private boolean isRetired(String username) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM retired_username WHERE username = ?",
                Integer.class, username);
        return count != null && count > 0;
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
        if (isRetired(username)) {
            throw new AccountException("That username belonged to a deleted account, so it can't be used "
                    + "again (old history still shows it). Please choose another.");
        }
        return accounts.save(new AdminAccount(username, displayName, passwordEncoder.encode(password), role));
    }

    private static void requireAcceptablePassword(String password, String username) {
        PasswordPolicy.problemWith(password, username).ifPresent(problem -> {
            throw new AccountException(problem);
        });
    }
}
