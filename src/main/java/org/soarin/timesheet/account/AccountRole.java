package org.soarin.timesheet.account;

/**
 * What an admin-area account is allowed to do.
 *
 * <p>Spring Security calls these "roles". An account with role {@code ADMIN} gets the authority
 * {@code ROLE_ADMIN}, which is what {@code SecurityConfig} checks with {@code hasRole("ADMIN")}.
 *
 * <table>
 *   <caption>Roles</caption>
 *   <tr><th>Role</th><th>Can</th></tr>
 *   <tr><td>ADMIN</td><td>Everything: students, timesheet corrections, reports and CSV downloads, accounts.</td></tr>
 *   <tr><td>MENTOR</td><td>Look only: dashboard, student list, timesheets and history, review queue,
 *       report pages; change their own password. No changes, no CSV downloads, no accounts.</td></tr>
 * </table>
 *
 * <p>The exact list of pages mentors may open is {@code SecurityConfig.MENTOR_READABLE_PAGES};
 * templates hide admin-only buttons with {@code sec:authorize="hasRole('ADMIN')"}.
 */
public enum AccountRole {

    /** Full access. */
    ADMIN,

    /** Read-only access to students, timesheets and reports. */
    MENTOR;

    /** The Spring Security authority name for this role, e.g. {@code ROLE_ADMIN}. */
    public String authority() {
        return "ROLE_" + name();
    }

    /** Human-friendly name for the admin pages. */
    public String label() {
        return this == ADMIN ? "Admin" : "Mentor (read-only)";
    }
}
