package org.soarin.timesheet.qualification;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

/**
 * An admin's decision that one student may - or may not - compete in one competition season,
 * whatever their off-season hours say (issue #49). Table {@code compete_decision} (V16).
 *
 * <p>Used for new members who joined after the off-season (they never had the chance to do its
 * hours), and for any other exception. It records <b>who</b> decided and <b>when</b>, and a
 * {@link CompeteReason fixed reason} - never free text.
 *
 * <p>FERPA: part of the student's education record. Admin area only; never on the kiosk, in URLs
 * or in logs. {@link #toString()} prints only the internal id.
 */
@Entity
@Table(name = "compete_decision")
public class CompeteDecision {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The competition season (internal id). */
    @Column(name = "season_id", nullable = false, updatable = false)
    private Long seasonId;

    @Column(name = "student_id", nullable = false, updatable = false)
    private Long studentId;

    @Column(name = "may_compete", nullable = false)
    private boolean mayCompete;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private CompeteReason reason;

    @Column(name = "decided_by", nullable = false, length = 100)
    private String decidedBy;

    @Column(name = "decided_at", nullable = false)
    private Instant decidedAt;

    /** Optimistic lock: two admins deciding for the same student at once can't overwrite silently. */
    @Version
    @Column(nullable = false)
    private int version;

    protected CompeteDecision() {
        // for JPA
    }

    CompeteDecision(Long seasonId, Long studentId) {
        this.seasonId = seasonId;
        this.studentId = studentId;
    }

    void decide(boolean mayCompete, CompeteReason reason, String adminUsername, Instant when) {
        this.mayCompete = mayCompete;
        this.reason = reason;
        this.decidedBy = adminUsername;
        this.decidedAt = when;
    }

    public Long getSeasonId() {
        return seasonId;
    }

    public Long getStudentId() {
        return studentId;
    }

    public boolean isMayCompete() {
        return mayCompete;
    }

    public CompeteReason getReason() {
        return reason;
    }

    public String getDecidedBy() {
        return decidedBy;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }

    @Override
    public String toString() {
        return "CompeteDecision[id=" + id + "]";
    }
}
