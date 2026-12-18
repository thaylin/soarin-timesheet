package org.soarin.timesheet.admin;

import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import org.soarin.timesheet.groups.GroupService;
import org.soarin.timesheet.groups.StudentGroup;
import org.soarin.timesheet.notices.NoticeService;
import org.soarin.timesheet.photos.PhotoService;
import org.soarin.timesheet.student.PersonKind;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentDetails;
import org.soarin.timesheet.student.StudentException;
import org.soarin.timesheet.student.StudentService;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Admin pages for mentors who scan in at the kiosk ("Mentor time"), under {@code /admin/mentors}.
 *
 * <table>
 *   <caption>Pages</caption>
 *   <tr><th>Request</th><th>What it does</th><th>Who</th></tr>
 *   <tr><td>GET  /admin/mentors?q=&amp;show=</td><td>List / search mentors</td><td>admins, mentors (view)</td></tr>
 *   <tr><td>GET/POST /admin/mentors/new, /admin/mentors</td><td>Add a mentor badge</td><td>admins</td></tr>
 *   <tr><td>GET/POST /admin/mentors/{id}/edit, /admin/mentors/{id}</td><td>Edit</td><td>admins</td></tr>
 *   <tr><td>POST /admin/mentors/{id}/deactivate | /reactivate</td><td>Turn kiosk access off / on</td><td>admins</td></tr>
 * </table>
 *
 * <p>Mentors are stored like students but with {@link PersonKind#MENTOR} (see {@code V7__mentor_time.sql}),
 * so they reuse the kiosk, timesheets and corrections - their Timesheet page is the same one students
 * use. This controller is a thin copy of {@code StudentAdminController} without years of service, grade
 * level or forms. A mentor's <em>badge</em> here is separate from a mentor <em>login</em> (Accounts page).
 *
 * <p><b>Groups (issue #46):</b> the edit form has the same group checkboxes as the student form. For
 * a mentor, ticking a group only lists them as one of that group's mentors - mentors never get
 * required hours (the season requirement is for students only) and never count as group members.
 */
@Controller
@RequestMapping("/admin/mentors")
public class MentorAdminController {

    private final StudentService people;
    private final PhotoService photos;
    private final NoticeService notices;
    private final GroupService groups;

    public MentorAdminController(StudentService people, PhotoService photos, NoticeService notices,
                                 GroupService groups) {
        this.people = people;
        this.photos = photos;
        this.notices = notices;
        this.groups = groups;
    }

    /**
     * Every group, for the checkboxes on the add/edit form. A method marked {@code @ModelAttribute}
     * runs before every request in this controller and puts its result in the model (the same trick
     * {@code StudentAdminController} uses).
     */
    @ModelAttribute("allGroups")
    public List<StudentGroup> allGroups() {
        return groups.all();
    }

    @GetMapping
    public String list(@RequestParam(name = "q", required = false) String query,
                       @RequestParam(name = "show", defaultValue = "ACTIVE") StudentService.Filter show,
                       Model model) {
        java.util.List<Student> found = people.search(query, show, PersonKind.MENTOR);
        model.addAttribute("mentors", found);
        model.addAttribute("withPhoto", photos.idsWithPhoto(found.stream().map(Student::getId).toList()));
        model.addAttribute("withNotice", notices.idsWithNotice(found.stream().map(Student::getId).toList()));
        model.addAttribute("groupNames", groups.groupNamesFor(found.stream().map(Student::getId).toList()));
        model.addAttribute("q", query == null ? "" : query);
        model.addAttribute("show", show);
        return "admin/mentors/list";
    }

    @GetMapping("/new")
    public String newForm(Model model) {
        model.addAttribute("mentor", new StudentDetails());
        return "admin/mentors/form";
    }

    @PostMapping
    public String create(@Valid @ModelAttribute("mentor") StudentDetails details, BindingResult errors,
                         Principal admin, RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            return "admin/mentors/form";
        }
        try {
            // groupIds come from the group checkboxes (null if there are no groups to tick, which
            // means "no change" - fine for a new mentor). Mentors have no years of service or grade level.
            details.clearStudentOnlyFields();
            Student created = people.create(details, PersonKind.MENTOR, admin.getName());
            redirect.addFlashAttribute("message", "Added mentor " + created.getFirstName() + " " + created.getLastName()
                    + ". Their badge now works at the kiosk.");
            return "redirect:/admin/mentors";
        } catch (StudentException e) {
            rejectOn(errors, e);
            return "admin/mentors/form";
        }
    }

    @GetMapping("/{id}/edit")
    public String editForm(@PathVariable long id, Model model) {
        Student mentor = load(id);
        model.addAttribute("mentor", StudentDetails.of(mentor)); // includes their groups, for the checkboxes
        model.addAttribute("existing", mentor);
        model.addAttribute("photo", photos.info(id).orElse(null));
        model.addAttribute("notice", notices.info(id).orElse(null));
        return "admin/mentors/form";
    }

    @PostMapping("/{id}")
    public String update(@PathVariable long id, @Valid @ModelAttribute("mentor") StudentDetails details,
                         BindingResult errors, Principal admin, Model model, RedirectAttributes redirect) {
        Student existing = load(id);
        model.addAttribute("existing", existing);
        model.addAttribute("photo", photos.info(id).orElse(null));
        model.addAttribute("notice", notices.info(id).orElse(null));
        if (errors.hasErrors()) {
            return "admin/mentors/form";
        }
        try {
            details.clearStudentOnlyFields();
            people.update(id, details, admin.getName());
            redirect.addFlashAttribute("message", "Mentor saved.");
            return "redirect:/admin/mentors";
        } catch (StudentException e) {
            rejectOn(errors, e);
            return "admin/mentors/form";
        }
    }

    @PostMapping("/{id}/deactivate")
    public String deactivate(@PathVariable long id, Principal admin, RedirectAttributes redirect) {
        load(id);
        boolean hadPhoto = photos.info(id).isPresent();
        people.setActive(id, false, admin.getName()); // also deletes their photo (PhotoService)
        redirect.addFlashAttribute("message", "Mentor deactivated - their badge no longer works at the kiosk."
                + (hadPhoto ? " Their profile picture was deleted." : ""));
        return "redirect:/admin/mentors/" + id + "/edit";
    }

    @PostMapping("/{id}/reactivate")
    public String reactivate(@PathVariable long id, Principal admin, RedirectAttributes redirect) {
        load(id);
        people.setActive(id, true, admin.getName());
        redirect.addFlashAttribute("message", "Mentor reactivated.");
        return "redirect:/admin/mentors/" + id + "/edit";
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public String concurrentChange(RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", "Someone else changed this mentor at the same moment, so your change "
                + "was not saved. Please check and try again.");
        return "redirect:/admin/mentors";
    }

    /** Loads a <em>mentor</em> or answers "404 Not Found" (students are edited on the Students pages). */
    private Student load(long id) {
        Student person;
        try {
            person = people.get(id);
        } catch (StudentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (!person.isMentor()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return person;
    }

    private static void rejectOn(BindingResult errors, StudentException e) {
        if (e.getField() != null && !"groupIds".equals(e.getField())) {
            errors.rejectValue(e.getField(), "invalid", e.getMessage());
        } else {
            errors.reject("invalid", e.getMessage());
        }
    }
}
