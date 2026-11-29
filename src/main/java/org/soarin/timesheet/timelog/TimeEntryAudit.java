package org.soarin.timesheet.timelog;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;

/**
 * One line of history: an admin added, edited, deleted or confirmed a time entry. Maps to the
 * {@code time_entry_audit} table ({@code db/migration/V4__time_entry_audit.sql}).
 *
 * <p>Audit rows are <b>write-once</b>: there are no setters, and nothing in the app updates or
 * deletes them. They're created only by {@link TimesheetCorrectionService}.
 *
 * <p>Only the student's internal id is stored (not the name), and {@link #toString()} prints no
 * personal data.
 */
@Entity
@Table(name = "time_entry_audit")
public class TimeEntryAudit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Not a foreign key, so the history survives if the entry is later deleted. */
    @Column(name = "time_entry_id", nullable = false, updatable = false)
    private Long timeEntryId;

    @Column(name = "student_id", nullable = false, updatable = false)
    private Long studentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private AuditAction action;

    @Column(name = "old_signed_in_at", updatable = false)
    private Instant oldSignedInAt;

    @Column(name = "old_signed_out_at", updatable = false)
    private Instant oldSignedOutAt;

    @Column(name = "new_signed_in_at", updatable = false)
    private Instant newSignedInAt;

    @Column(name = "new_signed_out_at", updatable = false)
    private Instant newSignedOutAt;

    @Column(nullable = false, length = 500, updatable = false)
    private String reason;

    @Column(name = "admin_username", nullable = false, length = 50, updatable = false)
    private String adminUsername;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected TimeEntryAudit() {
        // for JPA
    }

    /**
     * @param before the entry's times before the change, or null for {@link AuditAction#ADDED}
     * @param after  the entry's times after the change, or null for {@link AuditAction#DELETED}
     */
    TimeEntryAudit(long timeEntryId, long studentId, AuditAction action,
                   Times before, Times after, String reason, String adminUsername, Instant at) {
        this.timeEntryId = timeEntryId;
        this.studentId = studentId;
        this.action = Objects.requireNonNull(action);
        if (before != null) {
            this.oldSignedInAt = before.signedInAt();
            this.oldSignedOutAt = before.signedOutAt();
        }
        if (after != null) {
            this.newSignedInAt = after.signedInAt();
            this.newSignedOutAt = after.signedOutAt();
        }
        this.reason = Objects.requireNonNull(reason);
        this.adminUsername = Objects.requireNonNull(adminUsername);
        this.createdAt = Objects.requireNonNull(at);
    }

    /** A snapshot of an entry's two times (sign-out may be null = still signed in). */
    public record Times(Instant signedInAt, Instant signedOutAt) {

        static Times of(TimeEntry entry) {
            return new Times(entry.getSignedInAt(), entry.getSignedOutAt());
        }
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public Long getId() {
        return id;
    }

    public Long getTimeEntryId() {
        return timeEntryId;
    }

    public Long getStudentId() {
        return studentId;
    }

    public AuditAction getAction() {
        return action;
    }

    public Instant getOldSignedInAt() {
        return oldSignedInAt;
    }

    public Instant getOldSignedOutAt() {
        return oldSignedOutAt;
    }

    public Instant getNewSignedInAt() {
        return newSignedInAt;
    }

    public Instant getNewSignedOutAt() {
        return newSignedOutAt;
    }

    public String getReason() {
        return reason;
    }

    public String getAdminUsername() {
        return adminUsername;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    @Override
    public String toString() {
        return "TimeEntryAudit[id=" + id + ", entry=" + timeEntryId + ", action=" + action + "]";
    }
}
