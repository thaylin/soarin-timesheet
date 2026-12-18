package org.soarin.timesheet.season;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** Database access for {@link SeasonStudentYears} (frozen years of service per season). */
public interface SeasonStudentYearsRepository extends JpaRepository<SeasonStudentYears, Long> {

    List<SeasonStudentYears> findBySeasonId(Long seasonId);

    Optional<SeasonStudentYears> findBySeasonIdAndStudentId(Long seasonId, Long studentId);
}
