package org.soarin.timesheet.account;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * The rules every admin password must follow.
 *
 * <p>Following current NIST guidance (SP 800-63B), we ask for <b>length</b> rather than
 * "must contain a symbol and a digit" rules: a long passphrase such as
 * {@code "robots build better on saturdays"} is both easier to remember and harder to guess.
 *
 * <ul>
 *   <li>At least {@value #MIN_LENGTH} characters.</li>
 *   <li>At most {@value #MAX_BYTES} bytes - BCrypt (the hashing algorithm) ignores anything past
 *       72 bytes, and Spring Security refuses longer input, so we stop well before that.</li>
 *   <li>Not the same as the username.</li>
 * </ul>
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 12;
    public static final int MAX_BYTES = 64;

    private PasswordPolicy() {
    }

    /**
     * Checks a proposed password.
     *
     * @return a message explaining the problem, or empty if the password is acceptable
     */
    public static Optional<String> problemWith(String password, String username) {
        if (password == null || password.codePointCount(0, password.length()) < MIN_LENGTH) {
            return Optional.of("Password must be at least " + MIN_LENGTH + " characters. A short phrase works well.");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            return Optional.of("Password is too long (maximum " + MAX_BYTES + " characters).");
        }
        if (username != null && password.strip().equalsIgnoreCase(username.strip())) {
            return Optional.of("Password can't be the same as the username.");
        }
        return Optional.empty();
    }
}
