/**
 * The password-protected admin web pages (everything under {@code /admin}).
 *
 * <p>These are "classic" server-rendered pages: each controller method fills a {@code Model} and
 * returns the name of a Thymeleaf template in {@code src/main/resources/templates/admin/}, which
 * Spring turns into HTML. There's no JavaScript framework to learn or build.
 *
 * <ul>
 *   <li>{@link org.soarin.timesheet.admin.AdminLoginController}, {@link org.soarin.timesheet.admin.AdminSetupController}
 *       - sign-in page and the one-time first-run setup.</li>
 *   <li>{@link org.soarin.timesheet.admin.AdminHomeController} - the dashboard.</li>
 *   <li>{@link org.soarin.timesheet.admin.StudentAdminController} - roster: list, add, edit,
 *       deactivate, CSV import.</li>
 *   <li>{@link org.soarin.timesheet.admin.AccountAdminController} - admin accounts and passwords.</li>
 * </ul>
 *
 * <p>Controllers here stay thin: they translate between web forms and the services in the
 * {@code student} and {@code account} packages, where the real rules live. Every URL under
 * {@code /admin} is protected automatically by {@code SecurityConfig}.
 *
 * <p>Adding a new admin section (e.g. timesheet corrections)? Add a controller here, templates
 * under {@code templates/admin/<section>/}, a link in {@code templates/admin/fragments.html}, and a
 * card on {@code templates/admin/home.html}.
 */
package org.soarin.timesheet.admin;
