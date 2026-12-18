package org.soarin.timesheet.admin;

import java.security.Principal;
import org.soarin.timesheet.groups.GroupException;
import org.soarin.timesheet.groups.GroupService;
import org.soarin.timesheet.groups.StudentGroup;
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
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Admin pages for groups and their required hours.
 *
 * <table>
 *   <caption>Pages</caption>
 *   <tr><th>Request</th><th>What it does</th><th>Who</th></tr>
 *   <tr><td>GET  /admin/groups</td><td>List groups with hours and member counts</td><td>admins, mentors</td></tr>
 *   <tr><td>GET  /admin/groups/{id}/members</td><td>Who is in a group</td><td>admins, mentors</td></tr>
 *   <tr><td>GET/POST /admin/groups/new, /admin/groups</td><td>Add a group</td><td>admins</td></tr>
 *   <tr><td>GET/POST /admin/groups/{id}/edit, /admin/groups/{id}</td><td>Rename / change hours</td><td>admins</td></tr>
 *   <tr><td>POST /admin/groups/{id}/delete</td><td>Delete a group (students stay)</td><td>admins</td></tr>
 * </table>
 *
 * <p>Putting students into groups is done on each student's edit page (checkboxes). Mentors are
 * assigned to groups the same way, on each mentor's edit page (issue #46); a group's mentors are
 * listed separately from its members and have no required hours.
 */
@Controller
public class GroupAdminController {

    private final GroupService groups;

    public GroupAdminController(GroupService groups) {
        this.groups = groups;
    }

    @GetMapping("/admin/groups")
    public String list(Model model) {
        model.addAttribute("groups", groups.list());
        return "admin/groups/list";
    }

    @GetMapping("/admin/groups/{id}/members")
    public String members(@PathVariable long id, Model model) {
        model.addAttribute("group", load(id));
        model.addAttribute("members", groups.members(id));
        model.addAttribute("mentors", groups.mentors(id)); // group mentors (issue #46), shown separately
        return "admin/groups/members";
    }

    // ---- add / edit / delete ----------------------------------------------------------------

    @GetMapping("/admin/groups/new")
    public String newForm(Model model) {
        model.addAttribute("form", new GroupForm());
        return "admin/groups/form";
    }

    @PostMapping("/admin/groups")
    public String create(@ModelAttribute("form") GroupForm form, BindingResult errors, Principal admin,
                         RedirectAttributes redirect) {
        if (hasUnreadableHours(errors)) {
            return "admin/groups/form";
        }
        try {
            StudentGroup group = groups.create(form.getName(), form.getRequiredHours(), admin.getName());
            redirect.addFlashAttribute("message", "Group \"" + group.getName() + "\" added. Put students in it from "
                    + "their edit page.");
            return "redirect:/admin/groups";
        } catch (GroupException e) {
            errors.reject("group", e.getMessage());
            return "admin/groups/form";
        }
    }

    @GetMapping("/admin/groups/{id}/edit")
    public String editForm(@PathVariable long id, Model model) {
        StudentGroup group = load(id);
        GroupForm form = new GroupForm();
        form.setName(group.getName());
        form.setRequiredHours(group.requiredHours());
        model.addAttribute("form", form);
        model.addAttribute("group", group);
        return "admin/groups/form";
    }

    @PostMapping("/admin/groups/{id}")
    public String update(@PathVariable long id, @ModelAttribute("form") GroupForm form, BindingResult errors,
                         Principal admin, Model model, RedirectAttributes redirect) {
        StudentGroup group = load(id);
        if (hasUnreadableHours(errors)) {
            model.addAttribute("group", group);
            return "admin/groups/form";
        }
        try {
            groups.update(id, form.getName(), form.getRequiredHours(), admin.getName());
            redirect.addFlashAttribute("message", "Group saved.");
            return "redirect:/admin/groups";
        } catch (GroupException e) {
            errors.reject("group", e.getMessage());
            model.addAttribute("group", group);
            return "admin/groups/form";
        }
    }

    @PostMapping("/admin/groups/{id}/delete")
    public String delete(@PathVariable long id, Principal admin, RedirectAttributes redirect) {
        StudentGroup group = load(id);
        groups.delete(id, admin.getName());
        redirect.addFlashAttribute("message", "Group \"" + group.getName() + "\" deleted. Its students are "
                + "still on the roster, just no longer in that group.");
        return "redirect:/admin/groups";
    }

    /** Two admins changed the same group at the same moment; the slower change wasn't saved. */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public String concurrentChange(RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", "Someone else changed this group at the same moment, so your change "
                + "was not saved. Please check and try again.");
        return "redirect:/admin/groups";
    }

    /**
     * True if the "required hours" box held something that isn't a number (e.g. "sixty").
     *
     * <p>Why this matters: when Spring can't convert a form value it records a "binding error" and
     * leaves the field empty ({@code null}). The service treats empty hours as 0, so without this
     * check a typo would silently wipe the group's requirement and still say "saved". We replace
     * Spring's technical message with a friendly one shown next to the field.
     */
    private static boolean hasUnreadableHours(BindingResult errors) {
        if (!errors.hasFieldErrors("requiredHours")) {
            return false;
        }
        errors.rejectValue("requiredHours", "number", "Required hours must be a number, like 60 or 7.5.");
        return true;
    }

    private StudentGroup load(long id) {
        try {
            return groups.get(id);
        } catch (GroupException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }
}
