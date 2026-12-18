package org.soarin.timesheet.student;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * One press of the admin "Advance years of service" button (issue #47), from the
 * {@code years_of_service_advance} table ({@code V14__years_of_service_and_grade_level.sql}).
 *
 * <p>Why keep this at all? Three reasons, all from the decision brief:
 * <ul>
 *   <li>The page can say "Last advanced on 1 Sep 2026 by chris", and warn if someone presses it
 *       again within 6 months - the most likely mistake is pressing it twice.</li>
 *   <li>"Undo last advance" must subtract 1 from <em>exactly</em> the students that press changed,
 *       not from everyone - students added since then were never advanced. So the ids of the
 *       changed students are kept in {@link #getStudentIds()}.</li>
 *   <li>Accountability: who pressed it and when. (Like every log in this app, the server log only
 *       records the admin's username and a count - no student names or IDs.)</li>
 * </ul>
 *
 * <p>{@code @ElementCollection} + {@code @CollectionTable}: a plain set of numbers stored in its
 * own small table ({@code years_of_service_advance_student}, one row per student). JPA saves and
 * loads it together with this row, so we don't need a separate entity class for it. It is loaded
 * lazily (only when read, inside a transaction).
 */
@Entity
@Table(name = "years_of_service_advance")
public class YearsOfServiceAdvance {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "advanced_at", nullable = false, updatable = false)
    private Instant advancedAt;

    /** Username of the admin who pressed the button. */
    @Column(name = "advanced_by", nullable = false, length = 100, updatable = false)
    private String advancedBy;

    @Column(name = "students_changed", nullable = false, updatable = false)
    private int studentsChanged;

    @Column(name = "undone_at")
    private Instant undoneAt;

    @Column(name = "undone_by", length = 100)
    private String undoneBy;

    @ElementCollection
    @CollectionTable(name = "years_of_service_advance_student", joinColumns = @JoinColumn(name = "advance_id"))
    @Column(name = "student_id", nullable = false)
    private Set<Long> studentIds = new HashSet<>();

    protected YearsOfServiceAdvance() {
        // for JPA
    }

    YearsOfServiceAdvance(Instant advancedAt, String advancedBy, Collection<Long> studentIds) {
        this.advancedAt = advancedAt;
        this.advancedBy = advancedBy;
        this.studentIds.addAll(studentIds);
        this.studentsChanged = studentIds.size();
    }

    void markUndone(Instant when, String who) {
        this.undoneAt = when;
        this.undoneBy = who;
    }

    public Long getId() {
        return id;
    }

    public Instant getAdvancedAt() {
        return advancedAt;
    }

    public String getAdvancedBy() {
        return advancedBy;
    }

    public int getStudentsChanged() {
        return studentsChanged;
    }

    /** When it was undone, or {@code null} if it still stands. */
    public Instant getUndoneAt() {
        return undoneAt;
    }

    public String getUndoneBy() {
        return undoneBy;
    }

    public boolean isUndone() {
        return undoneAt != null;
    }

    /** Internal ids of the students this press changed (read-only). */
    public Set<Long> getStudentIds() {
        return Collections.unmodifiableSet(studentIds);
    }

    /** Deliberately omits the student ids so a stray log statement can't list them. */
    @Override
    public String toString() {
        return "YearsOfServiceAdvance[id=" + id + "]";
    }
}
