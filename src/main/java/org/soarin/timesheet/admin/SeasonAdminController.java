package org.soarin.timesheet.admin;

import java.security.Principal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.soarin.timesheet.season.HourRule;
import org.soarin.timesheet.season.Season;
import org.soarin.timesheet.season.SeasonException;
import org.soarin.timesheet.season.SeasonService;
import org.soarin.timesheet.season.SeasonStudentYears;
import org.soarin.timesheet.season.SeasonType;
import org.soarin.timesheet.season.SeasonYearsService;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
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
 * Settings &rarr; Seasons (issue #48), admins only (under {@code /admin/**}, not mentor-readable).
 *
 * <table>
 *   <caption>Pages</caption>
 *   <tr><th>Request</th><th>What it does</th></tr>
 *   <tr><td>GET  /admin/seasons</td><td>The list of seasons (newest first), which one is active</td></tr>
 *   <tr><td>GET  /admin/seasons/new, POST /admin/seasons</td><td>Add a season</td></tr>
 *   <tr><td>GET  /admin/seasons/{id}/edit, POST /admin/seasons/{id}</td><td>Edit name, type, dates</td></tr>
 *   <tr><td>POST /admin/seasons/{id}/hours</td><td>Save the "from year N and up" hours rows</td></tr>
 *   <tr><td>POST /admin/seasons/{id}/copy-hours</td><td>Copy hours from the last season of the same type</td></tr>
 *   <tr><td>GET  /admin/seasons/{id}/years, POST same</td><td>See / correct each student's years of
 *       service for this season (frozen numbers)</td></tr>
 *   <tr><td>POST /admin/seasons/{id}/delete</td><td>Delete a season (needs the "I understand" tick box)</td></tr>
 * </table>
 */
@Controller
@RequestMapping("/admin/seasons")
public class SeasonAdminController {

    /** How many empty hours rows the form offers below the saved ones. */
    static final int BLANK_RULE_ROWS = 3;

    private final SeasonService seasons;
    private final SeasonYearsService years;
    private final StudentService students;

    public SeasonAdminController(SeasonService seasons, SeasonYearsService years, StudentService students) {
        this.seasons = seasons;
        this.years = years;
        this.students = students;
    }

    /** Off-season and Competition for the type drop-down ("Not set" is only for the migrated season). */
    @ModelAttribute("seasonTypes")
    public List<SeasonType> seasonTypes() {
        return List.of(SeasonType.OFF_SEASON, SeasonType.COMPETITION);
    }

    // ---- list / add / edit ----------------------------------------------------------------

    @GetMapping
    public String list(Model model) {
        model.addAttribute("seasons", seasons.all());
        model.addAttribute("activeId", seasons.active().map(Season::getId).orElse(null));
        return "admin/seasons/list";
    }

    @GetMapping("/new")
    public String newForm(Model model) {
        model.addAttribute("form", new SeasonForm());
        return "admin/seasons/form";
    }

    @PostMapping
    public String create(@ModelAttribute("form") SeasonForm form, Principal admin, Model model,
                         RedirectAttributes redirect) {
        try {
            Season created = seasons.create(form.getName(), form.getType(), form.getStart(), form.getEnd(), admin.getName());
            redirect.addFlashAttribute("message", "Season added. Now enter its required hours below.");
            return "redirect:/admin/seasons/" + created.getId() + "/edit";
        } catch (SeasonException e) {
            model.addAttribute("error", e.getMessage());
            return "admin/seasons/form";
        }
    }

    @GetMapping("/{id}/edit")
    public String editForm(@PathVariable long id, Model model) {
        Season season = load(id);
        if (!model.containsAttribute("form")) {
            model.addAttribute("form", SeasonForm.of(season));
        }
        return showEdit(season, ruleRows(season.getRules()), model);
    }

    @PostMapping("/{id}")
    public String update(@PathVariable long id, @ModelAttribute("form") SeasonForm form, Principal admin,
                         Model model, RedirectAttributes redirect) {
        Season season = load(id);
        try {
            seasons.update(id, form.getName(), form.getType(), form.getStart(), form.getEnd(), admin.getName());
            redirect.addFlashAttribute("message", "Season saved.");
            return "redirect:/admin/seasons/" + id + "/edit";
        } catch (SeasonException e) {
            model.addAttribute("error", e.getMessage());
            return showEdit(season, ruleRows(season.getRules()), model);
        }
    }

    // ---- hours ----------------------------------------------------------------------------

    /**
     * Saves the hours rows. The form sends the rows as two parallel lists, {@code fromYear} and
     * {@code hours} (row 1 is {@code fromYear[0]} with {@code hours[0]}, and so on) - the simplest
     * way to post a small table without JavaScript.
     */
    @PostMapping("/{id}/hours")
    public String saveHours(@PathVariable long id,
                            @RequestParam(name = "fromYear", required = false) List<String> fromYears,
                            @RequestParam(name = "hours", required = false) List<String> hours,
                            Principal admin, Model model, RedirectAttributes redirect) {
        Season season = load(id);
        List<SeasonService.HourRuleInput> inputs = new ArrayList<>();
        int rowCount = Math.max(fromYears == null ? 0 : fromYears.size(), hours == null ? 0 : hours.size());
        for (int i = 0; i < rowCount; i++) {
            inputs.add(new SeasonService.HourRuleInput(at(fromYears, i), at(hours, i)));
        }
        try {
            seasons.setRules(id, inputs, admin.getName());
            redirect.addFlashAttribute("message", "Hours saved.");
            return "redirect:/admin/seasons/" + id + "/edit";
        } catch (SeasonException e) {
            model.addAttribute("error", e.getMessage());
            model.addAttribute("form", SeasonForm.of(season));
            return showEdit(season, inputs, model); // keep what they typed
        }
    }

    @PostMapping("/{id}/copy-hours")
    public String copyHours(@PathVariable long id, Principal admin, RedirectAttributes redirect) {
        load(id);
        try {
            Season source = seasons.copyRulesFromLastOfSameType(id, admin.getName());
            redirect.addFlashAttribute("message", "Copied the hours from \"" + source.getName()
                    + "\". Change them below if this season is different.");
        } catch (SeasonException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/seasons/" + id + "/edit";
    }

    // ---- frozen years of service ---------------------------------------------------------

    /** One line of the "Years of service for this season" table. */
    public record YearsRow(Student student, Integer seasonYears, SeasonStudentYears frozen) {
    }

    @GetMapping("/{id}/years")
    public String yearsPage(@PathVariable long id, Model model) {
        Season season = load(id);
        years.freeze(season); // records anything missing if the season is active
        Map<Long, SeasonStudentYears> frozen = years.frozenRows(season);
        List<YearsRow> rows = new ArrayList<>();
        for (Student s : students.search("", StudentService.Filter.ACTIVE)) {
            rows.add(new YearsRow(s, SeasonYearsService.yearsFor(frozen, s), frozen.get(s.getId())));
        }
        model.addAttribute("season", season);
        model.addAttribute("rows", rows);
        model.addAttribute("yearChoices", IntStream.rangeClosed(Student.MIN_YEARS_OF_SERVICE,
                Student.MAX_YEARS_OF_SERVICE).boxed().toList());
        return "admin/seasons/years";
    }

    /**
     * Saves corrections. Each student's drop-down is named {@code y_<internal id>} (e.g. {@code y_42})
     * with the value 1-12, or empty for "Not set"; a hidden {@code was_<internal id>} carries the
     * value the page showed. We read every parameter and keep the ones starting with those prefixes.
     * Only drop-downs the admin changed are saved - see {@link SeasonYearsService#correct(Season, Map, Map, String)}.
     */
    @PostMapping("/{id}/years")
    public String saveYears(@PathVariable long id, @RequestParam Map<String, String> params, Principal admin,
                            RedirectAttributes redirect) {
        Season season = load(id);
        Map<Long, Integer> wanted = new HashMap<>();
        Map<Long, Integer> shown = new HashMap<>();
        try {
            for (Map.Entry<String, String> e : params.entrySet()) {
                if (e.getKey().startsWith("y_")) {
                    wanted.put(Long.parseLong(e.getKey().substring(2)), yearsValue(e.getValue()));
                } else if (e.getKey().startsWith("was_")) {
                    shown.put(Long.parseLong(e.getKey().substring(4)), yearsValue(e.getValue()));
                }
            }
            int changed = years.correct(season, wanted, shown, admin.getName());
            redirect.addFlashAttribute("message", changed == 1
                    ? "Years of service corrected for 1 student." : "Years of service corrected for " + changed + " students.");
        } catch (NumberFormatException e) {
            redirect.addFlashAttribute("error", "Something in the form wasn't a number. Nothing was saved.");
        } catch (SeasonException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/seasons/" + id + "/years";
    }

    /** A drop-down value: empty means "Not set". */
    private static Integer yearsValue(String raw) {
        String value = raw == null ? "" : raw.strip();
        return value.isEmpty() ? null : Integer.valueOf(value);
    }

    // ---- delete ---------------------------------------------------------------------------

    @PostMapping("/{id}/delete")
    public String delete(@PathVariable long id, @RequestParam(name = "confirm", defaultValue = "false") boolean confirmed,
                         Principal admin, RedirectAttributes redirect) {
        Season season = load(id);
        if (!confirmed) {
            redirect.addFlashAttribute("error", "Tick the box to confirm first. Nothing was deleted.");
            return "redirect:/admin/seasons/" + id + "/edit";
        }
        seasons.delete(id, admin.getName());
        redirect.addFlashAttribute("message", "Deleted \"" + season.getName() + "\". Nobody's shop time was changed.");
        return "redirect:/admin/seasons";
    }

    // ---- errors and helpers ---------------------------------------------------------------

    /** Two admins changed the same season at once; the slower save was refused. */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public String concurrentChange(RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", "Someone else changed this season at the same moment, so your change "
                + "was not saved. Please check and try again.");
        return "redirect:/admin/seasons";
    }

    /**
     * The database refused the change - almost always two admins adding overlapping seasons at the
     * same moment (the overlap check in {@code SeasonService} can't see the other's unsaved season,
     * but the database's exclusion constraint can).
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public String refusedByDatabase(RedirectAttributes redirect) {
        redirect.addFlashAttribute("error", "That season couldn't be saved - its dates probably overlap another "
                + "season. Please check the list and try again.");
        return "redirect:/admin/seasons";
    }

    private String showEdit(Season season, List<SeasonService.HourRuleInput> rows, Model model) {
        model.addAttribute("season", season);
        model.addAttribute("ruleRows", rows);
        model.addAttribute("active", seasons.active().map(a -> a.getId().equals(season.getId())).orElse(false));
        return "admin/seasons/form";
    }

    /** The saved rules as form rows, plus a few blank rows to add more. */
    private static List<SeasonService.HourRuleInput> ruleRows(List<HourRule> rules) {
        List<SeasonService.HourRuleInput> rows = new ArrayList<>();
        for (HourRule r : rules) {
            rows.add(new SeasonService.HourRuleInput(String.valueOf(r.getFromYear()), r.hoursLabel()));
        }
        for (int i = 0; i < BLANK_RULE_ROWS; i++) {
            rows.add(new SeasonService.HourRuleInput("", ""));
        }
        return rows;
    }

    private static String at(List<String> list, int i) {
        return list != null && i < list.size() ? list.get(i) : "";
    }

    private Season load(long id) {
        try {
            return seasons.get(id);
        } catch (SeasonException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }
}
