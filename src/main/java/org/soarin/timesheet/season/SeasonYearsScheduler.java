package org.soarin.timesheet.season;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Records ("freezes") years of service for the active season once at start-up and every night a
 * little after midnight, so a season's numbers are captured on its first day even if nobody opens
 * the admin area (see {@link SeasonYearsService}).
 *
 * <p>Works like {@code AutoCloseScheduler} (read its comment for how {@code @Scheduled} cron
 * expressions and {@code @ConditionalOnProperty} work). The tests turn scheduling off and call
 * {@link SeasonYearsService} directly.
 */
@Component
@ConditionalOnProperty(name = "soarin.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class SeasonYearsScheduler {

    private final SeasonYearsService years;

    public SeasonYearsScheduler(SeasonYearsService years) {
        this.years = years;
    }

    /** 00:10:00 shop time every day (after the midnight auto sign-out at 00:00:05). */
    @Scheduled(cron = "0 10 0 * * *", zone = "${soarin.zone:America/New_York}")
    public void nightly() {
        years.freezeActiveSeason();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        years.freezeActiveSeason();
    }
}
