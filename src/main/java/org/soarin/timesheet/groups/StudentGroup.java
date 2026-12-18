package org.soarin.timesheet.groups;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;

/**
 * A group of students - e.g. "Build", "Programming", "Business". Maps to {@code student_group}
 * ({@code V5__groups_and_season.sql}).
 *
 * <p>Membership is stored on the student side ({@code Student.getGroups()}); a student can be in
 * several groups. Groups only <em>describe</em> the team: since issue #48 they no longer carry
 * required hours (V15 removed the column). Requirements come from each season's hours by years of
 * service - see {@code season.SeasonService}.
 *
 * <p>Changes go through {@link GroupService}, which validates names.
 */
@Entity
@Table(name = "student_group")
public class StudentGroup {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 60)
    private String name;

    /** Optimistic lock - see {@code AdminAccount.version}. */
    @Version
    @Column(nullable = false)
    private int version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected StudentGroup() {
        // for JPA
    }

    StudentGroup(String name) {
        this.name = Objects.requireNonNull(name);
    }

    void rename(String name) {
        this.name = Objects.requireNonNull(name);
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public int getVersion() {
        return version;
    }

    /** Groups are compared by database id (so they work in sets before/after loading). */
    @Override
    public boolean equals(Object other) {
        return other instanceof StudentGroup g && id != null && id.equals(g.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }

    @Override
    public String toString() {
        return "StudentGroup[id=" + id + ", name=" + name + "]";
    }
}
