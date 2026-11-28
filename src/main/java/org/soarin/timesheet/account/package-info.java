/**
 * Admin-area accounts and sign-in: who can log in, how passwords are checked and stored, and
 * the protections around signing in.
 *
 * <ul>
 *   <li>{@link org.soarin.timesheet.account.AdminAccount} / {@link org.soarin.timesheet.account.AdminAccountRepository}
 *       - the {@code admin_account} table.</li>
 *   <li>{@link org.soarin.timesheet.account.AccountService} - first-run setup, creating accounts,
 *       passwords, activation, and the safety rules around them.</li>
 *   <li>{@link org.soarin.timesheet.account.AccountUserDetailsService} - how Spring Security finds an
 *       account at sign-in.</li>
 *   <li>{@link org.soarin.timesheet.account.LoginAttemptService}, {@link org.soarin.timesheet.account.LoginThrottleFilter},
 *       {@link org.soarin.timesheet.account.LoginEvents} - lock-out after repeated wrong passwords.</li>
 *   <li>{@link org.soarin.timesheet.account.ActiveAccountFilter} - deactivation takes effect immediately.</li>
 * </ul>
 *
 * <p>The URL rules that use all of this live in {@code config/SecurityConfig}. Students never
 * have accounts.
 */
package org.soarin.timesheet.account;
