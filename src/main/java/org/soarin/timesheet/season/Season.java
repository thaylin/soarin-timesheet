package org.soarin.timesheet.season;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * One season (issue #48): a name, a {@link SeasonType}, start and end dates (both included), and
 * its required hours as "from year N and up" {@link HourRule rules}. Table {@code season} (V15).
 *
 * <p>Seasons never overlap - the database refuses it (an exclusion constraint), and
 * {@link SeasonService} checks first to give a friendly message. So on any day at most one season
 * is <b>active</b>.
 *
 * <p>Edited only through {@link SeasonService}, which checks the rules.
 */
@Entity
@Table(name = "season")
public class Season {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 60)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "season_type", nullable = false, length = 12)
    private SeasonType type = SeasonType.NOT_SET;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    /**
     * The hours rules, lowest "from year" first. {@code @ElementCollection} stores them in their own
     * table ({@code season_requirement}); {@code EAGER} loads them with the season, because almost
     * every page that shows a season shows its hours too (and there are only a handful of rows).
     */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "season_requirement", joinColumns = @JoinColumn(name = "season_id"))
    @OrderBy("fromYear")
    private List<HourRule> rules = new ArrayList<>();

    /** Optimistic lock: two admins editing the same season can't silently overwrite each other. */
    @Version
    @Column(nullable = false)
    private int version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Season() {
        // for JPA
    }

    Season(String name, SeasonType type, LocalDate startDate, LocalDate endDate) {
        update(name, type, startDate, endDate);
    }

    final void update(String name, SeasonType type, LocalDate startDate, LocalDate endDate) {
        this.name = name;
        this.type = type;
        this.startDate = startDate;
        this.endDate = endDate;
    }

    /** Replaces the hours rules (sorted by "from year"). */
    void replaceRules(Collection<HourRule> newRules) {
        rules.clear();
        rules.addAll(newRules.stream().sorted(Comparator.comparingInt(HourRule::getFromYear)).toList());
    }

    /** True if {@code day} is between the start and end dates (both included). */
    public boolean contains(LocalDate day) {
        return !day.isBefore(startDate) && !day.isAfter(endDate);
    }

    /** True if this season shares at least one day with {@code [start, end]}. */
    boolean overlaps(LocalDate start, LocalDate end) {
        return !start.isAfter(endDate) && !end.isBefore(startDate);
    }

    /**
     * The hours a student with {@code yearsOfService} years must do: the rule with the highest
     * "from year" that is not above their years. Zero if no rule applies (e.g. the season has no
     * rules, or the lowest rule starts at year 2 and they're in year 1).
     *
     * @param yearsOfService must not be null - "Not set" is handled by the caller (it's a separate
     *                       status, not "no requirement")
     */
    public Duration requirementFor(int yearsOfService) {
        Duration required = Duration.ZERO;
        for (HourRule rule : rules) {
            if (rule.getFromYear() <= yearsOfService) {
                required = rule.requiredTime();
            }
        }
        return required;
    }

    /** E.g. "Year 1: 20 h; year 2 and up: 40 h", or "No hours set". For lists. */
    public String rulesSummary() {
        if (rules.isEmpty()) {
            return "No hours set";
        }
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < rules.size(); i++) {
            HourRule rule = rules.get(i);
            boolean last = i == rules.size() - 1;
            int nextFrom = last ? -1 : rules.get(i + 1).getFromYear();
            String years;
            if (last) {
                years = "year " + rule.getFromYear() + " and up";
            } else if (nextFrom == rule.getFromYear() + 1) {
                years = "year " + rule.getFromYear();
            } else {
                years = "years " + rule.getFromYear() + "-" + (nextFrom - 1);
            }
            parts.add(years + ": " + rule.hoursLabel() + " h");
        }
        String joined = parts.stream().collect(Collectors.joining("; "));
        return Character.toUpperCase(joined.charAt(0)) + joined.substring(1);
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public SeasonType getType() {
        return type;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public LocalDate getEndDate() {
        return endDate;
    }

    /** The hours rules, lowest "from year" first (read-only). */
    public List<HourRule> getRules() {
        return Collections.unmodifiableList(rules);
    }

    public boolean hasRules() {
        return !rules.isEmpty();
    }

    public int getVersion() {
        return version;
    }

    @Override
    public String toString() {
        return "Season[id=" + id + "]";
    }
}
