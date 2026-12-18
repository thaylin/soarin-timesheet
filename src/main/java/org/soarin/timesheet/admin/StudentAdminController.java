package org.soarin.timesheet.admin;

import jakarta.validation.Valid;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.List;
import java.util.stream.IntStream;
import org.soarin.timesheet.forms.FormService;
import org.soarin.timesheet.notices.NoticeService;
import org.soarin.timesheet.photos.PhotoService;
import org.soarin.timesheet.groups.GroupService;
import org.soarin.timesheet.groups.StudentGroup;
import org.soarin.timesheet.student.GradeLevel;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentDetails;
import org.soarin.timesheet.student.StudentException;
import org.soarin.timesheet.student.StudentImportService;
import org.soarin.timesheet.student.StudentService;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Admin pages for the student roster, all under {@code /admin/students} (so only signed-in
 * admins can reach them - see {@code SecurityConfig}).
 *
 * <table>
 *   <caption>Pages</caption>
 *   <tr><th>Request</th><th>What it does</th></tr>
 *   <tr><td>GET  /admin/students?q=ada&amp;show=ACTIVE&amp;yearsNotSet=true</td><td>List / search (with each
 *       student's groups); {@code yearsNotSet=true} keeps only students whose years of service is "Not set"</td></tr>
 *   <tr><td>GET  /admin/students/new, POST /admin/students</td><td>Add a student</td></tr>
 *   <tr><td>GET  /admin/students/{id}/edit, POST /admin/students/{id}</td><td>Edit a student</td></tr>
 *   <tr><td>POST /admin/students/{id}/deactivate | /reactivate</td><td>Turn kiosk access off / on</td></tr>
 *   <tr><td>GET  /admin/students/import, POST /admin/students/import</td><td>Upload a CSV roster</td></tr>
 *   <tr><td>GET  /admin/students/import/template.csv</td><td>Download an example CSV</td></tr>
 *   <tr><td>/admin/students/advance-years</td><td>Yearly "Advance years of service" - see
 *       {@code YearsOfServiceAdminController}</td></tr>
 * </table>
 *
 * <p><b>Privacy:</b> URLs use the internal database id ({@code /admin/students/42/edit}), never the
 * student ID or name, and searches are only ever typed by signed-in admins.
 *
 * <p><b>Pattern used for forms ("Post/Redirect/Get"):</b> after a successful POST we redirect to
 * a GET page instead of rendering HTML directly, so refreshing the browser can't submit the form
 * twice. One-off messages ("Student added") travel across the redirect as "flash attributes".
 */
@Controller
@RequestMapping("/admin/students")
public class StudentAdminController {

    /** The example file offered for download on the import page. */
    static final String CSV_TEMPLATE = """
            student_number,first_name,last_name,years_of_service,grade_level
            123456,Ada,Lovelace,3,Senior
            A-778,Grace,Hopper,1,
            """;

    private final StudentService students;
    private final StudentImportService importer;
    private final GroupService groups;
    private final FormService forms;
    private final PhotoService photos;
    private final NoticeService notices;

    public StudentAdminController(StudentService students, StudentImportService importer, GroupService groups,
                                  FormService forms, PhotoService photos,
                                  NoticeService notices) {
        this.students = students;
        this.importer = importer;
        this.groups = groups;
        this.forms = forms;
        this.photos = photos;
        this.notices = notices;
    }

    /**
     * Every group, for the checkboxes on the add/edit form. A method marked {@code @ModelAttribute}
     * runs before every request in this controller and puts its result in the model.
     */
    @ModelAttribute("allGroups")
    public List<StudentGroup> allGroups() {
        return groups.all();
    }

    /** The choices for the Grade level drop-down (Freshman ... Senior). */
    @ModelAttribute("gradeLevels")
    public GradeLevel[] gradeLevels() {
        return GradeLevel.values();
    }

    /** The choices for the Years of service drop-down: 1 to 12. */
    @ModelAttribute("yearChoices")
    public List<Integer> yearChoices() {
        return IntStream.rangeClosed(Student.MIN_YEARS_OF_SERVICE, Student.MAX_YEARS_OF_SERVICE).boxed().toList();
    }

    // ---- list ------------------------------------------------------------------------------

    /**
     * The roster list.
     *
     * @param yearsNotSet if true, only students whose years of service is "Not set" (issue #47) -
     *                    the quickest way to find who still needs filling in after the update. It is
     *                    a filter on top of the search and Active/Inactive choice, done in Java
     *                    because the roster is small (a few hundred rows at most).
     */
    @GetMapping
    public String list(@RequestParam(name = "q", required = false) String query,
                       @RequestParam(name = "show", defaultValue = "ACTIVE") StudentService.Filter show,
                       @RequestParam(name = "yearsNotSet", defaultValue = "false") boolean yearsNotSet,
                       Model model) {
        List<Student> found = students.search(query, show);
        if (yearsNotSet) {
            found = found.stream().filter(s -> s.getYearsOfService() == null).toList();
        }
        model.addAttribute("yearsNotSet", yearsNotSet);
        model.addAttribute("activeYearsNotSetCount", students.countActiveWithYearsNotSet());
        model.addAttribute("students", found);
        model.addAttribute("withPhoto", photos.idsWithPhoto(found.stream().map(Student::getId).toList()));
        model.addAttribute("withNotice", notices.idsWithNotice(found.stream().map(Student::getId).toList()));
        // "Groups" column (issue #36): student id -> group names, fetched in one query for the whole page.
        model.addAttribute("groupNames", groups.groupNamesFor(found.stream().map(Student::getId).toList()));
        model.addAttribute("q", query == null ? "" : query);
        model.addAttribute("show", show);
        return "admin/students/list";
    }

    // ---- add -------------------------------------------------------------------------------

    /**
     * The empty Add student form. After "Save and add another", the previous request left a
     * {@code nextStudent} (with the same years of service, grade level and groups) and {@code addingSeveral} in the
     * "flash" attributes - Spring puts those into the model automatically - so we reuse it.
     */
    @GetMapping("/new")
    public String newForm(Model model) {
        if (!model.containsAttribute("nextStudent")) {
            model.addAttribute("student", StudentDetails.forNewStudent()); // years of service starts at 1
        } else {
            model.addAttribute("student", model.getAttribute("nextStudent"));
        }
        return "admin/students/form";
    }

    /**
     * {@code @Valid} runs the rules declared on {@link StudentDetails}; any problems land in
     * {@code errors} and are shown next to the fields when we re-display the form.
     * <p>
     * <b>"Save and add another"</b> (the form sends {@code addAnother}) is for adding a pile of
     * badges quickly, e.g. at the start of a season: after saving, the admin comes straight back
     * to an empty form with the cursor in the badge box, ready for the next scan. Years of
     * service, grade level and groups are kept, because a batch of students often shares them.
     */
    @PostMapping
    public String create(@Valid @ModelAttribute("student") StudentDetails details, BindingResult errors,
                         @RequestParam(name = "addAnother", required = false) String addAnother,
                         Principal admin, Model model, RedirectAttributes redirect) {
        boolean addingSeveral = addAnother != null;
        model.addAttribute("addingSeveral", addingSeveral); // keeps the button order if we re-show the form
        if (errors.hasErrors()) {
            return "admin/students/form";
        }
        try {
            Student created = students.create(details, admin.getName());
            String added = "Added " + created.getFirstName() + " " + created.getLastName() + ".";
            if (!addingSeveral) {
                redirect.addFlashAttribute("message", added);
                return "redirect:/admin/students";
            }
            StudentDetails next = new StudentDetails();
            next.setYearsOfService(details.getYearsOfService());
            next.setGradeLevel(details.getGradeLevel());
            next.setGroupIds(details.getGroupIds());
            redirect.addFlashAttribute("nextStudent", next);
            redirect.addFlashAttribute("addingSeveral", true);
            redirect.addFlashAttribute("message", added + " Scan the next badge.");
            return "redirect:/admin/students/new";
        } catch (StudentException e) {
            rejectOn(errors, e);
            return "admin/students/form";
        }
    }

    // ---- edit ------------------------------------------------------------------------------

    @GetMapping("/{id}/edit")
    public String editForm(@PathVariable long id, Model model) {
        Student student = load(id);
        model.addAttribute("student", StudentDetails.of(student));
        model.addAttribute("existing", student);
        model.addAttribute("formStatus", forms.statusFor(id));
        model.addAttribute("photo", photos.info(id).orElse(null));
        model.addAttribute("notice", notices.info(id).orElse(null));
        return "admin/students/form";
    }

    @PostMapping("/{id}")
    public String update(@PathVariable long id,
                         @Valid @ModelAttribute("student") StudentDetails details, BindingResult errors,
                         Principal admin, Model model, RedirectAttributes redirect) {
        Student existing = load(id);
        model.addAttribute("existing", existing);
        model.addAttribute("formStatus", forms.statusFor(id));
        model.addAttribute("photo", photos.info(id).orElse(null));
        model.addAttribute("notice", notices.info(id).orElse(null));
        if (errors.hasErrors()) {
            return "admin/students/form";
        }
        try {
            Student saved = students.update(id, details, admin.getName());
            redirect.addFlashAttribute("message", "Saved " + saved.getFirstName() + " " + saved.getLastName() + ".");
            return "redirect:/admin/students";
        } catch (StudentException e) {
            rejectOn(errors, e);
            return "admin/students/form";
        }
    }

    @PostMapping("/{id}/deactivate")
    public String deactivate(@PathVariable long id, Principal admin, RedirectAttributes redirect) {
        Student student = load(id);
        boolean hadPhoto = photos.info(id).isPresent();
        students.setActive(id, false, admin.getName()); // also deletes their photo (PhotoService)
        redirect.addFlashAttribute("message", student.getFirstName() + " " + student.getLastName()
                + " was deactivated and can no longer sign in at the kiosk."
                + (hadPhoto ? " Their profile picture was deleted." : ""));
        return "redirect:/admin/students/" + id + "/edit";
    }

    @PostMapping("/{id}/reactivate")
    public String reactivate(@PathVariable long id, Principal admin, RedirectAttributes redirect) {
        Student student = load(id);
        students.setActive(id, true, admin.getName());
        redirect.addFlashAttribute("message", student.getFirstName() + " " + student.getLastName()
                + " was reactivated.");
        return "redirect:/admin/students/" + id + "/edit";
    }

    // ---- CSV import ------------------------------------------------------------------------

    @GetMapping("/import")
    public String importForm() {
        return "admin/students/import";
    }

    /**
     * Imports an uploaded CSV. The result (counts, or a list of problems) is shown on the same
     * page rather than redirecting, because it can be a long list the admin needs to read.
     */
    @PostMapping("/import")
    public String importCsv(@RequestParam("file") MultipartFile file, Principal admin, Model model) throws IOException {
        if (file.isEmpty()) {
            model.addAttribute("error", "Please choose a CSV file to upload.");
            return "admin/students/import";
        }
        try (InputStream in = file.getInputStream()) {
            model.addAttribute("result", importer.importCsv(in, admin.getName()));
        }
        return "admin/students/import";
    }

    @GetMapping(value = "/import/template.csv")
    public ResponseEntity<byte[]> csvTemplate() {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"students-template.csv\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(CSV_TEMPLATE.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Two admins changed the same student at the same moment (e.g. one deactivated them while
     * the other was editing their name, or a CSV import ran at the same time). The optimistic
     * lock on {@code Student} made the slower change fail instead of silently undoing the
     * faster one. Nothing from the failed request was saved (a failed CSV import saves nothing).
     */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public String concurrentChange(RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", "Someone else changed this student at the same moment, so your "
                + "change was not saved. Please check and try again.");
        return "redirect:/admin/students";
    }

    // ---- helpers ---------------------------------------------------------------------------

    /** Loads a <em>student</em> or answers "404 Not Found" (mentors are edited on the Mentors pages). */
    private Student load(long id) {
        Student student;
        try {
            student = students.get(id);
        } catch (StudentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (student.isMentor()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return student;
    }

    /** Shows a service error next to the right field, or at the top of the form. */
    private static void rejectOn(BindingResult errors, StudentException e) {
        if (e.getField() != null) {
            errors.rejectValue(e.getField(), "invalid", e.getMessage());
        } else {
            errors.reject("invalid", e.getMessage());
        }
    }
}
