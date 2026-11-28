package org.soarin.timesheet.account;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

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
}
