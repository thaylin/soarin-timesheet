package org.soarin.timesheet.branding;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * The team logo, stored in {@code team_logo} ({@code V12__team_branding.sql}). There is at most one
 * row, with id {@link #ID}. Always a small PNG made by {@link TeamLogoProcessing} - never the
 * original upload.
 *
 * <p>JPA notes: {@code @Entity} makes Hibernate map this class to a table, {@code @Table} names the
 * table, {@code @Id} marks the primary key and {@code @Column} maps a field to a column (with the
 * same name unless {@code name} says otherwise). {@code byte[]} maps to PostgreSQL {@code bytea}.
 */
@Entity
@Table(name = "team_logo")
public class TeamLogo {

    /** The id of the only row. */
    public static final short ID = 1;

    @Id
    private Short id;

    @Column(nullable = false)
    private byte[] content;

    @Column(nullable = false)
    private int width;

    @Column(nullable = false)
    private int height;

    @Column(name = "uploaded_by", nullable = false, length = 50)
    private String uploadedBy;

    @Column(name = "uploaded_at", nullable = false)
    private Instant uploadedAt;

    protected TeamLogo() {
        // for JPA (Hibernate creates objects with this, then fills in the fields)
    }

    TeamLogo(byte[] png, int width, int height, String uploadedBy, Instant uploadedAt) {
        this.id = ID;
        replace(png, width, height, uploadedBy, uploadedAt);
    }

    /** Puts a new picture in this row (used when a logo is uploaded again). */
    void replace(byte[] png, int width, int height, String uploadedBy, Instant uploadedAt) {
        this.content = png;
        this.width = width;
        this.height = height;
        this.uploadedBy = uploadedBy;
        this.uploadedAt = uploadedAt;
    }

    /** The PNG bytes. */
    public byte[] getContent() {
        return content;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public String getUploadedBy() {
        return uploadedBy;
    }

    public Instant getUploadedAt() {
        return uploadedAt;
    }
}
