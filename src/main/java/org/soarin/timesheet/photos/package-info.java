/**
 * Optional profile pictures for students and mentors - admin role only, never the kiosk or mentor
 * logins. {@link org.soarin.timesheet.photos.PhotoService} validates, shrinks and re-encodes every
 * upload (stripping metadata such as GPS location) and stores only the small JPEG, in the database
 * so backups include it.
 */
package org.soarin.timesheet.photos;
