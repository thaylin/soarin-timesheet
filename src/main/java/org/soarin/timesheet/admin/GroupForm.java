package org.soarin.timesheet.admin;

import java.math.BigDecimal;

/** The fields of the add/edit group form. Rules are checked by {@code GroupService}. */
public class GroupForm {

    private String name;

    /** Required hours for the season, e.g. 60 or 7.5. Empty means 0 (no requirement). */
    private BigDecimal requiredHours;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public BigDecimal getRequiredHours() {
        return requiredHours;
    }

    public void setRequiredHours(BigDecimal requiredHours) {
        this.requiredHours = requiredHours;
    }
}
