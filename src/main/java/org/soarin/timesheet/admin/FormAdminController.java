package org.soarin.timesheet.admin;

import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.soarin.timesheet.forms.FormException;
import org.soarin.timesheet.forms.FormService;
import org.soarin.timesheet.forms.FormType;
import org.soarin.timesheet.groups.GroupService;
import org.soarin.timesheet.reports.CsvExport;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Admin pages for forms students must turn in.
 *
 * <table>
 *   <caption>Pages</caption>
 *   <tr><th>Request</th><th>What it does</th><th>Who</th></tr>
 *   <tr><td>GET  /admin/forms?group=&amp;q=&amp;missing=</td><td>The forms grid (students × forms)</td><td>admins; mentors read-only</td></tr>
 *   <tr><td>POST /admin/forms</td><td>Save ticked/unticked boxes</td><td>admins</td></tr>
 *   <tr><td>GET  /admin/forms.csv</td><td>The grid as CSV</td><td>admins</td></tr>
 *   <tr><td>GET  /admin/forms/types ...</td><td>Add, edit, archive/restore, delete kinds of form</td><td>admins</td></tr>
 * </table>
 */
@Controller
public class FormAdminController {

    private static final Logger log = LoggerFactory.getLogger(FormAdminController.class);

    private final FormService forms;
    private final GroupService groups;

    public FormAdminController(FormService forms, GroupService groups) {
        this.forms = forms;
        this.groups = groups;
    }

    // ---- the grid ---------------------------------------------------------------------------

    @GetMapping("/admin/forms")
    public String grid(@RequestParam(name = "group", required = false) Long group,
                       @RequestParam(name = "q", required = false) String query,
                       @RequestParam(name = "missing", defaultValue = "false") boolean missing,
                       Model model) {
        model.addAttribute("grid", forms.grid(new FormService.GridFilter(group, query, missing)));
        model.addAttribute("allGroups", groups.all());
        model.addAttribute("group", group);
        model.addAttribute("q", query == null ? "" : query);
        model.addAttribute("missing", missing);
        return "admin/forms/grid";
    }

