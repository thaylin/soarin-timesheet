package org.soarin.timesheet.notices;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** The rules for kiosk notices ({@link NoticeService}), against a real database. */
class NoticeServiceTest extends IntegrationTest {

    @Autowired
    private NoticeService notices;

    @Autowired
    private StudentNoticeRepository rows;

    @Autowired
    private TransactionTemplate tx;

    private Student ada;
    private Student bob;

    @BeforeEach
    void setUp() {
        setNow("2026-03-10T15:00");
        ada = createStudent("1001", "Ada", "Lovelace");
        bob = createStudent("1002", "Bob", "Builder");
    }

    /** takeForSignIn must run inside a transaction (the kiosk scan's); this provides one. */
    private Optional<String> takeForSignIn(Student s) {
        return tx.execute(status -> notices.takeForSignIn(s.getId(), clock.instant()));
    }

    // ---- setting ---------------------------------------------------------------------------

    @Test
    void setReplaceAndRemove() {
        notices.set(ada.getId(), "Please see Mr. Lee", false, null, "chris");
        assertThat(notices.info(ada.getId())).hasValueSatisfying(n -> {
            assertThat(n.message()).isEqualTo("Please see Mr. Lee");
            assertThat(n.showOnce()).isFalse();
            assertThat(n.setBy()).isEqualTo("chris");
        });

        notices.set(ada.getId(), "Bring safety glasses", true, LocalDate.parse("2026-03-12"), "pat");
        assertThat(rows.count()).isEqualTo(1);
        assertThat(notices.info(ada.getId())).hasValueSatisfying(n -> {
            assertThat(n.message()).isEqualTo("Bring safety glasses");
            assertThat(n.showOnce()).isTrue();
            assertThat(n.showUntil()).isEqualTo(LocalDate.parse("2026-03-12"));
            assertThat(n.setBy()).isEqualTo("pat");
        });

        notices.remove(ada.getId(), "chris");
        assertThat(notices.info(ada.getId())).isEmpty();
        notices.remove(ada.getId(), "chris"); // removing nothing is fine
    }

    @Test
    void extraSpacesAndLineBreaksAreTidied() {
        notices.set(ada.getId(), "  Please\r\n\r\nsee   Mr. Lee \t ", false, null, "chris");
        assertThat(notices.info(ada.getId()).orElseThrow().message()).isEqualTo("Please see Mr. Lee");
    }

    @Test
    void badNoticesAreRefusedWithFriendlyMessages() {
        assertThatThrownBy(() -> notices.set(ada.getId(), "   ", false, null, "chris"))
                .isInstanceOf(NoticeException.class).hasMessageContaining("type the notice");
        assertThatThrownBy(() -> notices.set(ada.getId(), "x".repeat(201), false, null, "chris"))
                .isInstanceOf(NoticeException.class).hasMessageContaining("200 characters");
        assertThatThrownBy(() -> notices.set(ada.getId(), "Hi", false, LocalDate.parse("2026-03-09"), "chris"))
                .isInstanceOf(NoticeException.class).hasMessageContaining("in the past");
        assertThatThrownBy(() -> notices.set(999_999L, "Hi", false, null, "chris"))
                .isInstanceOf(NoticeException.class);
        assertThat(rows.count()).isZero();

        // Exactly 200 characters, and "until today", are fine.
        notices.set(ada.getId(), "x".repeat(200), false, LocalDate.parse("2026-03-10"), "chris");
        assertThat(rows.count()).isEqualTo(1);
    }

    @Test
    void idsWithNoticeForTheListPages() {
        notices.set(bob.getId(), "Hi", false, null, "chris");
        assertThat(notices.idsWithNotice(List.of(ada.getId(), bob.getId()))).containsExactly(bob.getId());
        assertThat(notices.idsWithNotice(List.of())).isEmpty();
    }

    // ---- at the kiosk ----------------------------------------------------------------------

    @Test
    void untilRemovedNoticesShowAtEverySignIn() {
        notices.set(ada.getId(), "Please see Mr. Lee", false, null, "chris");

        assertThat(takeForSignIn(ada)).hasValue("Please see Mr. Lee");
        assertThat(takeForSignIn(ada)).hasValue("Please see Mr. Lee");
        assertThat(takeForSignIn(bob)).isEmpty();
    }

    @Test
    void showOnceNoticesAreRemovedAfterBeingShown() {
        notices.set(ada.getId(), "Welcome back!", true, null, "chris");

        assertThat(takeForSignIn(ada)).hasValue("Welcome back!");
        assertThat(takeForSignIn(ada)).isEmpty();
        assertThat(rows.count()).isZero();
    }

    @Test
    void showUntilIncludesThatWholeShopDayThenTheNoticeIsRemoved() {
        notices.set(ada.getId(), "Forms due Friday", false, LocalDate.parse("2026-03-13"), "chris");

        setNow("2026-03-13T23:59");      // last day, late evening (New York time)
        assertThat(takeForSignIn(ada)).hasValue("Forms due Friday");

        setNow("2026-03-14T00:00");      // the next shop day
        assertThat(takeForSignIn(ada)).isEmpty();
        assertThat(rows.count()).isZero(); // expired notices are cleaned up
    }

    @Test
    void aShowOnceNoticeChangedByAnAdminMeanwhileIsNotLost() {
        notices.set(ada.getId(), "Old message", true, null, "chris");
        StudentNotice read = rows.findById(ada.getId()).orElseThrow();

        notices.set(ada.getId(), "New message", true, null, "pat"); // the admin saves first...

        // ...then the kiosk tries to delete the version it read: nothing happens.
        int deleted = tx.execute(status -> rows.deleteIfUnchanged(ada.getId(), read.getVersion()));
        assertThat(deleted).isZero();
        assertThat(notices.info(ada.getId()).orElseThrow().message()).isEqualTo("New message");
    }

    @Test
    void toStringNeverContainsTheMessage() {
        notices.set(ada.getId(), "Secret-ish reminder", false, null, "chris");
        assertThat(rows.findById(ada.getId()).orElseThrow().toString()).doesNotContain("Secret");
    }
}
