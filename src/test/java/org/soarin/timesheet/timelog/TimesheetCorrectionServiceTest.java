package org.soarin.timesheet.timelog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.kiosk.KioskService;
import org.soarin.timesheet.kiosk.ScanOutcome;
import org.soarin.timesheet.kiosk.ScanResult;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Integration tests for admin timesheet corrections ({@link TimesheetCorrectionService}) against
 * real PostgreSQL. Times are New York local time unless they end in "Z".
 */
class TimesheetCorrectionServiceTest extends IntegrationTest {

    @Autowired
    private TimesheetCorrectionService corrections;

    @Autowired
    private TimeEntryAuditRepository audits;

    @Autowired
    private AutoCloseService autoClose;

    @Autowired
    private KioskService kiosk;

    private Student ada;

    @BeforeEach
    void addStudent() {
        ada = createStudent("1001", "Ada", "Lovelace");
    }

    private static LocalDateTime local(String text) {
        return LocalDateTime.parse(text);
    }

    /** Creates an entry auto-closed at midnight, as if Ada forgot to scan out on Nov 14. */
    private TimeEntry autoClosedEntry() {
        setNow("2026-11-14T16:00");
        kiosk.scan("1001");
        setNow("2026-11-15T00:00:05");
        autoClose.closeEntriesFromPreviousDays();
        setNow("2026-11-15T09:00");
        return allEntries().get(0);
    }

    private TimeEntry reload(TimeEntry entry) {
        return entries.findById(entry.getId()).orElseThrow();
    }

    @Nested
    class FixingAndConfirming {

        @Test
        void settingTheRealSignOutTimeFixesAnAutoClosedEntry() {
            TimeEntry entry = autoClosedEntry();
            assertThat(entry.isNeedsReview()).isTrue();

            corrections.editEntry(entry.getId(), entry.getVersion(), local("2026-11-14T16:00"), local("2026-11-14T20:30"),
                    "Left at 8:30 per Coach S.", "chris");

            TimeEntry fixed = reload(entry);
            assertThat(fixed.getSignedOutAt()).isEqualTo(newYork("2026-11-14T20:30"));
            assertThat(fixed.getCloseReason()).isEqualTo(CloseReason.MANUAL);
            assertThat(fixed.isNeedsReview()).isFalse();

            List<TimeEntryAudit> history = audits.findByTimeEntryIdOrderByCreatedAtDescIdDesc(entry.getId());
            assertThat(history).hasSize(1);
            TimeEntryAudit audit = history.get(0);
            assertThat(audit.getAction()).isEqualTo(AuditAction.EDITED);
            assertThat(audit.getOldSignedOutAt()).isEqualTo(Instant.parse("2026-11-15T05:00:00Z")); // midnight
            assertThat(audit.getNewSignedOutAt()).isEqualTo(newYork("2026-11-14T20:30"));
            assertThat(audit.getReason()).isEqualTo("Left at 8:30 per Coach S.");
            assertThat(audit.getAdminUsername()).isEqualTo("chris");
            assertThat(audit.getStudentId()).isEqualTo(ada.getId());
        }

        @Test
        void confirmingKeepsTheTimesAndClearsTheFlag() {
            TimeEntry entry = autoClosedEntry();

            corrections.confirmEntry(entry.getId(), "  ", "chris");

            TimeEntry confirmed = reload(entry);
            assertThat(confirmed.isNeedsReview()).isFalse();
            assertThat(confirmed.getCloseReason()).isEqualTo(CloseReason.AUTO_MIDNIGHT);
            assertThat(confirmed.getSignedOutAt()).isEqualTo(entry.getSignedOutAt());
            TimeEntryAudit audit = audits.findByTimeEntryIdOrderByCreatedAtDescIdDesc(entry.getId()).get(0);
            assertThat(audit.getAction()).isEqualTo(AuditAction.CONFIRMED);
            assertThat(audit.getReason()).isEqualTo(TimesheetCorrectionService.DEFAULT_CONFIRM_REASON);
        }

        @Test
        void anEntryThatDoesNotNeedReviewCannotBeConfirmed() {
            TimeEntry entry = autoClosedEntry();
            corrections.confirmEntry(entry.getId(), null, "chris");

            assertThatThrownBy(() -> corrections.confirmEntry(entry.getId(), null, "chris"))
                    .isInstanceOf(TimesheetException.class).hasMessageContaining("doesn't need review");
        }

