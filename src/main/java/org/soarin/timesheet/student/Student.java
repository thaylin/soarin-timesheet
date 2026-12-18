package org.soarin.timesheet.student;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.soarin.timesheet.groups.StudentGroup;

/**
 * A student on the team roster. This is an education record under FERPA: keep the set of
 * fields minimal and never expose more than {@link #kioskDisplayName()} on the kiosk.
 *
 * <p>Students are deactivated rather than deleted so their time history is preserved.
 *
 * <p>Maps to the {@code student} table created in {@code db/migration/V1__init.sql}. If you add
 * a field here you must also add the column in a <em>new</em> migration file (the app refuses to
 * start if the entity and the table don't match). Graduation year was replaced by years of
 * service and grade level in {@code V14} (issue #47). Before adding any field, ask
 * whether the app truly needs it - every extra field is more education-record data to protect.
 */
@Entity
@Table(name = "student")
public class Student {

    /** Longest student ID the kiosk accepts (matches the column size). */
    public static final int MAX_STUDENT_NUMBER_LENGTH = 32;

    /**
     * Internal database key, assigned by PostgreSQL ({@code IDENTITY}). Not the school ID, and
     * never shown to anyone - use it to link tables together.
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The school-issued ID printed on the badge barcode. Stored normalized (see {@link #normalizeStudentNumber}). */
    @Column(name = "student_number", nullable = false, unique = true, length = MAX_STUDENT_NUMBER_LENGTH)
    private String studentNumber;

