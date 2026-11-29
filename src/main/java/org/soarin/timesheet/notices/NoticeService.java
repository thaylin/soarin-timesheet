package org.soarin.timesheet.notices;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.soarin.timesheet.student.StudentRepository;
import org.soarin.timesheet.time.ShopCalendar;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Kiosk notices: one short message per person, shown on the kiosk when they sign in.
 *
 * <h2>Rules</h2>
 * <ul>
 *   <li>Shown only when the kiosk records a <b>sign-in</b> - not on sign-out, and not on a repeat
 *       scan within the 60-second window ({@code KioskService} calls {@link #takeForSignIn}).</li>
 *   <li><b>Show once</b> notices are deleted as soon as they've been shown. Others stay until an
 *       admin removes them or their <b>show until</b> date has passed (that date's shop day is the
 *       last one it's shown on, New York time).</li>
 *   <li>At most {@value #MAX_LENGTH} characters, on one line (extra spaces and line breaks are
 *       tidied into single spaces) - it has to fit on the kiosk screen.</li>
 * </ul>
 *
 * <h2>Privacy (FERPA)</h2>
 * The kiosk screen is visible to everyone nearby. The admin page says so next to the box: notices
 * are for reminders, never grades, health or discipline. The message is never written to the logs
 * (only the person's internal id), and {@link StudentNotice#toString()} leaves it out too.
 */
@Service
public class NoticeService {

    private static final Logger log = LoggerFactory.getLogger(NoticeService.class);

    /** Longest notice, in characters (also the database column size in V9). */
    public static final int MAX_LENGTH = 200;

    /** What the edit page shows about a person's current notice. */
    public record NoticeInfo(String message, boolean showOnce, LocalDate showUntil, String setBy, Instant setAt) {
    }

    private final StudentNoticeRepository notices;
    private final StudentRepository people;
    private final ShopCalendar calendar;
    private final Clock clock;

    public NoticeService(StudentNoticeRepository notices, StudentRepository people, ShopCalendar calendar,
                         Clock clock) {
        this.notices = notices;
        this.people = people;
        this.calendar = calendar;
        this.clock = clock;
    }

    /**
     * Sets (or replaces) a person's notice.
     *
     * @param showUntil last day to show it, or {@code null} for no end date
     * @throws NoticeException with an admin-friendly message if it can't be saved
     */
    @Transactional
    public void set(long personId, String message, boolean showOnce, LocalDate showUntil, String actorUsername) {
        if (!people.existsById(personId)) {
            throw new NoticeException("That person doesn't exist.");
        }
        String text = tidy(message);
        if (text.isEmpty()) {
            throw new NoticeException("Please type the notice.");
        }
        if (text.length() > MAX_LENGTH) {
            throw new NoticeException("Please keep the notice to " + MAX_LENGTH
                    + " characters or fewer, so it fits on the kiosk screen.");
        }
        Instant now = clock.instant();
        if (showUntil != null && showUntil.isBefore(calendar.shopDate(now))) {
            throw new NoticeException("The \"show until\" date is in the past.");
        }
        StudentNotice notice = notices.findById(personId).orElseGet(() -> new StudentNotice(personId));
        notice.replace(text, showOnce, showUntil, actorUsername, now);
        notices.save(notice);
        log.info("Admin '{}' set the kiosk notice for person id {} (showOnce={}, until={})",
                actorUsername, personId, showOnce, showUntil);
    }

    /** Removes a person's notice, if they have one. */
    @Transactional
    public void remove(long personId, String actorUsername) {
        if (notices.existsById(personId)) {
            notices.deleteById(personId);
            log.info("Admin '{}' removed the kiosk notice for person id {}", actorUsername, personId);
        }
    }

    /** The person's current notice, if any (for the edit page). */
    @Transactional(readOnly = true)
    public Optional<NoticeInfo> info(long personId) {
        return notices.findById(personId)
                .map(n -> new NoticeInfo(n.getMessage(), n.isShowOnce(), n.getShowUntil(), n.getSetBy(), n.getSetAt()));
    }

    /** Which of these people have a notice (ids only, for the list pages). */
    @Transactional(readOnly = true)
    public Set<Long> idsWithNotice(Collection<Long> personIds) {
        return personIds.isEmpty() ? Set.of() : new HashSet<>(notices.findIdsWithNotice(personIds));
    }

    /**
     * Called by the kiosk, inside the scan's transaction, when it has just recorded a sign-in.
     * Returns the message to show (if any), and removes the notice when it was "show once" or
     * has expired.
     * <p>
     * {@code MANDATORY} = must be called inside an existing transaction (the scan's), so the
     * delete is saved or cancelled together with the sign-in.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> takeForSignIn(long personId, Instant now) {
        Optional<StudentNotice> found = notices.findById(personId);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        StudentNotice notice = found.get();
        if (notice.expiredOn(calendar.shopDate(now))) {
            notices.deleteIfUnchanged(personId, notice.getVersion());
            log.debug("Kiosk notice for person id {} had expired; removed", personId);
            return Optional.empty();
        }
        if (notice.isShowOnce()) {
            // If an admin changed the notice at this very moment, nothing is deleted and their new
            // one is shown next time (see StudentNoticeRepository.deleteIfUnchanged).
            notices.deleteIfUnchanged(personId, notice.getVersion());
            log.debug("Show-once kiosk notice for person id {} shown and removed", personId);
        }
        return Optional.of(notice.getMessage());
    }

    /** Trims, and turns runs of spaces/line breaks into single spaces. */
    static String tidy(String message) {
        return message == null ? "" : message.strip().replaceAll("\\s+", " ");
    }
}
