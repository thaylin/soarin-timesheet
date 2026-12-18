/**
 * The team's branding: name (shown in capitals), FIRST team number, banner colours and logo.
 *
 * <ul>
 *   <li>{@link org.soarin.timesheet.branding.BrandingService} - reads, validates and saves it all.</li>
 *   <li>{@link org.soarin.timesheet.branding.BrandingController} - the public {@code /branding/...}
 *       URLs: {@code theme.css} (the colours), {@code logo.png}, and {@code info} (JSON for the kiosk).</li>
 *   <li>{@link org.soarin.timesheet.branding.BannerColours} - allowed colour codes and the contrast check.</li>
 *   <li>{@link org.soarin.timesheet.branding.TeamLogoProcessing} - shrinks the uploaded logo, keeps
 *       transparency, strips metadata (reusing {@code photos.SafeImageDecoder}).</li>
 * </ul>
 * The admin page for it is {@code admin.SettingsAdminController} / {@code templates/admin/settings.html}.
 */
package org.soarin.timesheet.branding;