    @Column(name = "first_name", nullable = false, length = 100)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 100)
    private String lastName;

    /** Lowest and highest allowed years of service (also a CHECK constraint in V14). */
    public static final int MIN_YEARS_OF_SERVICE = 1;
    public static final int MAX_YEARS_OF_SERVICE = 12;

    /**
     * How many seasons this student has been on the team, counting the current one (1 = first
     * season). {@code null} means "Not set" - shown as such on the Students list and reports so it
     * gets filled in, rather than quietly treated as some number. Admins set it; it is never
     * calculated, except that the yearly "Advance years of service" button adds 1
     * ({@link YearsOfServiceService}). Always {@code null} for mentors. (Issue #47, V14.)
     */
    @Column(name = "years_of_service")
    private Integer yearsOfService;

    /**
     * Freshman / Sophomore / Junior / Senior, or {@code null} if not set. {@code EnumType.STRING}
     * stores the constant's name ("SENIOR") rather than its position, so reordering the enum can
     * never silently change saved data. Always {@code null} for mentors. (Issue #47, V14.)
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "grade_level", length = 10)
    private GradeLevel gradeLevel;

    /** Inactive students can't sign in (the kiosk treats them as unknown) but keep their history. */
    @Column(nullable = false)
    private boolean active = true;

    /**
     * Student or mentor (added in {@code V7__mentor_time.sql}). Mentors who scan in live in this same
     * table so they reuse the kiosk, timesheets and corrections - see {@link PersonKind}. Set when
     * the row is created and never changed.
     */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10, updatable = false)
    private PersonKind kind = PersonKind.STUDENT;

    /**
     * Optimistic lock (added in {@code V3__optimistic_locking.sql}). If two admins change the same
     * student at once - say one deactivates them while the other fixes their name - the slower
     * save fails instead of writing the stale {@code active} value back. Never set it yourself.
     *
     * <p>The kiosk's row lock ({@code SELECT ... FOR UPDATE}) doesn't change this number - the
     * kiosk only reads students.
     */
    @Version
    @Column(nullable = false)
    private int version;

    /**
     * The groups this student is in (added in {@code V5__groups_and_season.sql}). Several are
     * allowed; the student's season requirement is the highest of their groups' hours.
     *
     * <p>{@code @ManyToMany} + {@code @JoinTable}: the link lives in the separate
     * {@code student_group_member} table (one row per student-group pair). It's loaded lazily -
     * only when something reads it, inside a transaction.
     */
    @ManyToMany
    @JoinTable(name = "student_group_member",
            joinColumns = @JoinColumn(name = "student_id"),
            inverseJoinColumns = @JoinColumn(name = "group_id"))
    private Set<StudentGroup> groups = new HashSet<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Student() {
        // for JPA
    }

    /** A new student (the usual case). */
    public Student(String studentNumber, String firstName, String lastName) {
        this(studentNumber, firstName, lastName, PersonKind.STUDENT);
    }

    /** A new student or mentor. */
    public Student(String studentNumber, String firstName, String lastName, PersonKind kind) {
        this.studentNumber = normalizeStudentNumber(studentNumber);
        this.firstName = firstName == null ? null : firstName.strip();
        this.lastName = lastName == null ? null : lastName.strip();
        this.kind = Objects.requireNonNull(kind);
    }

    public PersonKind getKind() {
        return kind;
    }

    /** True for mentor rows (see {@link PersonKind}). */
    public boolean isMentor() {
        return kind == PersonKind.MENTOR;
    }

    /**
     * Changes the roster details (used by the admin area and the CSV import). The student ID can
     * change too - e.g. when a badge is replaced - and their time history stays attached, because
     * time entries point at the internal {@link #getId() id}, not the student number.
     *
     * @return true if anything actually changed
     */
    public boolean updateDetails(String studentNumber, String firstName, String lastName,
                                 Integer yearsOfService, GradeLevel gradeLevel) {
        String newNumber = normalizeStudentNumber(studentNumber);
        String newFirst = firstName.strip();
        String newLast = lastName.strip();
        boolean changed = !newNumber.equals(this.studentNumber)
                || !newFirst.equals(this.firstName)
                || !newLast.equals(this.lastName)
                || !Objects.equals(yearsOfService, this.yearsOfService)
                || gradeLevel != this.gradeLevel;
        this.studentNumber = newNumber;
        this.firstName = newFirst;
        this.lastName = newLast;
        this.yearsOfService = yearsOfService;
        this.gradeLevel = gradeLevel;
        return changed;
    }

    /**
     * Canonical form of a scanned or typed ID: surrounding whitespace removed, upper-cased so a
     * scanner with caps lock on (or a hand-typed lowercase letter) still matches.
     */
    public static String normalizeStudentNumber(String raw) {
        return raw == null ? "" : raw.strip().toUpperCase(Locale.ROOT);
    }

    /**
     * First name and last initial only, e.g. "Ada L." - the most the kiosk may show (FERPA
     * data minimisation). Uses code points so a name starting with an emoji or an accented
     * letter isn't cut in half.
     */
    public String kioskDisplayName() {
        String first = firstName == null ? "" : firstName.strip();
        String last = lastName == null ? "" : lastName.strip();
        if (last.isEmpty()) {
            return first;
        }
        return first + " " + last.substring(0, last.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT) + ".";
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

    public String getStudentNumber() {
        return studentNumber;
    }

    public String getFirstName() {
        return firstName;
    }

    public String getLastName() {
        return lastName;
    }

    /** Years of service, or {@code null} for "Not set" (see the field's comment). */
    public Integer getYearsOfService() {
        return yearsOfService;
    }

    public void setYearsOfService(Integer yearsOfService) {
        this.yearsOfService = yearsOfService;
    }

    /** Grade level, or {@code null} if not set. */
    public GradeLevel getGradeLevel() {
        return gradeLevel;
    }

    public void setGradeLevel(GradeLevel gradeLevel) {
        this.gradeLevel = gradeLevel;
    }

    /** "Not set" or the number, for pages (Thymeleaf calls this as {@code s.yearsOfServiceLabel}). */
    public String getYearsOfServiceLabel() {
        return yearsOfService == null ? "Not set" : yearsOfService.toString();
    }

    /** The grade's word, or "-" if not set, for pages. */
    public String getGradeLevelLabel() {
        return gradeLevel == null ? "-" : gradeLevel.label();
    }

    public boolean isActive() {
        return active;
    }

    /**
     * When this person was added to the roster. The qualification report (issue #49) uses it to
     * spot <em>new members</em>: students added after an off-season ended never had the chance to
     * do its hours.
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /** The groups this student is in (read-only view; use {@link #setGroups} to change). */
    public Set<StudentGroup> getGroups() {
        return Collections.unmodifiableSet(groups);
    }

    /**
     * Replaces this student's groups. Use {@code StudentService}, which checks the group ids exist.
     *
     * @return true if the membership actually changed
     */
    public boolean setGroups(Collection<StudentGroup> newGroups) {
        Set<StudentGroup> replacement = new HashSet<>(newGroups);
        if (replacement.equals(groups)) {
            return false;
        }
        groups.clear();
        groups.addAll(replacement);
        return true;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    /** Deliberately omits names and IDs so a stray log statement cannot leak them. */
    @Override
    public String toString() {
        return "Student[id=" + id + "]";
    }
}
