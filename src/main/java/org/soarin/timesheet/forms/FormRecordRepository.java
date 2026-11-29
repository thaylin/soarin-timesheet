package org.soarin.timesheet.forms;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Reads and writes the {@code student_form} table: which students have turned in which forms.
 *
 * <p>Why plain SQL here instead of a JPA entity like elsewhere? Each row is just a pair of ids plus
 * who/when - there's no behaviour to put on an object, and two of the operations ("add if not
 * already there", "remove if there") are one SQL statement each. Spring's
 * {@link NamedParameterJdbcTemplate} runs the SQL with {@code :named} parameters (never string
 * concatenation, so no SQL injection) and takes part in the same transaction as the JPA code in
 * {@link FormService}.
 */
@Repository
public class FormRecordRepository {

    /** One turned-in form: who recorded it and when. */
    public record FormRecord(long studentId, long formTypeId, String recordedBy, Instant recordedAt) {
    }

    private static final RowMapper<FormRecord> MAPPER = (rs, rowNum) -> new FormRecord(
            rs.getLong("student_id"), rs.getLong("form_type_id"), rs.getString("recorded_by"),
            rs.getTimestamp("recorded_at").toInstant());

    private final NamedParameterJdbcTemplate jdbc;

    public FormRecordRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Every record for these students (empty input = empty result, without a query). */
    public List<FormRecord> findForStudents(Collection<Long> studentIds) {
        if (studentIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query("""
                SELECT student_id, form_type_id, recorded_by, recorded_at
                FROM student_form WHERE student_id IN (:ids)
                """, Map.of("ids", studentIds), MAPPER);
    }

    public List<FormRecord> findForStudent(long studentId) {
        return findForStudents(List.of(studentId));
    }

    /**
     * Records a form as turned in, unless it already is ({@code ON CONFLICT DO NOTHING} keeps the
     * original who/when). @return true if a new record was added
     */
    public boolean insertIfAbsent(long studentId, long formTypeId, String recordedBy, Instant at) {
        return jdbc.update("""
                INSERT INTO student_form (student_id, form_type_id, recorded_by, recorded_at)
                VALUES (:student, :form, :by, :at)
                ON CONFLICT (student_id, form_type_id) DO NOTHING
                """, Map.of("student", studentId, "form", formTypeId, "by", recordedBy,
                "at", Timestamp.from(at))) > 0;
    }

    /** Un-ticks a form. @return true if there was a record to remove */
    public boolean delete(long studentId, long formTypeId) {
        return jdbc.update("DELETE FROM student_form WHERE student_id = :student AND form_type_id = :form",
                Map.of("student", studentId, "form", formTypeId)) > 0;
    }

    /** How many students have this form recorded. */
    public long countForFormType(long formTypeId) {
        Long count = jdbc.queryForObject("SELECT count(*) FROM student_form WHERE form_type_id = :form",
                Map.of("form", formTypeId), Long.class);
        return count == null ? 0 : count;
    }
}
