package org.soarin.timesheet.season;

/**
 * What kind of season it is (issue #48). FIRST teams have an <b>off-season</b> and a
 * <b>competition season</b>, with different dates each year. The type lets the qualification
 * report (issue #49) find "the off-season before this competition season" automatically, and
 * lets "Copy hours from the last season of the same type" find the right season to copy.
 *
 * <p>Stored as the constant's name ({@code @Enumerated(EnumType.STRING)}); a database CHECK
 * constraint (V15) allows only these three. <b>Never rename them.</b>
 */
public enum SeasonType {
    /** Only for the season carried over from before v2.0.0, until an admin picks a type. */
    NOT_SET("Not set"),
    OFF_SEASON("Off-season"),
    COMPETITION("Competition");

    private final String label;

    SeasonType(String label) {
        this.label = label;
    }

    /** The words shown on pages, e.g. "Off-season". */
    public String label() {
        return label;
    }
}
