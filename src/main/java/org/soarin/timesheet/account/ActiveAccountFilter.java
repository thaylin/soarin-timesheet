package org.soarin.timesheet.account;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

/**
 * Makes deactivating an account - or changing its role - take effect <b>immediately</b>.
 *
 * <p>Normally, once you're signed in, Spring Security trusts your session (including the role it
 * had at sign-in) until it expires. That would let a just-deactivated admin keep working for up
 * to 30 minutes, or an admin who was just made a mentor keep admin rights. This filter re-checks
 * the account on every admin-area request (one quick database lookup) and, if it no longer
 * exists, has been deactivated, or now has a different role, ends the session and sends the
 * browser to the login page. (After a role change they simply sign in again with the new role.)
 *
 * <p><b>Password changes end other sessions too.</b> When an admin resets someone's password -
 * usually because the account may have been misused - any session already signed in with the old
 * password must stop working, or whoever has it could carry on indefinitely just by staying
 * active. So each session remembers a fingerprint (a SHA-256 of the stored password hash - never
 * the password), taken at the moment of signing in from the exact hash that was checked
 * ({@link PasswordFingerprintLoginSuccessHandler}); if the stored hash later differs, the session
 * is ended with "your password was changed". (A session that somehow has no fingerprint - only
 * possible for sessions that didn't come through the login form - learns the current one.) After changing your <em>own</em> password,
 * {@link #rememberNewPassword} lets your current session pick up the new fingerprint, so you stay
 * signed in there.
 *
 * <p>Added to the chain in {@code SecurityConfig}; deliberately not a {@code @Component}.
 */
public class ActiveAccountFilter extends OncePerRequestFilter {

    private final AdminAccountRepository accounts;

    public ActiveAccountFilter(AdminAccountRepository accounts) {
        this.accounts = accounts;
    }

    /** Only admin-area requests are checked; the kiosk is never slowed down by this. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // UrlPathHelper gives the path inside the app reliably (getServletPath() can be empty).
        return !UrlPathHelper.defaultInstance.getPathWithinApplication(request).startsWith("/admin");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean signedIn = auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken);
        if (signedIn) {
            Optional<AdminAccount> account = accounts.findByUsername(AdminAccount.normalizeUsername(auth.getName()));
            if (account.isEmpty() || !account.get().isActive()) {
                signOut(request, response, "deactivated");
                return;
            }
            if (!hasAuthority(auth, account.get().getRole().authority())) {
                signOut(request, response, "roleChanged");
                return;
            }
            HttpSession session = request.getSession(false);
            if (session != null) {
                String current = fingerprint(account.get().getPasswordHash());
                Object remembered = session.getAttribute(PASSWORD_FINGERPRINT);
                if (remembered == null) {
                    session.setAttribute(PASSWORD_FINGERPRINT, current);
                } else if (!remembered.equals(current)) {
                    signOut(request, response, "passwordChanged");
                    return;
                }
            }
        }
        chain.doFilter(request, response);
    }

    /** Session attribute holding the password fingerprint this session signed in with. */
    static final String PASSWORD_FINGERPRINT = "soarin.passwordFingerprint";

    /**
     * Call after someone changes their OWN password, so the session they did it from learns the
     * new fingerprint on its next request instead of being signed out.
     */
    public static void rememberNewPassword(HttpSession session) {
        if (session != null) {
            session.removeAttribute(PASSWORD_FINGERPRINT);
        }
    }

    /** Records the password (hash) this session signed in with. Called while signing in. */
    static void rememberPasswordUsed(HttpSession session, String passwordHash) {
        if (session != null && passwordHash != null) {
            session.setAttribute(PASSWORD_FINGERPRINT, fingerprint(passwordHash));
        }
    }

    private static String fingerprint(String passwordHash) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(String.valueOf(passwordHash).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available in Java", e);
        }
    }

    private static boolean hasAuthority(Authentication auth, String authority) {
        for (GrantedAuthority granted : auth.getAuthorities()) {
            if (authority.equals(granted.getAuthority())) {
                return true;
            }
        }
        return false;
    }

    private static void signOut(HttpServletRequest request, HttpServletResponse response, String reason)
            throws IOException {
        SecurityContextHolder.clearContext();
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        response.sendRedirect(request.getContextPath() + "/admin/login?" + reason);
    }
}
