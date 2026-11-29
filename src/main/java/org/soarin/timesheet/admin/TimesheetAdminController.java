package org.soarin.timesheet.admin;

import java.security.Principal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import org.soarin.timesheet.photos.PhotoService;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentException;
import org.soarin.timesheet.student.StudentService;
import org.soarin.timesheet.time.ShopCalendar;
import org.soarin.timesheet.timelog.StaleEntryException;
import org.soarin.timesheet.timelog.TimeEntry;
import org.soarin.timesheet.timelog.TimesheetCorrectionService;
import org.soarin.timesheet.timelog.TimesheetException;
import org.soarin.timesheet.timelog.TimesheetService;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Admin pages for reviewing and correcting the time log.
 *
 * <table>
 *   <caption>Pages</caption>
 *   <tr><th>Request</th><th>What it does</th></tr>
 *   <tr><td>GET  /admin/timesheets</td><td>Entries needing review + who's signed in now</td></tr>
 *   <tr><td>POST /admin/timesheets/entries/{id}/confirm</td><td>Accept a flagged entry as recorded</td></tr>
 *   <tr><td>GET  /admin/students/{id}/timesheet?from=&amp;to=</td><td>A student's entries by day, totals, history</td></tr>
 *   <tr><td>GET/POST /admin/students/{id}/timesheet/new</td><td>Add a missed entry</td></tr>
 *   <tr><td>GET/POST /admin/timesheets/entries/{id}</td><td>Edit an entry's times</td></tr>
 *   <tr><td>POST /admin/timesheets/entries/{id}/delete</td><td>Delete an entry recorded by mistake</td></tr>
 * </table>
 *
 * <p>All the rules (and the audit trail) are in {@link TimesheetCorrectionService}; this class
 * only moves data between the forms and that service. URLs use internal ids only (FERPA).
 */
@Controller
public class TimesheetAdminController {

    /**
     * Shown when a submitted time couldn't be read at all. Without this check Spring would leave the
     * field empty, and an empty sign-out on today's open entry means "still signed in" - so a garbled
     * value would silently be saved as something else.
     */
    static final String UNREADABLE_TIMES =
            "A date or time couldn't be read - please pick it with the date/time selector and try again.";

    private final TimesheetService timesheets;
    private final TimesheetCorrectionService corrections;
    private final StudentService students;
    private final ShopCalendar calendar;
    private final PhotoService photos;

    public TimesheetAdminController(TimesheetService timesheets, TimesheetCorrectionService corrections,
                                    StudentService students, ShopCalendar calendar, PhotoService photos) {
        this.timesheets = timesheets;
        this.corrections = corrections;
        this.students = students;
        this.calendar = calendar;
        this.photos = photos;
    }

    // ---- review queue ----------------------------------------------------------------------

    @GetMapping("/admin/timesheets")
    public String overview(Model model) {
        model.addAttribute("needsReview", timesheets.needingReview());
        model.addAttribute("signedIn", timesheets.signedInNow());
        return "admin/timesheets/overview";
    }

