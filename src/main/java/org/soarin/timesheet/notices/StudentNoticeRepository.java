package org.soarin.timesheet.notices;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Database access for {@link StudentNotice}. Spring Data writes the implementation. */
public interface StudentNoticeRepository extends JpaRepository<StudentNotice, Long> {

    /** Which of these people have a notice (ids only - cheap, for the list pages). */
    @Query("select n.studentId from StudentNotice n where n.studentId in :ids")
    List<Long> findIdsWithNotice(@Param("ids") Collection<Long> ids);

    /**
     * Deletes the notice only if it is still the version that was read. Returns how many rows
     * were deleted (0 if an admin changed or removed it in the meantime).
     * <p>
     * Why not just {@code delete(notice)}? That would throw an "optimistic lock" error if an admin
     * had changed the notice a moment earlier, and the error would cancel the whole kiosk scan.
     * A sign-in must never fail because of a notice, so this quietly does nothing instead.
     */
    @Modifying
    @Query("delete from StudentNotice n where n.studentId = :id and n.version = :version")
    int deleteIfUnchanged(@Param("id") long id, @Param("version") int version);
}
