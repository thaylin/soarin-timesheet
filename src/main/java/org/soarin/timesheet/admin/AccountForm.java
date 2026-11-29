package org.soarin.timesheet.admin;

import org.soarin.timesheet.account.AccountRole;

/**
 * The fields of the "create account" forms (first-run setup and "Add account").
 *
 * <p>Spring fills this in from the submitted form: each {@code <input name="...">} goes into the
 * setter with the same name. The real rules (username format, password length, ...) are checked
 * by {@code AccountService}, so they apply no matter which page creates the account.
 */
public class AccountForm {

    private String username;
    private String displayName;
    private String password;
    private String confirmPassword;

    /**
     * "Add account" only: ADMIN or MENTOR. Defaults to the least powerful role, so forgetting to
     * pick one never creates an admin by accident. (First-run setup ignores this - the first account
     * is always an admin.)
     */
    private AccountRole role = AccountRole.MENTOR;

    public AccountRole getRole() {
        return role;
    }

    public void setRole(AccountRole role) {
        this.role = role;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getConfirmPassword() {
        return confirmPassword;
    }

    public void setConfirmPassword(String confirmPassword) {
        this.confirmPassword = confirmPassword;
    }

    /** True if both password boxes contain the same thing. */
    public boolean passwordsMatch() {
        return password != null && password.equals(confirmPassword);
    }

    /** Clears the password fields so they are never sent back to the browser. */
    public void clearPasswords() {
        password = null;
        confirmPassword = null;
    }
}
