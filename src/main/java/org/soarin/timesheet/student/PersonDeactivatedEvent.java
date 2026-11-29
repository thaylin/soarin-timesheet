package org.soarin.timesheet.student;

/**
 * Announced by {@link StudentService#setActive} when a student or mentor is <b>deactivated</b>
 * (left the team). Other parts of the app listen for it to tidy up what they hold about the
 * person - for example {@code PhotoService} deletes their profile picture.
 *
 * <p>Why an event instead of calling those services directly: the {@code student} package stays
 * independent of the features built on top of it (photos and so on depend on students, not the
 * other way round). Spring delivers it straight away, inside the same database transaction, so the
 * clean-up is saved - or cancelled - together with the deactivation.
 *
 * <p>To react to it, add a method like this to any Spring bean:
 * <pre>{@code
 * @EventListener
 * public void onDeactivated(PersonDeactivatedEvent event) { ... }
 * }</pre>
 *
 * @param personId      the student's or mentor's internal id
 * @param actorUsername the admin who deactivated them (for logs)
 */
public record PersonDeactivatedEvent(long personId, String actorUsername) {
}
