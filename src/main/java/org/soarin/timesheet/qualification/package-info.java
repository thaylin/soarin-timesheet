/**
 * Competition qualification (issue #49): did each student do the off-season hours needed to take
 * part in the following competition season, plus admins' recorded "may compete" decisions.
 *
 * <p>Start with {@link org.soarin.timesheet.qualification.QualificationService}: it explains the
 * rules (season pairing, results, new members, decisions). The web page is
 * {@code admin.QualificationAdminController}; the table is {@code compete_decision} (migration V16).
 *
 * <p><b>Admins only</b> (FERPA): nothing here is readable by mentor logins or shown on the kiosk.
 */
package org.soarin.timesheet.qualification;
