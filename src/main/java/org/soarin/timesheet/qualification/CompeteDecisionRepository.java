package org.soarin.timesheet.qualification;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** Database access for {@link CompeteDecision} (Spring Data writes the implementation). */
public interface CompeteDecisionRepository extends JpaRepository<CompeteDecision, Long> {

    List<CompeteDecision> findBySeasonId(Long seasonId);

    Optional<CompeteDecision> findBySeasonIdAndStudentId(Long seasonId, Long studentId);
}
