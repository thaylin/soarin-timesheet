package org.soarin.timesheet.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

/**
 * An adult who can sign in to the admin area. Maps to the {@code admin_account} table
 * ({@code db/migration/V2__admin_accounts.sql}).
 *
 * <p><b>Passwords:</b> this class only ever holds the <em>hash</em> of a password, produced by
 * Spring Security's {@code PasswordEncoder}. The plain password is never stored or logged. To
 * check or change a password, go through {@link AccountService}.
 *
 * <p>Accounts are normally deactivated rather than deleted. An admin <em>can</em> delete an account
 * that is already deactivated ({@code AccountService.deleteAccount}, issue #37); history still says
 * who did something because it stores the username as text, and the deleted username is "retired"
 * ({@code V13__retired_usernames.sql}) so it can never be given to someone else.
 */
@Entity
@Table(name = "admin_account")
public class AdminAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Sign-in name, always lower-case (see {@link #normalizeUsername(String)}). */
    @Column(nullable = false, unique = true, length = 50)
    private String username;

    @Column(name = "display_name", nullable = false, length = 100)
    private String displayName;

    /** e.g. {@code {bcrypt}$2a$10$...} - never the password itself. */
    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AccountRole role = AccountRole.ADMIN;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    /**
     * Optimistic lock (added in {@code V3__optimistic_locking.sql}).
     *
     * <p>Hibernate adds 1 on every update and only writes the row if the version is still the
     * one it loaded. So if someone deactivates this account while another request is changing
     * its password, the slower save fails instead of writing the old {@code active = true} back
     * over the deactivation. Never set this field yourself. (Same idea as {@code TimeEntry.version}.)
     */
    @Version
    @Column(nullable = false)
    private int version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AdminAccount() {
        // for JPA
    }

    /**
     * Creates a new account. Use {@link AccountService#createAccount} rather than calling this
     * directly - the service validates the username/password and hashes the password.
     */
    AdminAccount(String username, String displayName, String passwordHash, AccountRole role) {
        this.username = normalizeUsername(username);
        this.displayName = Objects.requireNonNull(displayName).strip();
        this.passwordHash = Objects.requireNonNull(passwordHash);
        this.role = Objects.requireNonNull(role);
    }

    /** Canonical form of a username: trimmed and lower-case, so sign-in isn't case-sensitive. */
    public static String normalizeUsername(String raw) {
        return raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
    }

    void changePasswordHash(String newHash) {
        this.passwordHash = Objects.requireNonNull(newHash);
    }

    void setDisplayName(String displayName) {
        this.displayName = Objects.requireNonNull(displayName).strip();
    }

    void setRole(AccountRole role) {
        this.role = Objects.requireNonNull(role);
    }

    void setActive(boolean active) {
        this.active = active;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public String getUsername() {
        return username;
    }

    public String getDisplayName() {
        return displayName;
    }

    /** Package-private: only the account package (sign-in and password changes) needs the hash. */
    String getPasswordHash() {
        return passwordHash;
    }

    public AccountRole getRole() {
        return role;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getLastLoginAt() {
        return lastLoginAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    /** Never includes the password hash. */
    @Override
    public String toString() {
        return "AdminAccount[id=" + id + ", username=" + username + "]";
    }
}
