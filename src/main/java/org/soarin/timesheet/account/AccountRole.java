package org.soarin.timesheet.account;

/**
 * What an admin-area account is allowed to do.
 *
 * <p>Spring Security calls these "roles". An account with role {@code ADMIN} gets the
 * authority {@code ROLE_ADMIN}, which is what {@code SecurityConfig} checks with
 * {@code hasRole("ADMIN")}.
 *
 * <h2>Adding the mentor role later</h2>
 * {@link #MENTOR} already exists here and in the database check constraint, but nothing creates
 * mentor accounts yet. To turn it on:
 * <ol>
 *   <li>Let admins pick the role when creating an account ({@code AccountAdminController}).</li>
 *   <li>In {@code SecurityConfig}, allow {@code hasAnyRole("ADMIN", "MENTOR")} on read-only pages
 *       (e.g. GET {@code /admin/students}) and keep every change (POST) {@code hasRole("ADMIN")}.</li>
 *   <li>Hide edit buttons in templates with {@code sec:authorize="hasRole('ADMIN')"}.</li>
 * </ol>
 */
public enum AccountRole {

    /** Full access: students, accounts, and (later) timesheet corrections. */
    ADMIN,

    /** Reserved for a future read-only mentor role. Not granted to anyone yet. */
    MENTOR;

    /** The Spring Security authority name for this role, e.g. {@code ROLE_ADMIN}. */
    public String authority() {
        return "ROLE_" + name();
    }
}