    /**
     * Accepts a flagged entry as recorded. {@code returnTo=student} sends the admin back to the
     * student's timesheet instead of the review list.
     */
    @PostMapping("/admin/timesheets/entries/{id}/confirm")
    public String confirm(@PathVariable long id,
                          @RequestParam(name = "note", required = false) String note,
                          @RequestParam(name = "returnTo", defaultValue = "review") String returnTo,
                          Principal admin, RedirectAttributes redirect) {
        TimeEntry entry = loadEntry(id);
        try {
            corrections.confirmEntry(id, note, admin.getName());
            redirect.addFlashAttribute("message", "Entry confirmed.");
        } catch (TimesheetException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "student".equals(returnTo)
                ? redirectToTimesheet(entry)
                : "redirect:/admin/timesheets";
    }

    // ---- a student's timesheet -------------------------------------------------------------

    @GetMapping("/admin/students/{studentId}/timesheet")
    public String studentTimesheet(@PathVariable long studentId,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                   Model model) {
        loadStudent(studentId);
        TimesheetService.StudentTimesheet timesheet;
        try {
            timesheet = timesheets.forStudent(studentId, from, to);
        } catch (TimesheetException rangeProblem) {
            // A bad date range: explain, and show the default range instead.
            model.addAttribute("error", rangeProblem.getMessage());
            timesheet = timesheets.forStudent(studentId, null, null);
        }
        model.addAttribute("timesheet", timesheet);
        model.addAttribute("history", timesheets.historyOfStudent(studentId));
        model.addAttribute("hasPhoto", photos.info(studentId).isPresent());
        return "admin/timesheets/student";
    }

    // ---- add -------------------------------------------------------------------------------

    @GetMapping("/admin/students/{studentId}/timesheet/new")
    public String newEntryForm(@PathVariable long studentId, Model model) {
        model.addAttribute("student", loadStudent(studentId));
        model.addAttribute("form", new TimeEntryForm());
        return "admin/timesheets/entry-form";
    }

    @PostMapping("/admin/students/{studentId}/timesheet")
    public String addEntry(@PathVariable long studentId, @ModelAttribute("form") TimeEntryForm form,
                           BindingResult errors, Principal admin, Model model, RedirectAttributes redirect) {
        Student student = loadStudent(studentId);
        if (errors.hasErrors()) {
            model.addAttribute("student", student);
            model.addAttribute("error", UNREADABLE_TIMES);
            return "admin/timesheets/entry-form";
        }
        try {
            TimeEntry added = corrections.addEntry(studentId, form.getSignedIn(), form.getSignedOut(),
                    form.getReason(), admin.getName());
            redirect.addFlashAttribute("message", "Entry added.");
            return redirectToTimesheet(studentId, calendar.shopDate(added.getSignedInAt()));
        } catch (TimesheetException e) {
            model.addAttribute("student", student);
            model.addAttribute("error", e.getMessage());
            return "admin/timesheets/entry-form";
        }
    }

    // ---- edit / delete ---------------------------------------------------------------------

    @GetMapping("/admin/timesheets/entries/{id}")
    public String editEntryForm(@PathVariable long id, Model model) {
        TimeEntry entry = loadEntry(id);
        return showEditForm(entry, formFor(entry), model);
    }

    /**
     * Saves an edit. The form carries the entry's version from when the page was opened; if the
     * entry changed since (another admin, a scan, the midnight job), the service refuses and we send
     * the admin back to a fresh edit page showing the current times.
     */
    @PostMapping("/admin/timesheets/entries/{id}")
    public String editEntry(@PathVariable long id, @ModelAttribute("form") TimeEntryForm form,
                            BindingResult errors, Principal admin, Model model, RedirectAttributes redirect) {
        TimeEntry entry = loadEntry(id);
        if (errors.hasErrors()) {
            model.addAttribute("error", UNREADABLE_TIMES);
            return showEditForm(entry, form, model);
        }
        try {
            TimeEntry saved = corrections.editEntry(id, versionOrStale(form.getVersion()), form.getSignedIn(),
                    form.getSignedOut(), form.getReason(), admin.getName());
            redirect.addFlashAttribute("message", "Entry updated.");
            return redirectToTimesheet(entry.getStudent().getId(), calendar.shopDate(saved.getSignedInAt()));
        } catch (StaleEntryException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            return "redirect:/admin/timesheets/entries/" + id;
        } catch (TimesheetException e) {
            model.addAttribute("error", e.getMessage());
            return showEditForm(entry, form, model);
        }
    }

    @PostMapping("/admin/timesheets/entries/{id}/delete")
    public String deleteEntry(@PathVariable long id,
                              @RequestParam(name = "deleteReason", required = false) String reason,
                              @RequestParam(name = "version", required = false) Integer version,
                              Principal admin, Model model, RedirectAttributes redirect) {
        TimeEntry entry = loadEntry(id);
        try {
            corrections.deleteEntry(id, versionOrStale(version), reason, admin.getName());
            redirect.addFlashAttribute("message", "Entry deleted. Its history is kept below.");
            return redirectToTimesheet(entry);
        } catch (StaleEntryException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            return "redirect:/admin/timesheets/entries/" + id;
        } catch (TimesheetException e) {
            model.addAttribute("error", e.getMessage());
            return showEditForm(entry, formFor(entry), model);
        }
    }

    /**
     * Someone else (another admin, or a kiosk scan) changed the same entry at the same moment.
     * The optimistic lock stopped this request from overwriting it; nothing was saved.
     */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public String concurrentChange(RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", "This entry was changed by someone else at the same moment, so your "
                + "change was not saved. Please check it and try again.");
        return "redirect:/admin/timesheets";
    }

    // ---- helpers ---------------------------------------------------------------------------

    /** The edit form pre-filled from the entry: shop-local times to the minute, plus its version. */
    private TimeEntryForm formFor(TimeEntry entry) {
        TimeEntryForm form = new TimeEntryForm();
        form.setSignedIn(calendar.toShopTime(entry.getSignedInAt()).truncatedTo(ChronoUnit.MINUTES));
        if (!entry.isOpen()) {
            form.setSignedOut(calendar.toShopTime(entry.getSignedOutAt()).truncatedTo(ChronoUnit.MINUTES));
        }
        form.setVersion(entry.getVersion());
        return form;
    }

    /** A form without a version can't prove it's up to date, so treat it as stale. */
    private static int versionOrStale(Integer version) {
        if (version == null) {
            throw new StaleEntryException();
        }
        return version;
    }

    private String showEditForm(TimeEntry entry, TimeEntryForm form, Model model) {
        model.addAttribute("entry", entry);
        model.addAttribute("student", entry.getStudent());
        model.addAttribute("form", form);
        model.addAttribute("history", timesheets.historyOfEntry(entry.getId()));
        return "admin/timesheets/entry-form";
    }

    private Student loadStudent(long studentId) {
        try {
            return students.get(studentId);
        } catch (StudentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private TimeEntry loadEntry(long entryId) {
        try {
            return timesheets.entry(entryId);
        } catch (TimesheetException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private String redirectToTimesheet(TimeEntry entry) {
        return redirectToTimesheet(entry.getStudent().getId(), calendar.shopDate(entry.getSignedInAt()));
    }

    /**
     * Back to the student's timesheet, showing a range that includes {@code day} (the default
     * range if it's recent, otherwise two weeks around it).
     */
    private String redirectToTimesheet(long studentId, LocalDate day) {
        LocalDate today = timesheets.today();
        if (!day.isBefore(today.minusDays(TimesheetService.DEFAULT_RANGE_DAYS - 1))) {
            return "redirect:/admin/students/" + studentId + "/timesheet";
        }
        LocalDate to = day.plusDays(7).isAfter(today) ? today : day.plusDays(7);
        return "redirect:/admin/students/" + studentId + "/timesheet?from=" + day.minusDays(6) + "&to=" + to;
    }
}
