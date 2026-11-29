package org.soarin.timesheet.reports;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

/**
 * Builds the CSV files the admin can download from the Reports pages.
 *
 * <h2>Two safety measures</h2>
 * <ul>
 *   <li><b>Proper quoting</b> (Apache Commons CSV): a name like {@code Smith, Jr.} or one containing
 *       quotes stays in one cell.</li>
 *   <li><b>Formula-injection protection:</b> spreadsheet programs treat a cell starting with
 *       {@code = + - @} (or a tab / carriage return) as a <em>formula</em>. Someone could enter a
 *       student name like {@code =HYPERLINK("http://evil...")} and it would run when an admin opens
 *       the export. Text cells starting with one of those characters get a leading apostrophe, which
 *       spreadsheets display as plain text. (OWASP "CSV Injection" guidance.) Numbers - like hours -
 *       are written as numbers and aren't touched.</li>
 * </ul>
 *
 * <p>Files start with a UTF-8 byte-order mark so Excel shows accented names correctly; the roster
 * import ({@code StudentImportService}) skips that mark, so exported rosters can be re-imported.
 */
public final class CsvExport {

    private CsvExport() {
    }

    /**
     * Writes a CSV file.
     *
     * @param header column names
     * @param rows   one list of cell values per row; Strings are made formula-safe, other values
     *               (numbers, dates) are written with {@code toString()}, nulls become empty cells
     */
    public static byte[] write(List<String> header, List<List<Object>> rows) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (Writer writer = new OutputStreamWriter(bytes, StandardCharsets.UTF_8);
             CSVPrinter printer = new CSVPrinter(writer, CSVFormat.DEFAULT)) {
            writer.write('﻿'); // byte-order mark for Excel
            // Headers get the same protection: some (e.g. form names in the forms export) are typed by admins.
            printer.printRecord(header.stream().map(CsvExport::neutralize).toList());
            for (List<Object> row : rows) {
                List<Object> safe = new ArrayList<>(row.size());
                for (Object cell : row) {
                    safe.add(cell instanceof String text ? neutralize(text) : cell);
                }
                printer.printRecord(safe);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e); // can't really happen when writing to memory
        }
        return bytes.toByteArray();
    }

    /**
     * Makes a text cell safe to open in a spreadsheet: if it starts with a character that would make
     * the spreadsheet treat it as a formula, put an apostrophe in front.
     */
    static String neutralize(String text) {
        if (text.isEmpty()) {
            return text;
        }
        char first = text.charAt(0);
        boolean looksLikeFormula = first == '=' || first == '+' || first == '-' || first == '@'
                || first == '\t' || first == '\r';
        return looksLikeFormula ? "'" + text : text;
    }

    /** A duration as decimal hours with two decimals (e.g. 3h 30m → 3.50), easy to add up in a spreadsheet. */
    public static BigDecimal hours(Duration duration) {
        return BigDecimal.valueOf(duration.toMinutes()).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP);
    }
}
