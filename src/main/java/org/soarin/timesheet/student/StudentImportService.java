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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Adds or updates many students at once from an uploaded CSV file (the admin "Import CSV" page).
 *
 * <h2>File format</h2>
 * A header row, then one student per row. Column order doesn't matter, and header names are
 * case-insensitive (spaces and dashes count as underscores, so "Student Number" works):
 * <pre>
 * student_number,first_name,last_name,years_of_service,grade_level
 * 123456,Ada,Lovelace,3,Senior
 * A-778,Grace,Hopper,1,
 * </pre>
 * {@code years_of_service} (1-12) and {@code grade_level} (Freshman, Sophomore, Junior, Senior)
 * are optional - both the columns and the values. Files saved by Excel ("CSV UTF-8") work too -
 * the invisible byte-order mark Excel adds is skipped. This is the same layout as the roster
 * export (Reports &rarr; Roster &rarr; CSV), so an exported roster can be edited in a spreadsheet
 * (e.g. to move everyone's grade on each summer) and imported again.
 *
 * <p>A file with the old {@code graduation_year} column (before v2.0.0, issue #47) is refused with
 * a clear message, rather than silently ignoring a column the admin thinks is being saved.
 *
 * <h2>All or nothing</h2>
 * Every row is checked first. If <em>any</em> row has a problem, nothing is saved and the admin
 * gets a list of problems by line number to fix. Only a completely valid file is imported, in a
 * single database transaction.
 *
 * <h2>What importing does to each row</h2>
 * <ul>
 *   <li>New student ID &rarr; a new active student. An empty years of service means 1 (their first
 *       season), the same default as the Add student form; an empty grade level stays empty.</li>
 *   <li>Existing student ID &rarr; name updated, and years of service / grade level updated
 *       <em>if the cell has a value</em>. An empty cell keeps what is already saved, so a file
 *       without those columns (or with gaps) never wipes them. (To clear a value back to "Not set",
 *       use the student's Edit page.) Reactivated if inactive.</li>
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
    private static final String COL_YEARS = "years_of_service";
    private static final String COL_GRADE = "grade_level";
    /** The column removed in v2.0.0 (issue #47). Only recognised to give a helpful error. */
    private static final String COL_OLD_GRADUATION_YEAR = "graduation_year";
    private static final String EXPECTED_HEADER = "student_number,first_name,last_name,years_of_service,grade_level";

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
    private final ApplicationEventPublisher events;

    public StudentImportService(StudentRepository students, Validator validator, ApplicationEventPublisher events) {
        this.students = students;
        this.validator = validator;
        this.events = events;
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
                // New students: empty years of service means "first season" (1), like the Add form.
                student.setYearsOfService(d.getYearsOfService() != null
                        ? d.getYearsOfService() : Student.MIN_YEARS_OF_SERVICE);
                student.setGradeLevel(d.getGradeLevel());
                Student saved = students.save(student);
                // Same as the Add student form: lets the season feature freeze their years of service.
                events.publishEvent(new StudentAddedEvent(saved.getId()));
                created++;
                continue;
            }
            Student student = existing.get();
            // Empty cells keep the saved value (see the class comment).
            Integer years = d.getYearsOfService() != null ? d.getYearsOfService() : student.getYearsOfService();
            GradeLevel grade = d.getGradeLevel() != null ? d.getGradeLevel() : student.getGradeLevel();
            boolean changed = student.updateDetails(
                    d.normalizedStudentNumber(), d.getFirstName(), d.getLastName(), years, grade);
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
                        + EXPECTED_HEADER));
            }
        }
        if (columns.containsKey(COL_OLD_GRADUATION_YEAR)) {
            errors.add(new RowError(1, "Graduation year is no longer used: it was replaced by years of service and "
                    + "grade level. Remove the \"graduation_year\" column (or download a fresh roster CSV). Expected: "
                    + EXPECTED_HEADER));
        }
        return columns;
    }

    private Optional<StudentDetails> toDetails(CSVRecord record, Map<String, String> columns, long line,
                                               List<RowError> errors) {
        Integer years = null;
        String rawYears = value(record, columns.get(COL_YEARS));
        if (!rawYears.isEmpty()) {
            try {
                years = Integer.valueOf(rawYears);
            } catch (NumberFormatException e) {
                errors.add(new RowError(line, "Years of service must be a whole number from 1 to 12 (or left empty)."));
                return Optional.empty();
            }
        }
        GradeLevel grade = null;
        String rawGrade = value(record, columns.get(COL_GRADE));
        if (!rawGrade.isEmpty()) {
            Optional<GradeLevel> parsed = GradeLevel.parse(rawGrade);
            if (parsed.isEmpty()) {
                errors.add(new RowError(line, "Grade level must be Freshman, Sophomore, Junior or Senior (or left empty)."));
                return Optional.empty();
            }
            grade = parsed.get();
        }
        StudentDetails details = new StudentDetails(
                value(record, columns.get(COL_NUMBER)),
                value(record, columns.get(COL_FIRST)),
                value(record, columns.get(COL_LAST)),
                years, grade);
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
