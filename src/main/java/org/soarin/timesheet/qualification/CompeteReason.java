package org.soarin.timesheet.qualification;

/**
 * Why an admin decided a student may (or may not) compete, chosen from a <b>fixed list</b>
 * (issue #49). There is deliberately no free-text "reason" box: people would type medical or family
 * details into it, which is sensitive education-record information.
 *
 * <p>Stored by name ({@code @Enumerated(EnumType.STRING)}); a CHECK constraint in V16 allows only
 * these. <b>Never rename them.</b> To add a reason, add a constant <em>and</em> a migration that
 * widens the CHECK constraint.
 */
public enum CompeteReason {
    JOINED_DURING_COMPETITION("Joined during competition season"),
    ADMIN_DECISION("Admin decision");

    private final String label;

    CompeteReason(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
