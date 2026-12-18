package org.soarin.timesheet.season;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Database access for {@link Season} (Spring Data writes the implementation). */
public interface SeasonRepository extends JpaRepository<Season, Long> {

    /** Every season, newest first (the Seasons list and the report's season picker). */
    List<Season> findAllByOrderByStartDateDesc();

    /** The season that includes {@code day}, if any (there's at most one: seasons can't overlap). */
    @Query("select s from Season s where s.startDate <= :day and s.endDate >= :day")
    Optional<Season> findContaining(@Param("day") LocalDate day);

    /** Seasons that share a day with {@code [start, end]} (for the "no overlaps" check). */
    @Query("select s from Season s where s.startDate <= :end and s.endDate >= :start")
    List<Season> findOverlapping(@Param("start") LocalDate start, @Param("end") LocalDate end);

    /** Seasons of one type, newest first ("copy hours from the last season of the same type"). */
    List<Season> findByTypeOrderByStartDateDesc(SeasonType type);
}
