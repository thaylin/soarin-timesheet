package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.student.GradeLevel;
import org.soarin.timesheet.student.PersonKind;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentDetails;
import org.soarin.timesheet.student.StudentService;
import org.soarin.timesheet.student.YearsOfServiceAdvanceRepository;
import org.soarin.timesheet.student.YearsOfServiceService;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * The "Advance years of service" page and its Undo (issue #47, {@link YearsOfServiceAdminController}).
 */
class YearsOfServiceAdvanceTest extends IntegrationTest {

    private static final String PAGE = "/admin/students/advance-years";
    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private StudentService people;

    @Autowired
    private YearsOfServiceAdvanceRepository advances;

    @Autowired
    private YearsOfServiceService service;

    private Student first;      // year 1
    private Student third;      // year 3, Junior
    private Student notSet;     // years Not set
    private Student atMax;      // year 12
    private Student inactive;   // year 2 but inactive
    private Student mentor;

    @BeforeEach
    void roster() {
        createAdmin("chris");
        first = student("1001", "Ada", 1, null, true);
        third = student("1002", "Grace", 3, GradeLevel.JUNIOR, true);
        notSet = student("1003", "Alan", null, null, true);
        atMax = student("1004", "Katherine", 12, null, true);
        inactive = student("1005", "Edsger", 2, null, false);
        mentor = people.create(new StudentDetails("M-1", "Sam", "Smith"), PersonKind.MENTOR, "test");
    }

    private Student student(String number, String first, Integer years, GradeLevel grade, boolean active) {
        Student s = new Student(number, first, "Example");
        s.setYearsOfService(years);
        s.setGradeLevel(grade);
        s.setActive(active);
        return students.save(s);
    }

    private Integer yearsOf(Student s) {
        return students.findById(s.getId()).orElseThrow().getYearsOfService();
    }

    private String page() throws Exception {
        return mvc.perform(get(PAGE).with(CHRIS)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    /**
     * The page as plain text: tags deleted (the template already has spaces between words) and
     * runs of spaces/line breaks squeezed to one space, so a test can check a whole sentence like
     * a person reads it, however the template splits it over lines and tags.
     */
    private static String text(String html) {
        return html.replaceAll("<[^>]+>", "").replaceAll("\\s+", " ");
    }

    @Test
    void thePageExplainsWhatWillChangeBeforeAnythingDoes() throws Exception {
        String html = page();
        assertThat(text(html))
                .contains("2 active students will go up by 1")                   // first + third
                .contains("has years of service");                               // the Not set line (1 student)
        assertThat(html).contains("never been advanced")
                .contains("already")                                             // the at-12 line
                .contains("Do this before adding the new season")
                .doesNotContain("Undo last advance")
                .doesNotContain("Careful:");
        assertThat(yearsOf(first)).isEqualTo(1);
    }

    /**
     * Singular/plural (issue #67). The standard roster has 2 students who will go up (plural) and
     * exactly 1 "Not set" and 1 "already at 12" (singular).
     */
    @Test
    void countsOfOneAreSingularAndOtherCountsPlural() throws Exception {
        assertThat(text(page()))
                .contains("2 active students will go up by 1.")
                .contains("1 active student has years of service Not set and won't change.")
                .contains("1 active student is already at 12 and won't change.")
                .contains("I understand this adds 1 to the years of service of 2 active students.")
                .doesNotContain("1 active students");
    }

    /** With exactly 1 student to advance, every sentence about them is singular, Undo included (issue #67). */
    @Test
    void oneStudentToAdvanceIsSingularEverywhere() throws Exception {
        third.setActive(false);
        students.save(third);                                  // leaves only "first" to advance

        assertThat(text(page()))
                .contains("1 active student will go up by 1.")
                .contains("I understand this adds 1 to the years of service of 1 active student.")
                .doesNotContain("1 active students");

        mvc.perform(post(PAGE).with(CHRIS).with(csrf()).param("confirm", "true").param("revision", "none"))
                .andExpect(flash().attribute("message", "Years of service advanced for 1 student."));
        assertThat(text(page()))
                .contains("(1 student)")                                    // "Last advanced on ..."
                .contains("Undo subtracts 1 from exactly the 1 student the last advance changed")
                .doesNotContain("1 students");
    }

    @Test
    void advancingAddsOneToActiveStudentsWithYearsSetOnly() throws Exception {
        mvc.perform(post(PAGE).with(CHRIS).with(csrf()).param("confirm", "true").param("revision", "none"))
                .andExpect(redirectedUrl(PAGE))
                .andExpect(flash().attribute("message", "Years of service advanced for 2 students."));

        assertThat(yearsOf(first)).isEqualTo(2);
        assertThat(yearsOf(third)).isEqualTo(4);
        assertThat(yearsOf(notSet)).isNull();          // Not set stays Not set
        assertThat(yearsOf(atMax)).isEqualTo(12);      // capped
        assertThat(yearsOf(inactive)).isEqualTo(2);    // inactive untouched
        assertThat(yearsOf(mentor)).isNull();          // mentors untouched
        // Grade level is never changed by Advance.
        assertThat(students.findById(third.getId()).orElseThrow().getGradeLevel()).isEqualTo(GradeLevel.JUNIOR);

        String html = page();
        assertThat(html).contains("Last advanced on").contains("by <strong>chris</strong>")
                .contains("Careful:")                  // pressed within the last 6 months
                .contains("Undo last advance");
    }

    @Test
    void nothingHappensWithoutTheConfirmationTick() throws Exception {
        mvc.perform(post(PAGE).with(CHRIS).with(csrf()).param("revision", "none"))
                .andExpect(redirectedUrl(PAGE))
                .andExpect(flash().attribute("error", "Tick the box to confirm first. Nothing was changed."));
        assertThat(yearsOf(first)).isEqualTo(1);
        assertThat(advances.count()).isZero();
    }

    @Test
    void aSecondSubmitOfTheSamePageIsRefused() throws Exception {
        // The page was opened when there had never been an advance (revision "none").
        mvc.perform(post(PAGE).with(CHRIS).with(csrf()).param("confirm", "true").param("revision", "none"));
        // A double-click / refreshed form sends the same, now out-of-date, value.
        mvc.perform(post(PAGE).with(CHRIS).with(csrf()).param("confirm", "true").param("revision", "none"))
                .andExpect(redirectedUrl(PAGE))
                .andExpect(flash().attribute("error", org.hamcrest.Matchers.containsString("nothing was changed")));

        assertThat(yearsOf(first)).isEqualTo(2);       // only one year added
        assertThat(advances.count()).isEqualTo(1);
    }

    @Test
    void undoSubtractsOneFromExactlyTheStudentsThatAdvanceChanged() throws Exception {
        mvc.perform(post(PAGE).with(CHRIS).with(csrf()).param("confirm", "true").param("revision", "none"));
        long advanceId = advances.findFirstByOrderByIdDesc().orElseThrow().getId();
        // A newcomer added after the advance (starts at 2 here) must not be touched by Undo.
        Student newcomer = student("1006", "Barbara", 2, null, true);

        mvc.perform(post(PAGE + "/undo").with(CHRIS).with(csrf()).param("advanceId", String.valueOf(advanceId)))
                .andExpect(redirectedUrl(PAGE))
                .andExpect(flash().attribute("message", "The last advance was undone: 2 students were changed back."));

        assertThat(yearsOf(first)).isEqualTo(1);
        assertThat(yearsOf(third)).isEqualTo(3);
        assertThat(yearsOf(atMax)).isEqualTo(12);
        assertThat(yearsOf(newcomer)).isEqualTo(2);

        var undone = advances.findById(advanceId).orElseThrow();
        assertThat(undone.isUndone()).isTrue();
        assertThat(undone.getUndoneBy()).isEqualTo("chris");
        // After an undo there's no "recent" warning and no second Undo.
        assertThat(page()).contains("That was undone on").doesNotContain("Careful:").doesNotContain("Undo last advance");

        // Undoing twice is refused.
        mvc.perform(post(PAGE + "/undo").with(CHRIS).with(csrf()).param("advanceId", String.valueOf(advanceId)))
                .andExpect(flash().attribute("error", "There is no advance to undo."));
        assertThat(yearsOf(first)).isEqualTo(1);
    }

    @Test
    void anOldPageCannotReapplyAnAdvanceSomeoneUndid() throws Exception {
        mvc.perform(post(PAGE).with(CHRIS).with(csrf()).param("confirm", "true").param("revision", "none"));
        long advanceId = advances.findFirstByOrderByIdDesc().orElseThrow().getId();
        // Two admins now have the page open; it shows revision "<id>".
        assertThat(page()).contains("value=\"" + advanceId + "\"");
        // One of them presses Undo...
        mvc.perform(post(PAGE + "/undo").with(CHRIS).with(csrf()).param("advanceId", String.valueOf(advanceId)));
        // ...so the other one's Advance (still saying "<id>") must be refused, not re-applied.
        mvc.perform(post(PAGE).with(CHRIS).with(csrf()).param("confirm", "true").param("revision", String.valueOf(advanceId)))
                .andExpect(flash().attribute("error", org.hamcrest.Matchers.containsString("nothing was changed")));
        assertThat(yearsOf(first)).isEqualTo(1);

        // A freshly loaded page knows about the undo and can advance again.
        assertThat(page()).contains("value=\"" + advanceId + "-undone\"");
        mvc.perform(post(PAGE).with(CHRIS).with(csrf()).param("confirm", "true").param("revision", advanceId + "-undone"))
                .andExpect(flash().attribute("message", "Years of service advanced for 2 students."));
        assertThat(yearsOf(first)).isEqualTo(2);
    }

    /**
     * Two Advance requests for the same page arriving at the same moment (a double-click, or two
     * admins): the database lock makes them take turns, so exactly one succeeds.
     */
    @Test
    void simultaneousAdvancesAddOnlyOneYear() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        service.advance("none", "chris");
                        return true;
                    } catch (org.soarin.timesheet.student.StudentException refused) {
                        return false;
                    }
                }));
            }
            start.countDown();
            int succeeded = 0;
            for (Future<Boolean> r : results) {
                if (r.get(30, TimeUnit.SECONDS)) {
                    succeeded++;
                }
            }
            assertThat(succeeded).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(yearsOf(first)).isEqualTo(2);
        assertThat(advances.count()).isEqualTo(1);
    }

    @Test
    void theRecentWarningGoesAwayAfterSixMonths() throws Exception {
        setNow("2026-01-15T15:00");
        mvc.perform(post(PAGE).with(CHRIS).with(csrf()).param("confirm", "true").param("revision", "none"));
        setNow("2026-07-14T15:00");
        assertThat(page()).contains("Careful:");
        setNow("2026-07-16T15:00");
        assertThat(page()).doesNotContain("Careful:").contains("Last advanced on");
    }

    @Test
    void mentorsCannotSeeOrUseIt() throws Exception {
        createMentor("mona");
        RequestPostProcessor mo = user("mona").roles("MENTOR");
        mvc.perform(get(PAGE).with(mo)).andExpect(status().isForbidden());
        mvc.perform(post(PAGE).with(mo).with(csrf()).param("confirm", "true")).andExpect(status().isForbidden());
        mvc.perform(post(PAGE + "/undo").with(mo).with(csrf()).param("advanceId", "1")).andExpect(status().isForbidden());
        assertThat(yearsOf(first)).isEqualTo(1);
    }
}
