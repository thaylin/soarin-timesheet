package org.soarin.timesheet.reports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link SortColumns} and {@link ReportSort} - the sorting behind clickable report
 * headings (GitHub issue #43). Plain JUnit: no Spring or database, so these run in milliseconds.
 */
class SortColumnsTest {

    /** A made-up table row: a name, an ID, hours (null = unknown). */
    record Row(String name, String id, Integer hours) {
    }

    private static final SortColumns<Row> COLUMNS =
            SortColumns.<Row>defaultTo("name", false, Comparator.comparing(Row::name))
                    .text("name", Row::name)
                    .text("id", Row::id)
                    .number("hours", Row::hours);

    private static final List<Row> ROWS = List.of(
            new Row("bea", "1001", 5),
            new Row("Ann", "999", null),
            new Row("cal", "1002", 5),
            new Row("Dee", "20", 9));

    private static List<String> names(List<Row> rows) {
        return rows.stream().map(Row::name).toList();
    }

    @Test
    void withoutParametersUsesTheDefaultColumnAndDirection() {
        ReportSort sort = COLUMNS.resolve(null, null);

        assertThat(sort.column()).isEqualTo("name");
        assertThat(sort.descending()).isFalse();
        // Text ignores upper/lower case.
        assertThat(names(COLUMNS.sorted(ROWS, sort))).containsExactly("Ann", "bea", "cal", "Dee");
    }

    @Test
    void numberColumnsOpenBiggestFirstAndEmptyValuesStayLast() {
        ReportSort desc = COLUMNS.resolve("hours", null);
        assertThat(desc.descending()).isTrue();
        // bea and cal tie on 5 hours: the tie-breaker (name) keeps them A->Z.
        assertThat(names(COLUMNS.sorted(ROWS, desc))).containsExactly("Dee", "bea", "cal", "Ann");

        ReportSort asc = COLUMNS.resolve("hours", "asc");
        assertThat(names(COLUMNS.sorted(ROWS, asc))).containsExactly("bea", "cal", "Dee", "Ann");
    }

    @Test
    void digitOnlyIdsSortAsNumbers() {
        assertThat(names(COLUMNS.sorted(ROWS, COLUMNS.resolve("id", "asc"))))
                .containsExactly("Dee", "Ann", "bea", "cal"); // 20, 999, 1001, 1002
    }

    @Test
    void unknownColumnsAndDirectionsFallBackToTheDefault() {
        ReportSort sort = COLUMNS.resolve("password", "sideways");
        assertThat(sort.column()).isEqualTo("name");
        assertThat(sort.descending()).isFalse();
    }

    @Test
    void sortingDoesNotChangeTheOriginalList() {
        List<Row> copy = List.copyOf(ROWS);
        COLUMNS.sorted(ROWS, COLUMNS.resolve("hours", "desc"));
        assertThat(ROWS).isEqualTo(copy);
    }

    @Test
    void aDefaultColumnThatWasNeverAddedIsAProgrammingError() {
        SortColumns<Row> broken = SortColumns.<Row>defaultTo("missing", false, Comparator.comparing(Row::name))
                .text("name", Row::name);
        assertThatThrownBy(() -> broken.resolve(null, null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void headingLinksReverseTheCurrentColumnAndKeepOtherParameters() {
        ReportSort sort = COLUMNS.resolve("name", "asc")
                .keeping(Map.of("from", "2026-11-01"));

        // Clicking the sorted column reverses it.
        assertThat(sort.href("name")).isEqualTo("?from=2026-11-01&sort=name&dir=desc");
        // Clicking another column uses its natural first direction (numbers: biggest first).
        assertThat(sort.href("hours")).isEqualTo("?from=2026-11-01&sort=hours&dir=desc");
        assertThat(sort.href("id")).isEqualTo("?from=2026-11-01&sort=id&dir=asc");
    }

    @Test
    void onlyTheSortedColumnGetsAnArrowAndAriaSort() {
        ReportSort sort = COLUMNS.resolve("hours", "desc");

        assertThat(sort.arrow("hours")).isEqualTo("▼");
        assertThat(sort.ariaSort("hours")).isEqualTo("descending");
        assertThat(sort.arrow("name")).isEmpty();
        assertThat(sort.ariaSort("name")).isNull(); // null = Thymeleaf leaves the attribute out
        assertThat(sort.dir()).isEqualTo("desc");
    }

    @Test
    void keptParametersAreUrlEncodedAndNullsAreLeftOut() {
        java.util.Map<String, Object> params = new java.util.LinkedHashMap<>();
        params.put("q", "a&b");
        params.put("none", null);
        ReportSort sort = COLUMNS.resolve(null, null).keeping(params);

        assertThat(sort.href("name")).isEqualTo("?q=a%26b&sort=name&dir=desc");
    }
}
