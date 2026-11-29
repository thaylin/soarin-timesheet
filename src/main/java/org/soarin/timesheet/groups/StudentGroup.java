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
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * A group of students - e.g. "Build", "Programming", "Business" - with the number of shop hours
 * each member must do during the season. Maps to {@code student_group} ({@code V5__groups_and_season.sql}).
 *
 * <p>Membership is stored on the student side ({@code Student.getGroups()}); a student can be in
 * several groups, and their requirement is the <b>highest</b> of those groups' hours (see
 * {@code SeasonService.requirementFor}).
 *
 * <p>Changes go through {@link GroupService}, which validates names and hours.
 */
@Entity
@Table(name = "student_group")
public class StudentGroup {

    /** Upper limit for a group's requirement (a sanity check against typos like 6000 instead of 60). */
    public static final BigDecimal MAX_REQUIRED_HOURS = BigDecimal.valueOf(1000);

    /** {@link #MAX_REQUIRED_HOURS} as text, for Javadoc. */
    public static final String MAX_REQUIRED_HOURS_TEXT = "1000";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 60)
    private String name;

    /** Required shop time for the season, in minutes (pages show hours). */
    @Column(name = "required_minutes", nullable = false)
    private int requiredMinutes;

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

    StudentGroup(String name, int requiredMinutes) {
        this.name = Objects.requireNonNull(name);
        this.requiredMinutes = requiredMinutes;
    }

    void update(String name, int requiredMinutes) {
        this.name = Objects.requireNonNull(name);
        this.requiredMinutes = requiredMinutes;
    }

    /** The requirement as a duration (zero = no requirement). */
    public Duration requiredTime() {
        return Duration.ofMinutes(requiredMinutes);
    }

    /** The requirement in hours, e.g. 7.50, for forms and tables. */
    public BigDecimal requiredHours() {
        return BigDecimal.valueOf(requiredMinutes).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP);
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

    public int getRequiredMinutes() {
        return requiredMinutes;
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
