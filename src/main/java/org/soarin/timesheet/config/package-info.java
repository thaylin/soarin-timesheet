/**
 * Application-wide wiring: settings ({@link org.soarin.timesheet.config.ShopProperties}),
 * the clock and calendar beans, background scheduling, and security
 * ({@link org.soarin.timesheet.config.SecurityConfig}: which URLs are public, admin sign-in,
 * password hashing, CSRF, and browser security headers).
 *
 * <p>Keep {@code /} and {@code /api/kiosk/**} public and everything under {@code /admin} behind
 * a login. Anything else is denied by default.
 */
package org.soarin.timesheet.config;
