package org.soarin.timesheet.account;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Database access for {@link AdminAccount}. Spring Data generates the implementation from the
 * method names (see the notes on {@code StudentRepository}).
 */
public interface AdminAccountRepository extends JpaRepository<AdminAccount, Long> {

    /** @param username an already-normalized (lower-case) username */
    Optional<AdminAccount> findByUsername(String username);

    boolean existsByUsername(String username);

    /** How many accounts with this role can currently sign in. */
    long countByRoleAndActiveTrue(AccountRole role);

    List<AdminAccount> findAllByOrderByActiveDescUsernameAsc();

    /**
     * Records a sign-in time by updating <em>only</em> the {@code last_login_at} column.
     *
     * <p>Why not load the account and set the field? Saving a whole entity writes every column,
     * including {@code active}. A sign-in that raced with a deactivation could then write
     * {@code active = true} back. This single-column UPDATE can't touch anything else. It
     * deliberately doesn't bump {@code version}, so it never makes a concurrent admin action fail.
     *
     * <p>{@code @Modifying} marks this {@code @Query} as an UPDATE rather than a SELECT; it must
     * run inside a transaction. {@code clearAutomatically} drops any cached copies of accounts
     * afterwards, so nothing later in the same transaction sees stale data.
     *
     * @return how many rows were updated (0 if there's no such account)
     */
    @Modifying(clearAutomatically = true)
    @Query("update AdminAccount a set a.lastLoginAt = :at where a.username = :username")
    int updateLastLoginAt(@Param("username") String username, @Param("at") Instant at);
}
