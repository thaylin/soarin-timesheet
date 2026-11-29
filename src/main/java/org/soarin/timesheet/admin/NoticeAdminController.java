package org.soarin.timesheet.admin;

import java.security.Principal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import org.soarin.timesheet.notices.NoticeException;
import org.soarin.timesheet.notices.NoticeService;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentException;
import org.soarin.timesheet.student.StudentService;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Kiosk notices (students and mentors), set from the "Kiosk notice" box on a person's edit page.
 * Both URLs are <b>admin role only</b> - they aren't in {@code SecurityConfig.MENTOR_READABLE_PAGES}.
 *
 * <table>
 *   <caption>URLs</caption>
 *   <tr><td>POST /admin/people/{id}/notice</td><td>set / replace (fields: message, showOnce, showUntil)</td></tr>
 *   <tr><td>POST /admin/people/{id}/notice/delete</td><td>remove</td></tr>
 * </table>
 * After either, the admin goes back to the person's edit page with a message at the top.
 * All the rules (length, dates, show once) are in {@link NoticeService}.
 */
@Controller
public class NoticeAdminController {

    private final NoticeService notices;
    private final StudentService people;

    public NoticeAdminController(NoticeService notices, StudentService people) {
        this.notices = notices;
        this.people = people;
    }

    /**
     * Saves the notice. {@code showUntil} arrives as text ("2026-12-19" from the date picker, or
     * empty) and is parsed here, so a garbled date gets a friendly message instead of an error page.
     */
    @PostMapping("/admin/people/{id}/notice")
    public String save(@PathVariable long id,
                       @RequestParam(defaultValue = "") String message,
                       @RequestParam(defaultValue = "false") boolean showOnce,
                       @RequestParam(defaultValue = "") String showUntil,
                       Principal admin, RedirectAttributes redirect) {
        Student person = load(id);
        try {
            notices.set(id, message, showOnce, parseDate(showUntil), admin.getName());
            redirect.addFlashAttribute("message", "Kiosk notice saved.");
        } catch (NoticeException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        } catch (ObjectOptimisticLockingFailureException e) {
            // The kiosk used up a "show once" notice (or another admin saved one) at this exact moment.
            redirect.addFlashAttribute("error",
                    "The notice changed at the same moment (it may have just been shown at the kiosk). "
                            + "Please check it and save again.");
        }
        return editPage(person);
    }

    @PostMapping("/admin/people/{id}/notice/delete")
    public String remove(@PathVariable long id, Principal admin, RedirectAttributes redirect) {
        Student person = load(id);
        notices.remove(id, admin.getName());
        redirect.addFlashAttribute("message", "Kiosk notice removed.");
        return editPage(person);
    }

    private static LocalDate parseDate(String text) {
        if (text.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(text.strip());
        } catch (DateTimeParseException e) {
            throw new NoticeException("The \"show until\" date isn't a valid date.");
        }
    }

    private Student load(long id) {
        try {
            return people.get(id);
        } catch (StudentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private static String editPage(Student person) {
        return person.isMentor()
                ? "redirect:/admin/mentors/" + person.getId() + "/edit"
                : "redirect:/admin/students/" + person.getId() + "/edit";
    }
}
