package org.soarin.timesheet.student;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Adds or updates many students at once from an uploaded CSV file (the admin "Import CSV" page).
 *
 * <h2>File format</h2>
 * A header row, then one student per row. Column order doesn't matter, and header names are
 * case-insensitive (spaces and dashes count as underscores, so "Student Number" works):
 * <pre>
 * student_number,first_name,last_name,graduation_year
 * 123456,Ada,Lovelace,2027
 * A-778,Grace,Hopper,
 * </pre>
 * {@code graduation_year} is optional (the column and the values). Files saved by Excel
 * ("CSV UTF-8") work too - the invisible byte-order mark Excel adds is skipped.
 *
 * <h2>All or nothing</h2>
 * Every row is checked first. If <em>any</em> row has a problem, nothing is saved and the admin
 * gets a list of problems by line number to fix. Only a completely valid file is imported, in a
 * single database transaction.
 *
 * <h2>What importing does to each row</h2>
 * <ul>
 *   <li>New student ID → a new active student.</li>
 *   <li>Existing student ID → name and graduation year updated; reactivated if inactive.</li>
 *   <li>Students not in the file are left alone (never deleted or deactivated).</li>
 * </ul>
 * This matches {@code scripts/import-students.sh}.
 */
@Service
public class StudentImportService {

    private static final Logger log = LoggerFactory.getLogger(StudentImportService.class);

    /** A roster bigger than this is almost certainly the wrong file. */
    public static final int MAX_ROWS = 2_000;

    private static final String COL_NUMBER = "student_number";
    private static final String COL_FIRST = "first_name";
    private static final String COL_LAST = "last_name";
    private static final String COL_YEAR = "graduation_year";

    /** One problem in the file. {@code line} is the line number as shown in a text editor or Excel. */
    public record RowError(long line, String message) {
    }

    /**
     * The outcome of an import.
     *
     * @param errors if not empty, nothing was saved
     */
    public record Result(int created, int updated, int reactivated, int unchanged, List<RowError> errors) {

        public boolean succeeded() {
            return errors.isEmpty();
        }

        public int total() {
            return created + updated + reactivated + unchanged;
        }

        static Result failed(List<RowError> errors) {
            return new Result(0, 0, 0, 0, List.copyOf(errors));
        }
    }

    /** A validated row waiting to be saved. */
    private record Row(long line, StudentDetails details) {
    }

    private final StudentRepository students;
    private final Validator validator;

    public StudentImportService(StudentRepository students, Validator validator) {
        this.students = students;
        this.validator = validator;
    }

    /**
     * Reads, validates and (if everything is valid) imports a CSV file.
     *
     * @param csv           the uploaded file's bytes (UTF-8)
     * @param actorUsername the admin doing the import, for the log
     */
    @Transactional
    public Result importCsv(InputStream csv, String actorUsername) {
        List<RowError> errors = new ArrayList<>();
        List<Row> rows = parseAndValidate(csv, errors);
        if (!errors.isEmpty()) {
            errors.sort(Comparator.comparingLong(RowError::line));
            return Result.failed(errors);
        }
        // The roster import is for students only: never let it rename or convert a mentor's badge.
        for (Row row : rows) {
            students.findByStudentNumber(row.details().normalizedStudentNumber())
                    .filter(Student::isMentor)
                    .ifPresent(mentor -> errors.add(new RowError(row.line(),
                            "This ID belongs to a mentor. Mentors are managed on the Mentors page, not the roster import.")));
        }
        if (!errors.isEmpty()) {
            return Result.failed(errors);
        }
        if (rows.isEmpty()) {
            return Result.failed(List.of(new RowError(1, "The file has a header row but no students.")));
        }

        int created = 0;
        int updated = 0;
        int reactivated = 0;
        int unchanged = 0;
        for (Row row : rows) {
            StudentDetails d = row.details();
            Optional<Student> existing = students.findByStudentNumber(d.normalizedStudentNumber());
            if (existing.isEmpty()) {
                Student student = new Student(d.normalizedStudentNumber(), d.getFirstName(), d.getLastName());
                student.setGraduationYear(d.getGraduationYear());
                students.save(student);
                created++;
                continue;
            }
            Student student = existing.get();
            boolean changed = student.updateDetails(
                    d.normalizedStudentNumber(), d.getFirstName(), d.getLastName(), d.getGraduationYear());
            if (!student.isActive()) {
                student.setActive(true);
                reactivated++;
            } else if (changed) {
                updated++;
            } else {
                unchanged++;
            }
        }
        // Counts only - no student names or IDs in the log.
        log.info("Admin '{}' imported a roster CSV: {} added, {} updated, {} reactivated, {} unchanged",
                actorUsername, created, updated, reactivated, unchanged);
        return new Result(created, updated, reactivated, unchanged, List.of());
    }

