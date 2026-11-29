package org.soarin.timesheet.account;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tells Spring Security how to find an account when someone signs in.
 *
 * <p><b>How sign-in works:</b> the login form posts a username and password to
 * {@code /admin/login}. Spring Security calls {@link #loadUserByUsername}, then compares the typed
 * password with the stored hash using the {@code PasswordEncoder} from {@code SecurityConfig}. We
 * never compare passwords ourselves. Because this class is the only {@link UserDetailsService} bean,
 * Spring Boot wires it in automatically.
 *
 * <p>A deactivated account is returned as "disabled", so Spring Security refuses it. The login
 * page shows the same generic "sign-in failed" message for every kind of failure, so it doesn't
 * reveal which usernames exist.
 */
@Service
public class AccountUserDetailsService implements UserDetailsService {

    /**
     * Request attribute holding the password hash that is being checked during sign-in, so
     * {@link PasswordFingerprintLoginSuccessHandler} can fingerprint exactly that password. Lives
     * only for the one sign-in request, on the server; never sent to the browser.
     */
    static final String AUTHENTICATED_PASSWORD_HASH = "soarin.authenticatedPasswordHash";

    private final AdminAccountRepository accounts;

    public AccountUserDetailsService(AdminAccountRepository accounts) {
        this.accounts = accounts;
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        AdminAccount account = accounts.findByUsername(AdminAccount.normalizeUsername(username))
                .orElseThrow(() -> new UsernameNotFoundException("No such account"));
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        if (request != null) {
            request.setAttribute(AUTHENTICATED_PASSWORD_HASH, account.getPasswordHash(), RequestAttributes.SCOPE_REQUEST);
        }
        return User.withUsername(account.getUsername())
                .password(account.getPasswordHash())
                .authorities(account.getRole().authority())
                .disabled(!account.isActive())
                .build();
    }
}
