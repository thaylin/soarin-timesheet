package org.soarin.timesheet.forms;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Database access for {@link FormType} (Spring Data generates the implementation). */
public interface FormTypeRepository extends JpaRepository<FormType, Long> {

    /** Active forms in grid order (sort order, then name). */
    @Query("select f from FormType f where f.active = true order by f.sortOrder, lower(f.name)")
    List<FormType> findActiveInOrder();

    /** Every form (active first), for the management page. */
    @Query("select f from FormType f order by f.active desc, f.sortOrder, lower(f.name)")
    List<FormType> findAllInOrder();

    @Query("select f from FormType f where lower(f.name) = lower(:name)")
    Optional<FormType> findByNameIgnoreCase(@Param("name") String name);
}
