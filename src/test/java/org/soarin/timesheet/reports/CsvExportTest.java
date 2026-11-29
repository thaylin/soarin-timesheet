package org.soarin.timesheet.reports;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link CsvExport}: quoting, formula-injection protection, hours format. */
class CsvExportTest {

    private static String csv(List<String> header, List<List<Object>> rows) {
        return new String(CsvExport.write(header, rows), StandardCharsets.UTF_8);
    }

    @Test
    void startsWithByteOrderMarkThenHeader() {
        String text = csv(List.of("a", "b"), List.of());
        assertThat(text).startsWith("﻿a,b\r\n");
    }

    @Test
    void quotesCommasAndQuotes() {
        String text = csv(List.of("name"), List.of(List.of("Smith, Jr."), List.of("Ada \"The Countess\"")));
        assertThat(text).contains("\"Smith, Jr.\"").contains("\"Ada \"\"The Countess\"\"\"");
    }

    @Test
    void textThatLooksLikeASpreadsheetFormulaIsNeutralized() {
        assertThat(CsvExport.neutralize("=HYPERLINK(\"http://evil\")")).isEqualTo("'=HYPERLINK(\"http://evil\")");
        assertThat(CsvExport.neutralize("+1+1")).isEqualTo("'+1+1");
        assertThat(CsvExport.neutralize("-2+3")).isEqualTo("'-2+3");
        assertThat(CsvExport.neutralize("@SUM(A1)")).isEqualTo("'@SUM(A1)");
        assertThat(CsvExport.neutralize("\tcmd")).isEqualTo("'\tcmd");
        assertThat(CsvExport.neutralize("Ada")).isEqualTo("Ada");
        assertThat(CsvExport.neutralize("")).isEmpty();
    }

    @Test
    void neutralizesTextCellsButNotNumbers() {
        String text = csv(List.of("name", "hours"), List.of(List.of("=1+1", new BigDecimal("-1.50"))));
        assertThat(text).contains("'=1+1,-1.50");
    }

    @Test
    void hoursAreDecimalWithTwoPlaces() {
        assertThat(CsvExport.hours(Duration.ofMinutes(210))).isEqualByComparingTo("3.50");
        assertThat(CsvExport.hours(Duration.ofMinutes(20))).isEqualTo(new BigDecimal("0.33"));
        assertThat(CsvExport.hours(Duration.ZERO)).isEqualTo(new BigDecimal("0.00"));
    }
}
