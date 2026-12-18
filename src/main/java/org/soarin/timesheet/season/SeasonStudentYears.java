package org.soarin.timesheet.season;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

/**
 * A student's years of service <b>frozen for one season</b> (issue #48), table
 * {@code season_student_years} (V15).
 *
 * <h2>Why freeze it?</h2>
 * Years of service changes once a year when an admin presses "Advance years of service". Say a
 * student is in year 1 during the off-season, and Advance is pressed in January. Their off-season
 * result must still be judged against the <em>year 1</em> hours - otherwise the qualification
 * report (issue #49) would suddenly ask them for the year 2 hours. So each season remembers the
 * number each student had while it was running.
 *
 * <h2>When it's recorded</h2>
 * See {@link SeasonYearsService}: while a season is active, every active student gets a row (at
 * the season's start, or when they're added later). A row whose number is {@code null} ("Not set"
 * at the time) is filled in once the student's years of service is set. Admins can correct any row
 * on the season's "Years of service" page ({@link #correctedBy} then records who).
 *
 * <p>FERPA: this is student data (admin area only). It holds only internal ids, no names.
 */
@Entity
@Table(name = "season_student_years")
public class SeasonStudentYears {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "season_id", nullable = false, updatable = false)
    private Long seasonId;

    @Column(name = "student_id", nullable = false, updatable = false)
    private Long studentId;

    /** {@code null} = "Not set". */
    @Column(name = "years_of_service")
    private Integer yearsOfService;

    @Column(name = "frozen_at", nullable = false)
    private Instant frozenAt;

    @Column(name = "corrected_by", length = 100)
    private String correctedBy;

    @Version
    @Column(nullable = false)
    private int version;

    protected SeasonStudentYears() {
        // for JPA
    }

    SeasonStudentYears(Long seasonId, Long studentId, Integer yearsOfService, Instant frozenAt) {
        this.seasonId = seasonId;
        this.studentId = studentId;
        this.yearsOfService = yearsOfService;
        this.frozenAt = frozenAt;
    }

    /** Fills in a number that was "Not set" when the row was first recorded. */
    void fillIn(Integer years, Instant when) {
        this.yearsOfService = years;
        this.frozenAt = when;
    }

    /** An admin's correction. */
    void correct(Integer years, Instant when, String adminUsername) {
        this.yearsOfService = years;
        this.frozenAt = when;
        this.correctedBy = adminUsername;
    }

    public Long getSeasonId() {
        return seasonId;
    }

    public Long getStudentId() {
        return studentId;
    }

    public Integer getYearsOfService() {
        return yearsOfService;
    }

    public Instant getFrozenAt() {
        return frozenAt;
    }

    public String getCorrectedBy() {
        return correctedBy;
    }
}
