package org.soarin.timesheet.admin;

/** The fields of the add/edit form-type page. Rules are checked by {@code FormService}. */
public class FormTypeForm {

    private String name;
    private String description;

    /** Column order in the grid (lower first); empty means 0. */
    private Integer sortOrder;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
    }
}
