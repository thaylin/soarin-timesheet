package org.soarin.timesheet.admin;

import org.soarin.timesheet.student.PersonKind;
import org.soarin.timesheet.student.StudentRepository;
import org.soarin.timesheet.timelog.TimeEntryRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * The admin dashboard at {@code /admin}: a few headline numbers and links to each admin section.
 * Future sections (timesheet corrections, reports, ...) get a card here.
 */
@Controller
public class AdminHomeController {

    private final StudentRepository students;
    private final TimeEntryRepository entries;

    public AdminHomeController(StudentRepository students, TimeEntryRepository entries) {
        this.students = students;
        this.entries = entries;
    }

    @GetMapping("/admin")
    public String dashboard(Model model) {
        model.addAttribute("activeStudents", students.countByActiveTrueAndKind(PersonKind.STUDENT));
        model.addAttribute("activeMentors", students.countByActiveTrueAndKind(PersonKind.MENTOR));
        model.addAttribute("signedInNow", entries.countBySignedOutAtIsNull());
        model.addAttribute("needsReview", entries.countByNeedsReviewTrue());
        return "admin/home";
    }

    /**
     * "Open the kiosk" confirmation, from the Kiosk link in the top bar. Confirming posts to the
     * sign-out URL with {@code to=kiosk} (see the logout handler in {@code SecurityConfig}).
     */
    @GetMapping("/admin/kiosk")
    public String kioskConfirm() {
        return "admin/kiosk";
    }
}