    // ---- parsing --------------------------------------------------------------------------

    private List<Row> parseAndValidate(InputStream csv, List<RowError> errors) {
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setHeader()                 // first row is the header
                .setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true)
                .setTrim(true)
                // Spreadsheets often add empty columns at the end ("a,b,c,") - tolerate them.
                .setAllowMissingColumnNames(true)
                .get();
        List<Row> rows = new ArrayList<>();
        try (CSVParser parser = CSVParser.builder().setReader(withoutByteOrderMark(csv)).setFormat(format).get()) {
            Map<String, String> columns = mapColumns(parser.getHeaderNames(), errors);
            if (!errors.isEmpty()) {
                return rows;
            }
            Set<String> seenIds = new HashSet<>();
            for (CSVRecord record : parser) {
                if (rows.size() + errors.size() >= MAX_ROWS) {
                    errors.add(new RowError(record.getRecordNumber() + 1,
                            "Too many rows - the limit is " + MAX_ROWS + ". Is this the right file?"));
                    break;
                }
                // Line numbers: the header is line 1, so the first student is line 2.
                long line = record.getRecordNumber() + 1;
                Optional<StudentDetails> details = toDetails(record, columns, line, errors);
                if (details.isEmpty()) {
                    continue;
                }
                if (!seenIds.add(details.get().normalizedStudentNumber())) {
                    errors.add(new RowError(line, "This student ID appears more than once in the file."));
                    continue;
                }
                rows.add(new Row(line, details.get()));
            }
        } catch (IOException | UncheckedIOException | IllegalStateException | IllegalArgumentException e) {
            // Commons CSV throws these for broken files (e.g. a quote that is never closed).
            errors.add(new RowError(0, "The file couldn't be read as CSV. Save it from your spreadsheet as "
                    + "\"CSV UTF-8\" and try again."));
        }
        return rows;
    }

    /**
     * Matches the file's header names to our column names, tolerating different capitalisation
     * and spaces/dashes ("Student Number" → student_number).
     *
     * @return our column name → the header exactly as written in the file
     */
    private static Map<String, String> mapColumns(List<String> headerNames, List<RowError> errors) {
        Map<String, String> columns = new HashMap<>();
        for (String header : headerNames) {
            String normalized = header.strip().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
            columns.putIfAbsent(normalized, header);
        }
        for (String required : List.of(COL_NUMBER, COL_FIRST, COL_LAST)) {
            if (!columns.containsKey(required)) {
                errors.add(new RowError(1, "The header row is missing the \"" + required + "\" column. Expected: "
                        + "student_number,first_name,last_name,graduation_year"));
            }
        }
        return columns;
    }

    private Optional<StudentDetails> toDetails(CSVRecord record, Map<String, String> columns, long line,
                                               List<RowError> errors) {
        Integer year = null;
        String rawYear = value(record, columns.get(COL_YEAR));
        if (!rawYear.isEmpty()) {
            try {
                year = Integer.valueOf(rawYear);
            } catch (NumberFormatException e) {
                errors.add(new RowError(line, "Graduation year must be a number like 2027 (or left empty)."));
                return Optional.empty();
            }
        }
        StudentDetails details = new StudentDetails(
                value(record, columns.get(COL_NUMBER)),
                value(record, columns.get(COL_FIRST)),
                value(record, columns.get(COL_LAST)),
                year);
        Set<ConstraintViolation<StudentDetails>> problems = validator.validate(details);
        if (!problems.isEmpty()) {
            problems.stream()
                    .map(ConstraintViolation::getMessage)
                    .sorted()
                    .distinct()
                    .forEach(message -> errors.add(new RowError(line, message)));
            return Optional.empty();
        }
        return Optional.of(details);
    }

    /** The cell for a column, or "" if the column doesn't exist or the row is short. */
    private static String value(CSVRecord record, String header) {
        if (header == null || !record.isSet(header)) {
            return "";
        }
        String value = record.get(header);
        return value == null ? "" : value.strip();
    }

    /**
     * Excel's "CSV UTF-8" files start with an invisible byte-order mark (U+FEFF). If we didn't
     * skip it, the first header would be read as "﻿student_number" and not match.
     */
    private static Reader withoutByteOrderMark(InputStream in) throws IOException {
        PushbackReader reader = new PushbackReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1);
        int first = reader.read();
        if (first != -1 && first != '﻿') {
            reader.unread(first);
        }
        return reader;
    }
}
