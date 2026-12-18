package org.soarin.timesheet.reports;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;

/**
 * How a report table is currently sorted, plus the helpers its template needs to draw clickable
 * column headings. Created by {@link SortColumns#resolve}; never built by hand.
 *
 * <p>In a template (the controller puts this in the model as {@code sort}):
 * <pre>{@code
 * <th class="num" th:attr="aria-sort=${sort.ariaSort('hours')}">
 *     <a th:href="${sort.href('hours')}">Hours <span th:text="${sort.arrow('hours')}"></span></a>
 * </th>
 * }</pre>
 * (The shared fragment {@code admin/fragments :: sortLink} does exactly this.)
 *
 * @param column          the column key the rows are sorted by, e.g. {@code "hours"}
 * @param descending      true for Z&rarr;A / biggest / newest first
 * @param firstDirections for each sortable column, whether its first click sorts descending
 * @param keep            other query parameters every heading link must carry so the page stays the
 *                        same apart from the order (e.g. the date range {@code from}/{@code to}, or the
 *                        roster's {@code show}); kept in insertion order so URLs look tidy
 */
public record ReportSort(String column, boolean descending, Map<String, Boolean> firstDirections,
                         Map<String, String> keep) {

    /** Copies the maps so nobody can change this sort after it's made (records should be immutable). */
    public ReportSort {
        Objects.requireNonNull(column, "column");
        firstDirections = Map.copyOf(firstDirections);
        keep = Collections.unmodifiableMap(new LinkedHashMap<>(keep));
    }

    /**
     * The same sort, with query parameters that the heading links must keep. Values are written
     * with {@code toString()}; null values are left out.
     *
     * <p>Only pass non-identifying values here (dates, filters). Never put a name or student number
     * in a URL: URLs end up in browser history and server logs.
     */
    public ReportSort keeping(Map<String, ?> params) {
        Map<String, String> merged = new LinkedHashMap<>(keep);
        params.forEach((name, value) -> {
            if (value != null) {
                merged.put(name, value.toString());
            }
        });
        return new ReportSort(column, descending, firstDirections, merged);
    }

    /** {@code "asc"} or {@code "desc"} - for the CSV download link and the range picker's hidden field. */
    public String dir() {
        return descending ? "desc" : "asc";
    }

    /** True if the table is sorted by {@code key}. */
    public boolean isSortedBy(String key) {
        return column.equals(key);
    }

    /**
     * The link for a column heading. Clicking the heading the table is already sorted by reverses
     * the order; clicking any other heading sorts by it in that column's natural first direction.
     *
     * <p>Returns a relative URL that is only a query string ({@code ?from=...&sort=hours&dir=desc}).
     * Browsers keep the current path for such links, so the same code works on every report page
     * and behind any proxy path.
     */
    public String href(String key) {
        boolean nextDescending = isSortedBy(key)
                ? !descending
                : firstDirections.getOrDefault(key, false);
        StringJoiner query = new StringJoiner("&", "?", "");
        keep.forEach((name, value) -> query.add(encode(name) + "=" + encode(value)));
        query.add("sort=" + encode(key));
        query.add("dir=" + (nextDescending ? "desc" : "asc"));
        return query.toString();
    }

    /**
     * Value for the heading's {@code aria-sort} attribute, which tells screen readers how the
     * table is sorted. Null (= attribute left out by Thymeleaf) for columns not being sorted by.
     */
    public String ariaSort(String key) {
        if (!isSortedBy(key)) {
            return null;
        }
        return descending ? "descending" : "ascending";
    }

    /** A small arrow after the sorted column's heading text: up = ascending, down = descending. */
    public String arrow(String key) {
        if (!isSortedBy(key)) {
            return "";
        }
        return descending ? "▼" : "▲"; // ▼ / ▲
    }

    /** Tooltip for a heading link, e.g. "Sort by Hours (descending)" - says what a click will do. */
    public String title(String key, String label) {
        boolean nextDescending = isSortedBy(key) ? !descending : firstDirections.getOrDefault(key, false);
        return "Sort by " + label + (nextDescending ? " (descending)" : " (ascending)");
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
