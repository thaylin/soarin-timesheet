package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.notices.NoticeService;
import org.soarin.timesheet.notices.StudentNoticeRepository;
import org.soarin.timesheet.student.PersonKind;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentDetails;
import org.soarin.timesheet.student.StudentService;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Kiosk notices through the admin pages ({@code NoticeAdminController}) and who may use them. */
class NoticeAdminTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private StudentService people;

    @Autowired
    private NoticeService notices;

    @Autowired
    private StudentNoticeRepository rows;

    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");
    private static final RequestPostProcessor MONA = user("mona").roles("MENTOR");

    /**
     * The "has a notice" badge on the Students and Mentors lists: the word "Notice" in a yellow
     * badge (it used to start with a pin emoji, removed in issue #63). Matched on its tooltip plus
     * text, because the word "notice" alone appears elsewhere on those pages.
     */
    private static final String NOTICE_BADGE = "title=\"Has a kiosk notice (see Edit)\">Notice</span>";

    private Student ada;
    private Student sam;

    @BeforeEach
    void setUp() {
        createAdmin("chris");
        createMentor("mona");
        setNow("2026-03-10T15:00");
        ada = createStudent("1001", "Ada", "Lovelace");
        sam = people.create(new StudentDetails("M-100", "Sam", "Smith"), PersonKind.MENTOR, "chris");
    }

    private String noticeUrl(Student s) {
        return "/admin/people/" + s.getId() + "/notice";
    }

    @Test
    void addANoticeFromTheEditPage() throws Exception {
        mvc.perform(get("/admin/students/" + ada.getId() + "/edit").with(CHRIS))
                .andExpect(content().string(containsString("Kiosk notice")))
                .andExpect(content().string(containsString("Anyone standing near the kiosk can read it")))
                .andExpect(content().string(containsString("Add notice")));

        mvc.perform(post(noticeUrl(ada)).with(CHRIS).with(csrf())
                        .param("message", "Please see Mr. Lee").param("showOnce", "true").param("showUntil", "2026-03-20"))
                .andExpect(redirectedUrl("/admin/students/" + ada.getId() + "/edit"))
                .andExpect(flash().attribute("message", "Kiosk notice saved."));

        assertThat(notices.info(ada.getId())).hasValueSatisfying(n -> {
            assertThat(n.message()).isEqualTo("Please see Mr. Lee");
            assertThat(n.showOnce()).isTrue();
            assertThat(n.showUntil()).isEqualTo(LocalDate.parse("2026-03-20"));
            assertThat(n.setBy()).isEqualTo("chris");
        });
        mvc.perform(get("/admin/students/" + ada.getId() + "/edit").with(CHRIS))
                .andExpect(content().string(containsString("Please see Mr. Lee")))
                .andExpect(content().string(containsString("Shows at their next sign-in, then is removed automatically")))
                .andExpect(content().string(containsString("Remove notice")));
    }

    @Test
    void untickingShowOnceAndClearingTheDateTurnsThemOff() throws Exception {
        notices.set(ada.getId(), "Old", true, LocalDate.parse("2026-03-20"), "chris");
        // An unticked checkbox sends nothing; an empty date field sends "".
        mvc.perform(post(noticeUrl(ada)).with(CHRIS).with(csrf()).param("message", "New").param("showUntil", ""))
                .andExpect(flash().attribute("message", "Kiosk notice saved."));
        assertThat(notices.info(ada.getId())).hasValueSatisfying(n -> {
            assertThat(n.message()).isEqualTo("New");
            assertThat(n.showOnce()).isFalse();
            assertThat(n.showUntil()).isNull();
        });
    }

    @Test
    void problemsComeBackAsMessagesOnTheEditPage() throws Exception {
        mvc.perform(post(noticeUrl(ada)).with(CHRIS).with(csrf()).param("message", "  "))
                .andExpect(redirectedUrl("/admin/students/" + ada.getId() + "/edit"))
                .andExpect(flash().attribute("error", containsString("type the notice")));
        mvc.perform(post(noticeUrl(ada)).with(CHRIS).with(csrf()).param("message", "Hi").param("showUntil", "2026-03-01"))
                .andExpect(flash().attribute("error", containsString("in the past")));
        mvc.perform(post(noticeUrl(ada)).with(CHRIS).with(csrf()).param("message", "Hi").param("showUntil", "next tuesday"))
                .andExpect(flash().attribute("error", containsString("isn't a valid date")));
        assertThat(rows.count()).isZero();
    }

    @Test
    void removeANotice() throws Exception {
        notices.set(ada.getId(), "Hi", false, null, "chris");
        mvc.perform(post(noticeUrl(ada) + "/delete").with(CHRIS).with(csrf()))
                .andExpect(redirectedUrl("/admin/students/" + ada.getId() + "/edit"))
                .andExpect(flash().attribute("message", "Kiosk notice removed."));
        assertThat(rows.count()).isZero();
    }

    @Test
    void mentorsCanHaveNoticesToo() throws Exception {
        mvc.perform(post(noticeUrl(sam)).with(CHRIS).with(csrf()).param("message", "Keys are in the office"))
                .andExpect(redirectedUrl("/admin/mentors/" + sam.getId() + "/edit"));
        mvc.perform(get("/admin/mentors/" + sam.getId() + "/edit").with(CHRIS))
                .andExpect(content().string(containsString("Keys are in the office")));
    }

    @Test
    void addPagesHaveNoNoticeBox() throws Exception {
        mvc.perform(get("/admin/students/new").with(CHRIS)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Kiosk notice"))));
        mvc.perform(get("/admin/mentors/new").with(CHRIS)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Kiosk notice"))));
    }

    @Test
    void listsMarkPeopleWithANoticeForAdminsOnly() throws Exception {
        notices.set(ada.getId(), "Hi", false, null, "chris");
        notices.set(sam.getId(), "Hi", false, null, "chris");

        mvc.perform(get("/admin/students").with(CHRIS)).andExpect(content().string(containsString(NOTICE_BADGE)));
        mvc.perform(get("/admin/mentors").with(CHRIS)).andExpect(content().string(containsString(NOTICE_BADGE)));
        mvc.perform(get("/admin/students").with(MONA)).andExpect(content().string(not(containsString(NOTICE_BADGE))));
        mvc.perform(get("/admin/mentors").with(MONA)).andExpect(content().string(not(containsString(NOTICE_BADGE))));
    }

    @Test
    void mentorLoginsCanNotSetOrRemoveNotices() throws Exception {
        mvc.perform(post(noticeUrl(ada)).with(MONA).with(csrf()).param("message", "Hi")).andExpect(status().isForbidden());
        notices.set(ada.getId(), "Hi", false, null, "chris");
        mvc.perform(post(noticeUrl(ada) + "/delete").with(MONA).with(csrf())).andExpect(status().isForbidden());
        assertThat(rows.count()).isEqualTo(1);
    }

    @Test
    void unknownPersonIs404() throws Exception {
        mvc.perform(post("/admin/people/999999/notice").with(CHRIS).with(csrf()).param("message", "Hi"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/admin/people/999999/notice/delete").with(CHRIS).with(csrf()))
                .andExpect(status().isNotFound());
    }
}
