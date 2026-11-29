package org.soarin.timesheet.photos;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Database access for {@link StudentPhoto} (the key is the person's id). */
public interface StudentPhotoRepository extends JpaRepository<StudentPhoto, Long> {

    /**
     * Which of these people have a photo - just the ids, without loading any image bytes (so list
     * pages can decide whether to show a thumbnail cheaply).
     */
    @Query("select p.studentId from StudentPhoto p where p.studentId in :ids")
    List<Long> findIdsWithPhoto(@Param("ids") Collection<Long> ids);
}