        @Test
        void savingUnchangedTimesIsRejectedAndPointsToConfirm() {
            TimeEntry entry = autoClosedEntry();

            assertThatThrownBy(() -> corrections.editEntry(entry.getId(), entry.getVersion(), local("2026-11-14T16:00"),
                    local("2026-11-15T00:00"), "no change", "chris"))
                    .isInstanceOf(TimesheetException.class).hasMessageContaining("Confirm");
        }
    }

    @Nested
    class AddingEntries {

        @Test
        void aMissedEntryIsAddedClosedAndAudited() {
            setNow("2026-11-15T18:00");

            TimeEntry added = corrections.addEntry(ada.getId(), local("2026-11-15T15:00"), local("2026-11-15T17:00"),
                    "Badge at home", "chris");

            assertThat(added.getCloseReason()).isEqualTo(CloseReason.MANUAL);
            assertThat(added.isOpen()).isFalse();
            TimeEntryAudit audit = audits.findByTimeEntryIdOrderByCreatedAtDescIdDesc(added.getId()).get(0);
            assertThat(audit.getAction()).isEqualTo(AuditAction.ADDED);
            assertThat(audit.getOldSignedInAt()).isNull();
            assertThat(audit.getNewSignedInAt()).isEqualTo(newYork("2026-11-15T15:00"));
        }

        @Test
        void addedTimeCountsTowardsTodaysHoursAtTheKiosk() {
            setNow("2026-11-15T18:00");
            corrections.addEntry(ada.getId(), local("2026-11-15T15:00"), local("2026-11-15T17:00"), "Badge at home", "chris");

            ScanResult scan = kiosk.scan("1001");

            assertThat(scan.outcome()).isEqualTo(ScanOutcome.SIGNED_IN);
            assertThat(scan.todayTotal()).isEqualTo(Duration.ofHours(2));
        }

        @Test
        void fallBackNightCountsRealElapsedTime() {
            // 00:30 EDT -> 03:00 EST on 2026-11-01 is 3.5 real hours (1:00-2:00 happens twice).
            setNow("2026-11-02T12:00");

            TimeEntry added = corrections.addEntry(ada.getId(), local("2026-11-01T00:30"), local("2026-11-01T03:00"),
                    "Overnight build", "chris");

            assertThat(Duration.between(added.getSignedInAt(), added.getSignedOutAt())).isEqualTo(Duration.ofMinutes(210));
        }

        @Test
        void bothTimesAreRequired() {
            assertThatThrownBy(() -> corrections.addEntry(ada.getId(), local("2026-01-15T10:00"), null, "x reason", "chris"))
                    .isInstanceOf(TimesheetException.class).hasMessageContaining("both");
        }
    }

    @Nested
    class Rules {

        @Test
        void signOutMustBeAfterSignIn() {
            assertThatThrownBy(() -> corrections.addEntry(ada.getId(), local("2026-01-15T12:00"), local("2026-01-15T11:00"),
                    "typo test", "chris")).isInstanceOf(TimesheetException.class).hasMessageContaining("after");
            assertThatThrownBy(() -> corrections.addEntry(ada.getId(), local("2026-01-15T12:00"), local("2026-01-15T12:00"),
                    "typo test", "chris")).isInstanceOf(TimesheetException.class).hasMessageContaining("after");
        }

        @Test
        void timesCannotBeInTheFuture() {
            setNow("2026-01-15T15:00");
            assertThatThrownBy(() -> corrections.addEntry(ada.getId(), local("2026-01-15T14:00"), local("2026-01-15T16:00"),
                    "future test", "chris")).isInstanceOf(TimesheetException.class).hasMessageContaining("future");
        }

        @Test
        void anEntryCannotBeLongerThan24Hours() {
            setNow("2026-01-20T12:00");
            assertThatThrownBy(() -> corrections.addEntry(ada.getId(), local("2026-01-15T10:00"), local("2026-01-16T10:01"),
                    "too long", "chris")).isInstanceOf(TimesheetException.class).hasMessageContaining("24 hours");
        }

        @Test
        void entriesMayNotOverlap() {
            setNow("2026-01-15T20:00");
            corrections.addEntry(ada.getId(), local("2026-01-15T15:00"), local("2026-01-15T17:00"), "first", "chris");

            assertThatThrownBy(() -> corrections.addEntry(ada.getId(), local("2026-01-15T16:30"), local("2026-01-15T18:00"),
                    "second", "chris")).isInstanceOf(TimesheetException.class).hasMessageContaining("overlap");
            // Touching end-to-start is fine.
            corrections.addEntry(ada.getId(), local("2026-01-15T17:00"), local("2026-01-15T18:00"), "second", "chris");
        }

