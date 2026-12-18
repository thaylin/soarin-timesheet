package org.soarin.timesheet.kiosk;

import java.time.Duration;
import org.soarin.timesheet.season.SeasonService.SeasonProgress;

/**
 * What {@link KioskService#scan(String)} returns: everything the kiosk is allowed to show
 * after a scan, and nothing more.
 *
 * <p><b>FERPA:</b> this record is intentionally tiny. It carries the first name + last initial,
 * today's hours, - only if an admin has turned it on - the student's season progress, and - only
 * on a sign-in, only if an admin wrote one - that person's kiosk notice. Never the full name, the
 * student ID, or any other record. If you are tempted to add a field here,
 * remember the kiosk screen is visible to everyone in the shop.
 *
 * <p>(A Java {@code record} is a compact, immutable class: the compiler generates the
 * constructor, the accessor methods such as {@code outcome()}, and {@code equals/hashCode}.)
 *
 * @param outcome     what happened (see {@link ScanOutcome})
 * @param displayName e.g. "Ada L."; {@code null} when the outcome is {@link ScanOutcome#UNKNOWN_ID}
 * @param todayTotal  time in the shop during the current shop day (midnight to midnight,
 *                    America/New_York), including an entry that is still open;
 *                    {@code null} when the outcome is {@link ScanOutcome#UNKNOWN_ID}
 * @param season      season hours vs. requirement, or {@code null} when the kiosk shouldn't show it
 *                    (setting off, no season, or no requirement - see {@code SeasonService.kioskProgressFor})
 * @param notice      the admin's message for this person, only when the outcome is
 *                    {@link ScanOutcome#SIGNED_IN} and they have one (see {@code NoticeService}); else {@code null}
 * @param nextScanIn  how long until this person's next scan will count (GitHub issue #40): the
 *                    repeat-scan window ({@code soarin.duplicate-window}, 60 s) measured from their
 *                    last real scan, minus the time already passed. Never negative. Present for
 *                    every outcome where we identified the person (signed in/out, already signed
 *                    in/out); {@code null} for unrecognised IDs/names. It reveals nothing about the
 *                    student's records - it's the same countdown for everyone - so it's also sent
 *                    for name entry.
 * <p><b>Name entry:</b> when someone signs in or out by typing a name, the person typing may not
 * be that person, so the result carries only the outcome, display name and next-scan countdown -
 * {@code todayTotal}, {@code season} and {@code notice} are always {@code null}.
 */
public record ScanResult(ScanOutcome outcome, String displayName, Duration todayTotal, SeasonProgress season,
                         String notice, Duration nextScanIn) {

    /** The result for an unrecognised ID. Contains no student information at all. */
    public static ScanResult unknown() {
        return new ScanResult(ScanOutcome.UNKNOWN_ID, null, null, null, null, null);
    }

    /** A typed name that didn't match exactly one active person. No student information at all. */
    public static ScanResult unknownName() {
        return new ScanResult(ScanOutcome.UNKNOWN_NAME, null, null, null, null, null);
    }

    /** A typed name while name entry is turned off. */
    public static ScanResult nameEntryOff() {
        return new ScanResult(ScanOutcome.NAME_ENTRY_OFF, null, null, null, null, null);
    }
}
