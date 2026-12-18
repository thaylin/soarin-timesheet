package org.soarin.timesheet.admin;

/** The fields of the add/edit group form (just the name since issue #48). Rules are checked by {@code GroupService}. */
public class GroupForm {

    private String name;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

}