        @Test
        void anAddedEntryMayNotOverlapTheStudentsCurrentOpenEntry() {
            setNow("2026-01-15T15:00");
            kiosk.scan("1001"); // signed in at 15:00, still in
            setNow("2026-01-15T17:00");

            assertThatThrownBy(() -> corrections.addEntry(ada.getId(), local("2026-01-15T14:00"), local("2026-01-15T16:00"),
                    "overlap open", "chris")).isInstanceOf(TimesheetException.class).hasMessageContaining("overlap");
        }

        @Test
        void aReasonIsRequired() {
            setNow("2026-01-15T20:00");
            assertThatThrownBy(() -> corrections.addEntry(ada.getId(), local("2026-01-15T15:00"), local("2026-01-15T17:00"),
                    "  ", "chris")).isInstanceOf(TimesheetException.class).hasMessageContaining("reason");
            assertThatThrownBy(() -> corrections.addEntry(ada.getId(), local("2026-01-15T15:00"), local("2026-01-15T17:00"),
                    "x".repeat(501), "chris")).isInstanceOf(TimesheetException.class).hasMessageContaining("reason");
        }

        @Test
        void rejectedChangesSaveNothingAndWriteNoHistory() {
            setNow("2026-01-15T20:00");
            try {
                corrections.addEntry(ada.getId(), local("2026-01-15T17:00"), local("2026-01-15T15:00"), "backwards", "chris");
            } catch (TimesheetException expected) {
                // expected
            }
            assertThat(entries.count()).isZero();
            assertThat(audits.count()).isZero();
        }
    }

    @Nested
    class OpenEntries {

        @Test
        void givingTodaysOpenEntryASignOutClosesIt() {
            setNow("2026-01-15T15:00");
            kiosk.scan("1001");
            setNow("2026-01-15T19:00");
            TimeEntry open = allEntries().get(0);

            corrections.editEntry(open.getId(), open.getVersion(), local("2026-01-15T15:00"), local("2026-01-15T18:00"), "Forgot to scan out", "chris");

            TimeEntry closed = reload(open);
            assertThat(closed.isOpen()).isFalse();
            assertThat(closed.getCloseReason()).isEqualTo(CloseReason.MANUAL);
            // Their next scan starts a new visit.
            assertThat(kiosk.scan("1001").outcome()).isEqualTo(ScanOutcome.SIGNED_IN);
        }

        @Test
        void todaysOpenEntryCanHaveItsSignInFixedAndStayOpen() {
            setNow("2026-01-15T15:20");
            kiosk.scan("1001");
            TimeEntry open = allEntries().get(0);

            corrections.editEntry(open.getId(), open.getVersion(), local("2026-01-15T15:00"), null, "Arrived 15:00, scanned late", "chris");

            TimeEntry fixed = reload(open);
            assertThat(fixed.isOpen()).isTrue();
            assertThat(fixed.getSignedInAt()).isEqualTo(newYork("2026-01-15T15:00"));
        }

        @Test
        void aFinishedEntryCannotBeReopened() {
            setNow("2026-01-15T20:00");
            TimeEntry done = corrections.addEntry(ada.getId(), local("2026-01-15T15:00"), local("2026-01-15T17:00"), "added", "chris");

            assertThatThrownBy(() -> corrections.editEntry(done.getId(), done.getVersion(), local("2026-01-15T15:00"), null, "reopen", "chris"))
                    .isInstanceOf(TimesheetException.class).hasMessageContaining("sign-out time");
        }

        @Test
        void onlyAnEntryThatStartedTodayMayStayOpen() {
            // An open entry left over from yesterday (the midnight job hasn't run yet).
            setNow("2026-01-14T15:00");
            kiosk.scan("1001");
            setNow("2026-01-15T09:00");
            TimeEntry leftOver = allEntries().get(0);

            assertThatThrownBy(() -> corrections.editEntry(leftOver.getId(), leftOver.getVersion(), local("2026-01-14T14:00"), null,
                    "fix start", "chris")).isInstanceOf(TimesheetException.class).hasMessageContaining("started today");
        }
    }

