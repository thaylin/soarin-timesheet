package org.soarin.timesheet.season;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.Objects;

/**
 * One "from year N and up &rarr; H hours" row of a season's requirement (issue #48), e.g.
 * "from year 2 and up: 40 h". Stored in the {@code season_requirement} table (V15).
 *
 * <p>{@code @Embeddable}: this isn't an entity with its own id - it's a small value that belongs
 * to a {@link Season} and is saved and loaded together with it (see {@code Season.rules}).
 */
@Embeddable
public class HourRule {

    @Column(name = "from_year", nullable = false)
    private int fromYear;

    @Column(name = "required_minutes", nullable = false)
    private int requiredMinutes;

    protected HourRule() {
        // for JPA
    }

    public HourRule(int fromYear, int requiredMinutes) {
        this.fromYear = fromYear;
        this.requiredMinutes = requiredMinutes;
    }

    /** Applies to students with at least this many years of service. */
    public int getFromYear() {
        return fromYear;
    }

    public int getRequiredMinutes() {
        return requiredMinutes;
    }

    public Duration requiredTime() {
        return Duration.ofMinutes(requiredMinutes);
    }

    /** Hours with up to two decimals, e.g. 7.50 (for forms and CSV). */
    public BigDecimal requiredHours() {
        return BigDecimal.valueOf(requiredMinutes).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP);
    }

    /** Hours without trailing zeros for display, e.g. "40" or "7.5". */
    public String hoursLabel() {
        return requiredHours().stripTrailingZeros().toPlainString();
    }

    // equals/hashCode: JPA compares element-collection values when it saves changes.
    @Override
    public boolean equals(Object o) {
        return o instanceof HourRule other && other.fromYear == fromYear && other.requiredMinutes == requiredMinutes;
    }

    @Override
    public int hashCode() {
        return Objects.hash(fromYear, requiredMinutes);
    }
}
