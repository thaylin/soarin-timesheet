package org.soarin.timesheet.reports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link ReportRange}: presets, defaults and validation. */
class ReportRangeTest {

    /** A Wednesday. */
    private static final LocalDate TODAY = LocalDate.parse("2026-11-18");

    @Test
    void presets() {
        assertThat(ReportRange.Preset.THIS_WEEK.on(TODAY)).isEqualTo(range("2026-11-16", "2026-11-18")); // from Monday
        assertThat(ReportRange.Preset.LAST_7_DAYS.on(TODAY)).isEqualTo(range("2026-11-12", "2026-11-18"));
        assertThat(ReportRange.Preset.THIS_MONTH.on(TODAY)).isEqualTo(range("2026-11-01", "2026-11-18"));
        assertThat(ReportRange.Preset.LAST_MONTH.on(TODAY)).isEqualTo(range("2026-10-01", "2026-10-31"));
        assertThat(ReportRange.Preset.LAST_30_DAYS.on(TODAY)).isEqualTo(range("2026-10-20", "2026-11-18"));
    }

    @Test
    void lastMonthInJanuaryIsDecemberOfLastYear() {
        assertThat(ReportRange.Preset.LAST_MONTH.on(LocalDate.parse("2026-01-10")))
                .isEqualTo(range("2025-12-01", "2025-12-31"));
    }

    @Test
    void resolveDefaultsToThisMonthSoFarAndPresetWins() {
        assertThat(ReportRange.resolve(null, null, null, TODAY)).isEqualTo(range("2026-11-01", "2026-11-18"));
        assertThat(ReportRange.resolve(null, LocalDate.parse("2026-11-10"), null, TODAY)).isEqualTo(range("2026-11-10", "2026-11-18"));
        assertThat(ReportRange.resolve(ReportRange.Preset.LAST_7_DAYS, LocalDate.parse("2020-01-01"), null, TODAY))
                .isEqualTo(range("2026-11-12", "2026-11-18"));
    }

    @Test
    void rejectsBackwardsAndTooLongRanges() {
        assertThatThrownBy(() -> range("2026-11-10", "2026-11-01")).isInstanceOf(ReportException.class);
        assertThatThrownBy(() -> range("2025-01-01", "2026-01-02")).isInstanceOf(ReportException.class)
                .hasMessageContaining("366");
        assertThat(range("2024-01-01", "2024-12-31").days()).isEqualTo(366); // leap year fits
    }

    @Test
    void fileLabel() {
        assertThat(range("2026-11-01", "2026-11-28").fileLabel()).isEqualTo("2026-11-01-to-2026-11-28");
    }

    private static ReportRange range(String from, String to) {
        return new ReportRange(LocalDate.parse(from), LocalDate.parse(to));
    }
}
