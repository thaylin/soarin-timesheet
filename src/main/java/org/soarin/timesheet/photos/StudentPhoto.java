package org.soarin.timesheet.photos;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;

/**
 * A person's profile picture (student or mentor), stored in {@code student_photo}
 * ({@code V8__profile_photos.sql}). Always a small JPEG made by {@link PhotoService} - never the
 * original upload.
 *
 * <p>The primary key is the person's id (one photo per person), so there's no separate id column.
 * {@code byte[]} maps to PostgreSQL {@code bytea}.
 */
@Entity
@Table(name = "student_photo")
public class StudentPhoto {

    @Id
    @Column(name = "student_id")
    private Long studentId;

    @Column(nullable = false)
    private byte[] content;

    @Column(name = "content_type", nullable = false, length = 30)
    private String contentType;

    @Column(nullable = false)
    private int width;

    @Column(nullable = false)
    private int height;

    @Column(name = "uploaded_by", nullable = false, length = 50)
    private String uploadedBy;

    @Column(name = "uploaded_at", nullable = false)
    private Instant uploadedAt;

    protected StudentPhoto() {
        // for JPA
    }

    StudentPhoto(Long studentId) {
        this.studentId = Objects.requireNonNull(studentId);
    }

    void replace(byte[] jpeg, int width, int height, String uploadedBy, Instant at) {
        this.content = Objects.requireNonNull(jpeg);
        this.contentType = "image/jpeg";
        this.width = width;
        this.height = height;
        this.uploadedBy = uploadedBy;
        this.uploadedAt = at;
    }

    public Long getStudentId() {
        return studentId;
    }

    public byte[] getContent() {
        return content;
    }

    public String getContentType() {
        return contentType;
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

    /** Never prints the image bytes. */
    @Override
    public String toString() {
        return "StudentPhoto[student=" + studentId + ", " + width + "x" + height + "]";
    }
}
