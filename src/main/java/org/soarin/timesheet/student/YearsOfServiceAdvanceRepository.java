package org.soarin.timesheet.student;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Database access for {@link YearsOfServiceAdvance}. The method names are Spring Data "derived
 * queries": Spring reads the name ({@code findFirst ... OrderByIdDesc}) and writes the SQL for us.
 * Ids only ever go up, so "highest id" = "most recent press".
 */
public interface YearsOfServiceAdvanceRepository extends JpaRepository<YearsOfServiceAdvance, Long> {

    /** The most recent press, undone or not. */
    Optional<YearsOfServiceAdvance> findFirstByOrderByIdDesc();

    /** The most recent press that has not been undone (used for the "pressed recently" warning). */
    Optional<YearsOfServiceAdvance> findFirstByUndoneAtIsNullOrderByIdDesc();
}
