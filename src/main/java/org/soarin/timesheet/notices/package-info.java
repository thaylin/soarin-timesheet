/**
 * Kiosk notices: a short message an admin leaves for one student or mentor, shown on the kiosk
 * when they sign in ("Please see Mr. Lee", "Bring your safety glasses"). Optional "show once" and
 * "show until" date. {@link org.soarin.timesheet.notices.NoticeService} has all the rules; the
 * kiosk asks it for the notice inside the scan ({@code KioskService}), and the admin pages set it
 * ({@code NoticeAdminController}).
 */
package org.soarin.timesheet.notices;
