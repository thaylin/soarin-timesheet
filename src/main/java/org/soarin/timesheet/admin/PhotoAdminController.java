package org.soarin.timesheet.admin;

import java.io.IOException;
import java.security.Principal;
import org.soarin.timesheet.photos.PhotoException;
import org.soarin.timesheet.photos.PhotoService;
import org.soarin.timesheet.photos.StudentPhoto;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentException;
import org.soarin.timesheet.student.StudentService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Profile pictures (students and mentors). All three URLs are under {@code /admin/people/...} and
 * are <b>admin role only</b> - they aren't in {@code SecurityConfig.MENTOR_READABLE_PAGES}, so mentor
 * logins get "403" and the kiosk can't reach them at all.
 *
 * <table>
 *   <caption>URLs</caption>
 *   <tr><td>GET  /admin/people/{id}/photo</td><td>the stored photo (small JPEG), or 404</td></tr>
 *   <tr><td>POST /admin/people/{id}/photo</td><td>upload / replace (file field "photo")</td></tr>
 *   <tr><td>POST /admin/people/{id}/photo/delete</td><td>remove</td></tr>
 * </table>
 * After a change, the admin is sent back to the person's edit page (student or mentor).
 */
@Controller
public class PhotoAdminController {

    private final PhotoService photos;
    private final StudentService people;

    public PhotoAdminController(PhotoService photos, StudentService people) {
        this.photos = photos;
        this.people = people;
    }

    /** Sends the photo bytes. (Spring Security adds "Cache-Control: no-store", so browsers don't keep copies.) */
    @GetMapping("/admin/people/{id}/photo")
    public ResponseEntity<byte[]> photo(@PathVariable long id) {
        StudentPhoto photo = photos.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).body(photo.getContent());
    }

    @PostMapping("/admin/people/{id}/photo")
    public String upload(@PathVariable long id, @RequestParam("photo") MultipartFile file, Principal admin,
                         RedirectAttributes redirect) throws IOException {
        Student person = load(id);
        try {
            photos.save(id, file.getBytes(), admin.getName());
            redirect.addFlashAttribute("message", "Photo saved.");
        } catch (PhotoException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return editPage(person);
    }

    @PostMapping("/admin/people/{id}/photo/delete")
    public String remove(@PathVariable long id, Principal admin, RedirectAttributes redirect) {
        Student person = load(id);
        photos.remove(id, admin.getName());
        redirect.addFlashAttribute("message", "Photo removed.");
        return editPage(person);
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
