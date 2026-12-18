package org.soarin.timesheet.reports;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * The columns one report table can be sorted by, and how to sort its rows by each of them.
 *
 * <h2>Why this exists</h2>
 * Every report table lets you click a column heading to sort by it, and click again to reverse
 * (GitHub issue #43). The admin area has no JavaScript (by design), so sorting happens on the
 * server: a heading is just a link such as {@code ?from=2026-11-01&to=2026-11-28&sort=hours&dir=desc}
 * that reloads the page. The same sort is applied before writing the CSV download, so the file
 * comes out in the order you were looking at.
 *
 * <h2>How to use it</h2>
 * Build one {@code SortColumns} per report, once, as a constant (they're immutable after building):
 * <pre>{@code
 * static final SortColumns<StudentTotals> TEAM =
 *         SortColumns.<StudentTotals>defaultTo("name", false, BY_NAME)
 *                 .text("name", r -> r.student().getLastName() + ", " + r.student().getFirstName())
 *                 .number("hours", StudentTotals::total);
 * }</pre>
 * Then, in the controller: {@code ReportSort sort = TEAM.resolve(sortParam, dirParam);} and
 * {@code List<StudentTotals> rows = TEAM.sorted(report.rows(), sort);}.
 *
 * <h2>Rules</h2>
 * <ul>
 *   <li>Text columns ({@link #text}) compare ignoring upper/lower case, and open A&rarr;Z when first
 *       clicked. Number, time and date columns ({@link #number}) open biggest / newest first, because
 *       that's what people usually want to see ("who has the most hours?").</li>
 *   <li>Empty values (years of service not set, no grade, never signed in) always go to the bottom, whichever way
 *       you sort, so the interesting rows stay at the top.</li>
 *   <li>Rows that tie are ordered by the report's tie-breaker (normally the person's name), so the
 *       order is always the same on the page and in the CSV.</li>
 *   <li>An unknown {@code sort} value (an old bookmark, a typo) quietly falls back to the default
 *       instead of showing an error.</li>
 * </ul>
 *
 * @param <T> the type of one table row, e.g. {@code ReportService.StudentTotals}
 */
public final class SortColumns<T> {

    /**
     * One sortable column.
     *
     * @param value           pulls the value to sort by out of a row (may return null = "empty")
     * @param descendingFirst true if the first click on this heading should sort biggest/newest first
     */
    private record Column<T>(Function<T, ? extends Comparable<?>> value, boolean descendingFirst) {
    }

    // LinkedHashMap keeps the columns in the order they were added (handy when debugging).
    private final Map<String, Column<T>> columns = new LinkedHashMap<>();
    private final String defaultColumn;
    private final boolean defaultDescending;
    private final Comparator<T> tieBreaker;

    private SortColumns(String defaultColumn, boolean defaultDescending, Comparator<T> tieBreaker) {
        this.defaultColumn = defaultColumn;
        this.defaultDescending = defaultDescending;
        this.tieBreaker = tieBreaker;
    }

    /**
     * Starts a column set.
     *
     * @param defaultColumn     the column used when the page is opened without {@code ?sort=}
     *                          (must be added with {@link #text} or {@link #number} afterwards)
     * @param defaultDescending true for "newest/biggest first" as the default
     * @param tieBreaker        orders rows whose sort values are equal (always applied as-is,
     *                          never reversed, so e.g. names stay A&rarr;Z within equal hours)
     */
    public static <T> SortColumns<T> defaultTo(String defaultColumn, boolean defaultDescending,
                                               Comparator<T> tieBreaker) {
        return new SortColumns<>(defaultColumn, defaultDescending, tieBreaker);
    }

    /** Adds a text column: case-insensitive, A&rarr;Z on the first click. Numeric IDs sort as numbers. */
    public SortColumns<T> text(String key, Function<T, String> value) {
        Function<T, String> sortKey = row -> textKey(value.apply(row));
        columns.put(key, new Column<T>(sortKey, false));
        return this;
    }

    /**
     * Adds a number / duration / date / time column: biggest or newest first on the first click.
     * Any {@link Comparable} works ({@code Integer}, {@code java.time.Duration}, {@code LocalDate},
     * {@code Instant}, ...).
     */
    public <U extends Comparable<? super U>> SortColumns<T> number(String key, Function<T, U> value) {
        columns.put(key, new Column<T>(value, true));
        return this;
    }

    /** Adds a column with an explicit first-click direction (for things like status, where the order is custom). */
    public <U extends Comparable<? super U>> SortColumns<T> column(String key, Function<T, U> value,
                                                                  boolean descendingFirst) {
        columns.put(key, new Column<T>(value, descendingFirst));
        return this;
    }

    /** True if {@code key} is one of this report's sortable columns. */
    public boolean has(String key) {
        return columns.containsKey(key);
    }

    /**
     * Turns the page's {@code ?sort=&dir=} query parameters into a {@link ReportSort}.
     *
     * @param sort the column key from the URL, or null
     * @param dir  {@code "asc"} or {@code "desc"} from the URL, or null for that column's usual first direction
     */
    public ReportSort resolve(String sort, String dir) {
        if (!columns.containsKey(defaultColumn)) {
            // A programming mistake, not a user one: fail loudly so it's caught by the tests.
            throw new IllegalStateException("Default sort column '" + defaultColumn + "' was never added");
        }
        String key = sort != null && columns.containsKey(sort) ? sort : defaultColumn;
        boolean descending;
        if ("desc".equalsIgnoreCase(dir)) {
            descending = true;
        } else if ("asc".equalsIgnoreCase(dir)) {
            descending = false;
        } else if (key.equals(defaultColumn)) {
            descending = defaultDescending;
        } else {
            descending = columns.get(key).descendingFirst();
        }
        Map<String, Boolean> firstDirections = new LinkedHashMap<>();
        columns.forEach((k, c) -> firstDirections.put(k, c.descendingFirst()));
        return new ReportSort(key, descending, firstDirections, Map.of());
    }

    /**
     * Returns a new list with the rows in the chosen order (the input list isn't changed, which
     * matters because report records hand out their own lists).
     */
    public List<T> sorted(List<T> rows, ReportSort sort) {
        Column<T> column = columns.get(sort.column());
        if (column == null) {
            throw new IllegalArgumentException("Unknown sort column: " + sort.column());
        }
        Comparator<T> byColumn = (a, b) -> compareValues(column.value().apply(a), column.value().apply(b),
                sort.descending());
        List<T> copy = new ArrayList<>(rows);
        copy.sort(byColumn.thenComparing(tieBreaker));
        return Collections.unmodifiableList(copy);
    }

    /**
     * Compares two values in the chosen direction, with empty (null) values always last.
     * The unchecked cast is safe because every value of one column comes from the same function,
     * so both values have the same type.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int compareValues(Comparable a, Comparable b, boolean descending) {
        if (a == null || b == null) {
            if (a == b) {
                return 0;
            }
            return a == null ? 1 : -1; // nulls last in both directions
        }
        int result = a.compareTo(b);
        return descending ? -result : result;
    }

    /**
     * Sort key for text: lower case, and digits-only text (student / badge IDs) padded so that
     * "999" sorts before "1001" instead of after it. Blank text counts as empty (sorts last).
     */
    static String textKey(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.strip();
        if (trimmed.chars().allMatch(Character::isDigit) && trimmed.length() < 20) {
            return "0".repeat(20 - trimmed.length()) + trimmed;
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }
}
