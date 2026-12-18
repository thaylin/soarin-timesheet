package org.soarin.timesheet.student;

/**
 * Announced (with Spring's {@code ApplicationEventPublisher}) whenever a new <b>student</b> is
 * added - on the Add student form or by the CSV import. Not for mentors.
 *
 * <p>Other features listen for it instead of {@code StudentService} calling them directly, so the
 * student package doesn't need to know about them. Today the season feature uses it to freeze the
 * newcomer's years of service for the active season ({@code SeasonYearsService}, issue #48).
 *
 * <p>Listeners marked {@code @EventListener} run straight away, inside the same database
 * transaction as the save - so if a listener fails, the student isn't added either.
 *
 * @param studentId the new student's internal id (no names or IDs: events can end up in logs)
 */
public record StudentAddedEvent(long studentId) {
}
