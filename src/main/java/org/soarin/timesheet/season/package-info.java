/**
 * Seasons and required shop time (issue #48).
 *
 * <ul>
 *   <li>{@link org.soarin.timesheet.season.Season}: the list of seasons (name, Off-season /
 *       Competition type, dates - never overlapping) and each season's "from year N and up" hours
 *       ({@link org.soarin.timesheet.season.HourRule}).</li>
 *   <li>{@link org.soarin.timesheet.season.SeasonYearsService}: each student's years of service
 *       <em>frozen</em> per season, so "Advance years of service" never changes an earlier season.</li>
 *   <li>{@link org.soarin.timesheet.season.SeasonService}: requirements, the Required shop time
 *       report (met / on track / behind / years of service not set), the optional kiosk progress
 *       line, and the kiosk switches stored in {@link org.soarin.timesheet.season.ShopSettings}.</li>
 * </ul>
 *
 * <p>Hours are always counted through {@code reports.ReportService}, so they match every other page.
 */
package org.soarin.timesheet.season;
