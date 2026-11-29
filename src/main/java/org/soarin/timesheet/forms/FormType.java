package org.soarin.timesheet.forms;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;

/**
 * A kind of form students must turn in - e.g. "Shop Safety Quiz", "Consent and Release",
 * "Photo Release". Maps to {@code form_type} ({@code V6__forms.sql}).
 *
 * <p>Which students have turned in which forms is stored in {@code student_form} (see
 * {@link FormRecordRepository}). Archived ({@code active = false}) forms are hidden from the forms
 * grid but their records are kept. Changes go through {@link FormService}.
 */
@Entity
@Table(name = "form_type")
public class FormType {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(length = 300)
    private String description;

    /** Grid columns are ordered by this number, then by name. */
    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(nullable = false)
    private boolean active = true;

    /** Optimistic lock - see {@code AdminAccount.version}. */
    @Version
    @Column(nullable = false)
    private int version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected FormType() {
        // for JPA
    }

    FormType(String name, String description, int sortOrder) {
        update(name, description, sortOrder);
    }

    void update(String name, String description, int sortOrder) {
        this.name = Objects.requireNonNull(name);
        this.description = description;
        this.sortOrder = sortOrder;
    }

    void setActive(boolean active) {
        this.active = active;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public boolean isActive() {
        return active;
    }

    @Override
    public String toString() {
        return "FormType[id=" + id + ", name=" + name + "]";
    }
}
