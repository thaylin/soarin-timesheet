package org.soarin.timesheet.student;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Database access for {@link Student}.
 *
 * <p><b>How Spring Data repositories work:</b> this is only an interface - there is no class
 * implementing it in our code. At startup Spring Data generates the implementation. By extending
 * {@link JpaRepository} we get {@code save}, {@code findById}, {@code findAll}, {@code count},
 * {@code delete}, etc. for free. Extra queries are added either by naming a method following
 * Spring Data's conventions (e.g. {@code findByStudentNumber(String)}), or with an explicit
 * {@code @Query} in JPQL (a SQL-like language that uses Java class/field names rather than
 * table/column names), as below.
 *
 * <p><b>FERPA:</b> the roster queries ({@link #search}, {@link #findByStudentNumber}) are for the
 * password-protected admin area only. Never call them from the kiosk package.
 */
public interface StudentRepository extends JpaRepository<Student, Long> {

    /**
     * Looks up an active student by normalized ID and row-locks it for the rest of the
     * transaction, so two near-simultaneous scans for the same student are serialized.
     *
     * <p>{@code @Lock(PESSIMISTIC_WRITE)} makes the generated SQL end with {@code FOR UPDATE}:
     * any other transaction that tries to lock the same row waits until ours commits. It must be
     * called inside a {@code @Transactional} method (the lock is released when that ends).
     *
     * @param studentNumber an ID already passed through {@link Student#normalizeStudentNumber(String)}
     * @return the student, or empty if there's no <em>active</em> student with that ID
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Student s where s.studentNumber = :studentNumber and s.active = true")
    Optional<Student> findActiveByStudentNumberForUpdate(@Param("studentNumber") String studentNumber);

    /**
     * Loads a student by internal id and row-locks it ({@code SELECT ... FOR UPDATE}) until the
     * transaction ends. Admin timesheet corrections take this lock, the same one the kiosk takes
     * when scanning, so a correction and a scan for the same student can never interleave.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Student s where s.id = :id")
    Optional<Student> findByIdForUpdate(@Param("id") Long id);

    /**
     * Ids of ACTIVE people (students or mentors) whose "first last" name is exactly
     * {@code fullName}, ignoring capitals and extra spaces. {@code fullName} must already be
     * lower-case with single spaces (see {@code KioskService.normalizeFullName}).
     * <p>
     * The <em>stored</em> name gets the same treatment here (runs of spaces/tabs become one space,
     * trimmed, lower-cased): names typed into the admin pages or a CSV can contain double spaces
     * ("Mary&nbsp;&nbsp;Ann"). Without this, such a person could never sign in by name - and the
     * "is the name unique?" check could miss them and sign in a different "Mary Ann Smith".
     * It's plain SQL ({@code nativeQuery}) because {@code regexp_replace} is a PostgreSQL function;
     * the {@code 'g'} flag means "replace every match", not just the first.
     * <p>
     * <b>FERPA:</b> used only by the kiosk's name entry, which acts only when there is exactly one
     * match, and never says how many there were. Never use it to show or suggest names.
     */
    @Query(nativeQuery = true, value = """
            select s.id from student s
            where s.active
              and lower(btrim(regexp_replace(s.first_name || ' ' || s.last_name, '\\s+', ' ', 'g'))) = :fullName
            """)
    List<Long> findActiveIdsByFullName(@Param("fullName") String fullName);

    /** Any student (active or not) with this normalized ID. Admin use only. */
    Optional<Student> findByStudentNumber(String studentNumber);

    /**
     * A student with their groups loaded ({@code @EntityGraph} tells JPA to fetch {@code groups} in
     * the same query), so pages can show the group checkboxes after the transaction ends.
     */
    @EntityGraph(attributePaths = "groups")
    Optional<Student> findWithGroupsById(Long id);

    /**
     * The <b>students</b> in a group: active first, then by last name, first name.
     *
     * <p>Since issue #46 mentors can be in groups too (as "group mentors"), so this query filters
     * to {@code PersonKind.STUDENT}. Everything that means "the group's members" - the Members table,
     * the forms grid's group filter - wants students only. Mentors come from {@link #findMentorsOfGroup}.
     * (In JPQL an enum constant is written with its full class name, as below.)
     */
    @Query("""
            select s from Student s join s.groups g
            where g.id = :groupId and s.kind = org.soarin.timesheet.student.PersonKind.STUDENT
            order by s.active desc, lower(s.lastName), lower(s.firstName)
            """)
    List<Student> findMembersOfGroup(@Param("groupId") Long groupId);

    /**
     * The <b>mentors</b> assigned to a group (issue #46): active first, then by last name, first name.
     * Group mentors are shown on the group pages only; they never get a requirement.
     */
    @Query("""
            select s from Student s join s.groups g
            where g.id = :groupId and s.kind = org.soarin.timesheet.student.PersonKind.MENTOR
            order by s.active desc, lower(s.lastName), lower(s.firstName)
            """)
    List<Student> findMentorsOfGroup(@Param("groupId") Long groupId);

    /**
     * Every <em>active</em> mentor who is in at least one group, as rows of {@code [groupId, Student]},
     * sorted by mentor name. Used to print a "Mentors: ..." line per group on the Groups list in
     * one query (instead of one query per group).
     */
    @Query("""
            select g.id, s from Student s join s.groups g
            where s.active = true and s.kind = org.soarin.timesheet.student.PersonKind.MENTOR
            order by lower(s.lastName), lower(s.firstName)
            """)
    List<Object[]> findActiveMentorsByGroup();

    /**
     * The group names of the given people, as rows of {@code [personId, groupName]} sorted by group
     * name. Used by list pages (Students, Mentors) to show a "Groups" column (issue #36).
     *
     * <p>Why not just call {@code student.getGroups()} in the page? {@code groups} is loaded lazily,
     * and this app turns "open session in view" off ({@code spring.jpa.open-in-view: false}), so the
     * database session is already closed when the HTML is drawn - reading a lazy collection there
     * would fail. One extra query for the whole page is also much cheaper than one per row.
     */
    @Query("""
            select s.id, g.name from Student s join s.groups g
            where s.id in :ids
            order by lower(g.name)
            """)
    List<Object[]> findGroupNamesOf(@Param("ids") Collection<Long> ids);

    /**
     * Every active student with their groups loaded in the same query ({@code left join fetch}
     * includes students in no group). {@code distinct} removes the duplicate rows the join creates.
     */
    @Query("""
            select distinct s from Student s left join fetch s.groups
            where s.active = true and s.kind = org.soarin.timesheet.student.PersonKind.STUDENT
            """)
    List<Student> findActiveWithGroups();

    /** How many people of this kind can currently sign in (admin dashboard). */
    long countByActiveTrueAndKind(PersonKind kind);

    /**
     * Every active person of this kind (no groups loaded). Used by "Advance years of service"
     * ({@code YearsOfServiceService}), which changes active students only.
     */
    List<Student> findByActiveTrueAndKind(PersonKind kind);

    /**
     * How many active students have years of service "Not set" - the Students list shows a
     * reminder with this number after the v2.0.0 update, until everyone is filled in.
     */
    long countByActiveTrueAndKindAndYearsOfServiceIsNull(PersonKind kind);

    /**
     * Admin search, sorted by last name then first name.
     *
     * @param kind         students or mentors (they're listed separately everywhere)
     * @param activeStates which to include: {@code [true]} = active only,
     *                     {@code [false]} = inactive only, {@code [true, false]} = everyone
     * @param namePattern  a lower-case SQL LIKE pattern for names, e.g. {@code %ada%}
     *                     ({@code %} matches anything); use {@code %} to match all
     * @param idPattern    an upper-case LIKE pattern for the student ID
     */
    @Query("""
            select s from Student s
            where s.kind = :kind
              and s.active in :activeStates
              and (lower(s.firstName) like :namePattern escape '\\'
                   or lower(s.lastName) like :namePattern escape '\\'
                   or lower(concat(s.firstName, ' ', s.lastName)) like :namePattern escape '\\'
                   or s.studentNumber like :idPattern escape '\\')
            order by lower(s.lastName), lower(s.firstName)
            """)
    List<Student> search(@Param("kind") PersonKind kind,
                         @Param("activeStates") Collection<Boolean> activeStates,
                         @Param("namePattern") String namePattern,
                         @Param("idPattern") String idPattern);
}