    /**
     * Two admins open the same entry; the first saves; the second saves later from their now
     * out-of-date page. The second save must be refused rather than overwrite the first
     * (Codex review on PR #6). The "version" is what the edit page sends back.
     */
    @Nested
    class StaleForms {

        @Test
        void anEditFromAPageOpenedBeforeAnotherAdminSavedIsRefused() {
            TimeEntry entry = autoClosedEntry();
            int versionShownOnBothPages = entry.getVersion();

            corrections.editEntry(entry.getId(), versionShownOnBothPages, local("2026-11-14T16:00"),
                    local("2026-11-14T20:30"), "Admin A: left at 8:30", "alice");

            assertThatThrownBy(() -> corrections.editEntry(entry.getId(), versionShownOnBothPages,
                    local("2026-11-14T16:00"), local("2026-11-14T18:00"), "Admin B: left at 6", "bob"))
                    .isInstanceOf(StaleEntryException.class);
            assertThat(reload(entry).getSignedOutAt()).isEqualTo(newYork("2026-11-14T20:30"));
            assertThat(audits.findByTimeEntryIdOrderByCreatedAtDescIdDesc(entry.getId())).hasSize(1);
        }

        @Test
        void aKioskScanAfterThePageWasOpenedAlsoMakesItStale() {
            setNow("2026-01-15T15:00");
            kiosk.scan("1001");
            TimeEntry open = allEntries().get(0);
            int versionOnPage = open.getVersion();
            setNow("2026-01-15T17:00");
            kiosk.scan("1001"); // signed out at the kiosk while the admin had the page open

            assertThatThrownBy(() -> corrections.editEntry(open.getId(), versionOnPage, local("2026-01-15T15:00"),
                    local("2026-01-15T16:00"), "fix", "chris")).isInstanceOf(StaleEntryException.class);
            assertThat(reload(open).getSignedOutAt()).isEqualTo(newYork("2026-01-15T17:00"));
        }

        @Test
        void aDeleteFromAStalePageIsRefused() {
            TimeEntry entry = autoClosedEntry();
            int versionOnPage = entry.getVersion();
            corrections.editEntry(entry.getId(), versionOnPage, local("2026-11-14T16:00"),
                    local("2026-11-14T20:30"), "Left at 8:30", "alice");

            assertThatThrownBy(() -> corrections.deleteEntry(entry.getId(), versionOnPage, "duplicate?", "bob"))
                    .isInstanceOf(StaleEntryException.class);
            assertThat(entries.findById(entry.getId())).isPresent();
        }
    }

    @Nested
    class Deleting {

        @Test
        void deletingRemovesTheEntryButKeepsItsHistory() {
            setNow("2026-01-15T20:00");
            TimeEntry entry = corrections.addEntry(ada.getId(), local("2026-01-15T15:00"), local("2026-01-15T17:00"),
                    "added by mistake", "chris");

            corrections.deleteEntry(entry.getId(), entry.getVersion(), "Wrong student", "pat");

            assertThat(entries.findById(entry.getId())).isEmpty();
            List<TimeEntryAudit> history = audits.findByTimeEntryIdOrderByCreatedAtDescIdDesc(entry.getId());
            assertThat(history).extracting(TimeEntryAudit::getAction)
                    .containsExactly(AuditAction.DELETED, AuditAction.ADDED);
            TimeEntryAudit deletion = history.get(0);
            assertThat(deletion.getOldSignedInAt()).isEqualTo(newYork("2026-01-15T15:00"));
            assertThat(deletion.getNewSignedInAt()).isNull();
            assertThat(deletion.getAdminUsername()).isEqualTo("pat");
            assertThat(audits.findTop50ByStudentIdOrderByCreatedAtDescIdDesc(ada.getId())).hasSize(2);
        }

        @Test
        void deletingNeedsAReason() {
            setNow("2026-01-15T20:00");
            TimeEntry entry = corrections.addEntry(ada.getId(), local("2026-01-15T15:00"), local("2026-01-15T17:00"),
                    "added", "chris");

            assertThatThrownBy(() -> corrections.deleteEntry(entry.getId(), entry.getVersion(), "", "chris"))
                    .isInstanceOf(TimesheetException.class);
            assertThat(entries.findById(entry.getId())).isPresent();
        }

        @Test
        void missingEntryIsReported() {
            assertThatThrownBy(() -> corrections.deleteEntry(999_999L, 0, "reason here", "chris"))
                    .isInstanceOf(TimesheetException.class).hasMessageContaining("not found");
        }
    }
}