    /**
     * Saves the grid. {@code was} = boxes ticked when the page was shown, {@code done} = boxes ticked
     * now; only the difference is applied (see {@link FormService#saveGrid}). The filter is sent
     * back too so the admin returns to the same view.
     */
    @PostMapping("/admin/forms")
    public String save(@RequestParam(name = "was", required = false) List<String> was,
                       @RequestParam(name = "done", required = false) List<String> done,
                       @RequestParam(name = "group", required = false) Long group,
                       @RequestParam(name = "q", required = false) String query,
                       @RequestParam(name = "missing", defaultValue = "false") boolean missing,
                       Principal admin, RedirectAttributes redirect) {
        try {
            FormService.SaveResult result = forms.saveGrid(parse(was), parse(done), admin.getName());
            redirect.addFlashAttribute("message", result.added() + result.removed() == 0
                    ? "Nothing changed."
                    : "Saved: " + result.added() + " ticked, " + result.removed() + " unticked.");
        } catch (FormException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:" + UriComponentsBuilder.fromPath("/admin/forms")
                .queryParamIfPresent("group", java.util.Optional.ofNullable(group))
                .queryParamIfPresent("q", java.util.Optional.ofNullable(query).filter(s -> !s.isBlank()))
                .queryParamIfPresent("missing", missing ? java.util.Optional.of(true) : java.util.Optional.empty())
                .build().encode().toUriString();
    }

    /** The grid as CSV ("yes" or blank per form), for the same filter. Admin-only (see SecurityConfig). */
    @GetMapping("/admin/forms.csv")
    public ResponseEntity<byte[]> csv(@RequestParam(name = "group", required = false) Long group,
                                      @RequestParam(name = "q", required = false) String query,
                                      @RequestParam(name = "missing", defaultValue = "false") boolean missing,
                                      Principal admin) {
        FormService.FormGrid grid = forms.grid(new FormService.GridFilter(group, query, missing));
        List<String> header = new ArrayList<>(List.of("last_name", "first_name", "student_number"));
        grid.forms().forEach(f -> header.add(f.getName()));
        header.add("missing");
        List<List<Object>> rows = new ArrayList<>();
        for (FormService.GridRow r : grid.rows()) {
            List<Object> row = new ArrayList<>(List.of(r.student().getLastName(), r.student().getFirstName(),
                    r.student().getStudentNumber()));
            grid.forms().forEach(f -> row.add(r.has(f.getId()) ? "yes" : ""));
            row.add(r.missing());
            rows.add(row);
        }
        log.info("Admin '{}' exported the forms grid ({} students)", admin.getName(), rows.size());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"soarin-forms.csv\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(CsvExport.write(header, rows));
    }

    // ---- form types -------------------------------------------------------------------------

    /** A form type with how many students have it recorded. */
    public record TypeRow(FormType type, long records) {
    }

    @GetMapping("/admin/forms/types")
    public String types(Model model) {
        model.addAttribute("types", forms.allTypes().stream()
                .map(t -> new TypeRow(t, forms.recordCount(t.getId()))).toList());
        return "admin/forms/types";
    }

    @GetMapping("/admin/forms/types/new")
    public String newType(Model model) {
        model.addAttribute("form", new FormTypeForm());
        return "admin/forms/type-form";
    }

    @PostMapping("/admin/forms/types")
    public String createType(@ModelAttribute("form") FormTypeForm form, BindingResult errors, Principal admin,
                             RedirectAttributes redirect) {
        if (hasUnreadableOrder(errors)) {
            return "admin/forms/type-form";
        }
        try {
            FormType type = forms.createType(form.getName(), form.getDescription(), form.getSortOrder(), admin.getName());
            redirect.addFlashAttribute("message", "Form \"" + type.getName() + "\" added - it's now a column in the grid.");
            return "redirect:/admin/forms/types";
        } catch (FormException e) {
            errors.reject("form", e.getMessage());
            return "admin/forms/type-form";
        }
    }

    @GetMapping("/admin/forms/types/{id}/edit")
    public String editType(@PathVariable long id, Model model) {
        FormType type = load(id);
        FormTypeForm form = new FormTypeForm();
        form.setName(type.getName());
        form.setDescription(type.getDescription());
        form.setSortOrder(type.getSortOrder());
        model.addAttribute("form", form);
        model.addAttribute("type", type);
        return "admin/forms/type-form";
    }

    @PostMapping("/admin/forms/types/{id}")
    public String updateType(@PathVariable long id, @ModelAttribute("form") FormTypeForm form, BindingResult errors,
                             Principal admin, Model model, RedirectAttributes redirect) {
        FormType type = load(id);
        if (hasUnreadableOrder(errors)) {
            model.addAttribute("type", type);
            return "admin/forms/type-form";
        }
        try {
            forms.updateType(id, form.getName(), form.getDescription(), form.getSortOrder(), admin.getName());
            redirect.addFlashAttribute("message", "Form saved.");
            return "redirect:/admin/forms/types";
        } catch (FormException e) {
            errors.reject("form", e.getMessage());
            model.addAttribute("type", type);
            return "admin/forms/type-form";
        }
    }

    @PostMapping("/admin/forms/types/{id}/archive")
    public String archive(@PathVariable long id, Principal admin, RedirectAttributes redirect) {
        load(id);
        forms.setActive(id, false, admin.getName());
        redirect.addFlashAttribute("message", "Form archived: hidden from the grid, records kept.");
        return "redirect:/admin/forms/types";
    }

    @PostMapping("/admin/forms/types/{id}/restore")
    public String restore(@PathVariable long id, Principal admin, RedirectAttributes redirect) {
        load(id);
        forms.setActive(id, true, admin.getName());
        redirect.addFlashAttribute("message", "Form restored to the grid.");
        return "redirect:/admin/forms/types";
    }

    @PostMapping("/admin/forms/types/{id}/delete")
    public String delete(@PathVariable long id, Principal admin, RedirectAttributes redirect) {
        load(id);
        try {
            forms.deleteType(id, admin.getName());
            redirect.addFlashAttribute("message", "Form deleted.");
        } catch (FormException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/forms/types";
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public String concurrentChange(RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", "Someone else changed this form at the same moment, so your change "
                + "was not saved. Please check and try again.");
        return "redirect:/admin/forms/types";
    }

    // ---- helpers ----------------------------------------------------------------------------

    private static List<FormService.Cell> parse(List<String> cells) {
        return cells == null ? List.of() : cells.stream().map(FormService.Cell::parse).toList();
    }

    /** A non-number in "order" must not silently become 0 (same lesson as the group hours form). */
    private static boolean hasUnreadableOrder(BindingResult errors) {
        if (!errors.hasFieldErrors("sortOrder")) {
            return false;
        }
        errors.rejectValue("sortOrder", "number", "The order must be a whole number from 0 to 999.");
        return true;
    }

    private FormType load(long id) {
        try {
            return forms.getType(id);
        } catch (FormException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }
}
