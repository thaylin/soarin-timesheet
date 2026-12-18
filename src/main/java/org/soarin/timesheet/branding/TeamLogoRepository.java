package org.soarin.timesheet.branding;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/**
 * Database access for the {@link TeamLogo} row. Spring Data writes the implementation of this
 * interface at startup ({@code findById}, {@code save}, {@code deleteById} ... come from
 * {@link JpaRepository}).
 */
public interface TeamLogoRepository extends JpaRepository<TeamLogo, Short> {

    /**
     * When the logo was uploaded, without loading the image bytes. Every admin page and the kiosk
     * ask this (to decide whether to show a logo), so it must stay cheap. {@code @Query} is JPQL -
     * like SQL, but it names the Java class and fields instead of the table and columns.
     */
    @Query("select l.uploadedAt from TeamLogo l")
    Optional<Instant> findUploadedAt();
}
