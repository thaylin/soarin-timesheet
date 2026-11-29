package org.soarin.timesheet.notices;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

/**
 * A short message shown on the kiosk when one person signs in, stored in {@code student_notice}
 * ({@code V9__kiosk_notices.sql}). Students and mentors can both have one; there's at most one per
 * person, so the person's id is the primary key. Created and changed only through
 * {@link NoticeService}.
 */
@Entity
@Table(name = "student_notice")
public class StudentNotice {

    @Id
    @Column(name = "student_id")
    private Long studentId;

    @Column(nullable = false, length = NoticeService.MAX_LENGTH)
    private String message;

    @Column(name = "show_once", nullable = false)
    private boolean showOnce;

    /** Last shop day (New York date) to show it on; {@code null} = no end date. */
    @Column(name = "show_until")
    private LocalDate showUntil;

    @Column(name = "set_by", nullable = false, length = 50)
    private String setBy;

    @Column(name = "set_at", nullable = false)
    private Instant setAt;

    /** Optimistic lock - see the migration for why the kiosk relies on it. */
    @Version
    private int version;

    protected StudentNotice() {
        // for JPA
    }

    StudentNotice(Long studentId) {
        this.studentId = Objects.requireNonNull(studentId);
    }

    void replace(String message, boolean showOnce, LocalDate showUntil, String setBy, Instant setAt) {
        this.message = Objects.requireNonNull(message);
        this.showOnce = showOnce;
        this.showUntil = showUntil;
        this.setBy = setBy;
        this.setAt = setAt;
    }

    /** True if {@code today} is after the last day it should be shown. */
    boolean expiredOn(LocalDate today) {
        return showUntil != null && today.isAfter(showUntil);
    }

    public Long getStudentId() {
        return studentId;
    }

    public String getMessage() {
        return message;
    }

    public boolean isShowOnce() {
        return showOnce;
    }

    public LocalDate getShowUntil() {
        return showUntil;
    }

    public String getSetBy() {
        return setBy;
    }

    public Instant getSetAt() {
        return setAt;
    }

    public int getVersion() {
        return version;
    }

    /** Never prints the message (it's about a student). */
    @Override
    public String toString() {
        return "StudentNotice[student=" + studentId + ", showOnce=" + showOnce + ", until=" + showUntil + "]";
    }
}
