package org.soarin.timesheet.groups;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Database access for {@link StudentGroup} (Spring Data generates the implementation). */
public interface StudentGroupRepository extends JpaRepository<StudentGroup, Long> {

    /** All groups, alphabetically (case-insensitive). */
    @Query("select g from StudentGroup g order by lower(g.name)")
    List<StudentGroup> findAllSorted();

    /** A group by name, ignoring capitalisation - used to keep names unique. */
    @Query("select g from StudentGroup g where lower(g.name) = lower(:name)")
    Optional<StudentGroup> findByNameIgnoreCase(@Param("name") String name);

    /**
     * How many <em>active</em> students are in each group, as rows of {@code [groupId, count]}.
     * Groups with no active members don't appear.
     */
    @Query("""
            select g.id, count(s) from Student s join s.groups g
            where s.active = true
            group by g.id
            """)
    List<Object[]> countActiveMembers();
}
