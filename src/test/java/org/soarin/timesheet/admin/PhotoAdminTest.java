package org.soarin.timesheet.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.photos.PhotoService;
import org.soarin.timesheet.photos.StudentPhotoRepository;
import org.soarin.timesheet.student.PersonKind;
import org.soarin.timesheet.student.Student;
import org.soarin.timesheet.student.StudentDetails;
import org.soarin.timesheet.student.StudentService;
import org.soarin.timesheet.support.IntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Profile pictures through the admin pages ({@code PhotoAdminController}). The image processing
 * itself (resizing, stripping EXIF, rejecting bad files) is tested in {@code PhotoProcessingTest};
 * this class checks the pages, the database and who is allowed to see photos.
 */
class PhotoAdminTest extends IntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private StudentService people;

    @Autowired
    private PhotoService photos;

    @Autowired
    private StudentPhotoRepository photoRows;

    private static final RequestPostProcessor CHRIS = user("chris").roles("ADMIN");
    private static final RequestPostProcessor MONA = user("mona").roles("MENTOR");

    private Student ada;
    private Student sam;

    @BeforeEach
    void setUp() {
        createAdmin("chris");
        createMentor("mona");
        ada = createStudent("1001", "Ada", "Lovelace");
        sam = people.create(new StudentDetails("M-100", "Sam", "Smith", null), PersonKind.MENTOR, "chris");
    }

    /** A plain PNG of the given size, like a photo straight off a phone (just a lot smaller in bytes). */
    private static byte[] png(int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.ORANGE);
        g.fillRect(0, 0, width, height);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static MockMultipartFile file(byte[] content) {
        return new MockMultipartFile("photo", "photo.png", "image/png", content);
    }

    private void upload(Student person, byte[] content) throws Exception {
        mvc.perform(multipart("/admin/people/" + person.getId() + "/photo").file(file(content)).with(CHRIS).with(csrf()));
    }

    // ---- uploading, replacing, removing -----------------------------------------------------

    @Test
    void uploadShrinksThePhotoAndShowsItOnTheEditPage() throws Exception {
        mvc.perform(multipart("/admin/people/" + ada.getId() + "/photo").file(file(png(1600, 1200)))
                        .with(CHRIS).with(csrf()))
                .andExpect(redirectedUrl("/admin/students/" + ada.getId() + "/edit"))
                .andExpect(flash().attribute("message", "Photo saved."));

        // Served back as a JPEG no bigger than 400 px on its longest side.
        byte[] served = mvc.perform(get("/admin/people/" + ada.getId() + "/photo").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_JPEG))
                // Never kept in the browser cache on a shared computer (Spring Security default header).
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andReturn().getResponse().getContentAsByteArray();
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(served));
        assertThat(image.getWidth()).isEqualTo(400);
        assertThat(image.getHeight()).isEqualTo(300);

        assertThat(photos.info(ada.getId())).hasValueSatisfying(info -> assertThat(info.uploadedBy()).isEqualTo("chris"));
        mvc.perform(get("/admin/students/" + ada.getId() + "/edit").with(CHRIS))
                .andExpect(content().string(containsString("Profile picture")))
                .andExpect(content().string(containsString("Replace photo")))
                .andExpect(content().string(containsString("Uploaded by chris")));
    }

    @Test
    void uploadingAgainReplacesTheOldPhoto() throws Exception {
        upload(ada, png(100, 100));
        upload(ada, png(200, 50));

        assertThat(photoRows.count()).isEqualTo(1);
        assertThat(photos.info(ada.getId())).hasValueSatisfying(info -> {
            assertThat(info.width()).isEqualTo(200);
            assertThat(info.height()).isEqualTo(50);
        });
    }

    @Test
    void removeDeletesThePhoto() throws Exception {
        upload(ada, png(100, 100));

        mvc.perform(post("/admin/people/" + ada.getId() + "/photo/delete").with(CHRIS).with(csrf()))
                .andExpect(redirectedUrl("/admin/students/" + ada.getId() + "/edit"))
                .andExpect(flash().attribute("message", "Photo removed."));

        assertThat(photoRows.count()).isZero();
        mvc.perform(get("/admin/people/" + ada.getId() + "/photo").with(CHRIS)).andExpect(status().isNotFound());
        mvc.perform(get("/admin/students/" + ada.getId() + "/edit").with(CHRIS))
                .andExpect(content().string(containsString("No photo")));
    }

    @Test
    void aFileThatIsNotAPhotoIsRefusedWithAFriendlyMessage() throws Exception {
        MockMultipartFile text = new MockMultipartFile("photo", "notes.txt", "text/plain",
                "hello".getBytes(StandardCharsets.UTF_8));
        mvc.perform(multipart("/admin/people/" + ada.getId() + "/photo").file(text).with(CHRIS).with(csrf()))
                .andExpect(redirectedUrl("/admin/students/" + ada.getId() + "/edit"))
                .andExpect(flash().attribute("error", containsString("isn't a JPEG or PNG")));
        assertThat(photoRows.count()).isZero();
    }

    @Test
    void mentorPhotosReturnToTheMentorEditPage() throws Exception {
        mvc.perform(multipart("/admin/people/" + sam.getId() + "/photo").file(file(png(50, 50))).with(CHRIS).with(csrf()))
                .andExpect(redirectedUrl("/admin/mentors/" + sam.getId() + "/edit"));
        mvc.perform(get("/admin/mentors/" + sam.getId() + "/edit").with(CHRIS))
                .andExpect(content().string(containsString("Replace photo")));
    }

    @Test
    void unknownPersonIs404() throws Exception {
        mvc.perform(get("/admin/people/999999/photo").with(CHRIS)).andExpect(status().isNotFound());
        mvc.perform(multipart("/admin/people/999999/photo").file(file(png(10, 10))).with(CHRIS).with(csrf()))
                .andExpect(status().isNotFound());
        mvc.perform(post("/admin/people/999999/photo/delete").with(CHRIS).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void addPagesHaveNoPhotoSection() throws Exception {
        // There's nobody to attach a photo to until the person has been saved.
        mvc.perform(get("/admin/students/new").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Profile picture"))));
        mvc.perform(get("/admin/mentors/new").with(CHRIS))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Profile picture"))));
    }

    // ---- deactivating someone deletes their photo -------------------------------------------

    @Test
    void deactivatingAStudentDeletesTheirPhotoButNobodyElses() throws Exception {
        Student bob = createStudent("1002", "Bob", "Builder");
        upload(ada, png(100, 100));
        upload(bob, png(100, 100));

        mvc.perform(post("/admin/students/" + ada.getId() + "/deactivate").with(CHRIS).with(csrf()))
                .andExpect(flash().attribute("message", containsString("Their profile picture was deleted.")));

        assertThat(photos.info(ada.getId())).isEmpty();
        assertThat(photos.info(bob.getId())).isPresent();
        mvc.perform(get("/admin/people/" + ada.getId() + "/photo").with(CHRIS)).andExpect(status().isNotFound());

        // Reactivating doesn't bring it back (it was deleted, not hidden).
        mvc.perform(post("/admin/students/" + ada.getId() + "/reactivate").with(CHRIS).with(csrf()));
        assertThat(photos.info(ada.getId())).isEmpty();
    }

    @Test
    void deactivatingAMentorDeletesTheirPhotoToo() throws Exception {
        upload(sam, png(100, 100));
        mvc.perform(post("/admin/mentors/" + sam.getId() + "/deactivate").with(CHRIS).with(csrf()))
                .andExpect(flash().attribute("message", containsString("Their profile picture was deleted.")));
        assertThat(photoRows.count()).isZero();
    }

    @Test
    void theMessageOnlyMentionsAPhotoIfThereWasOne() throws Exception {
        mvc.perform(post("/admin/students/" + ada.getId() + "/deactivate").with(CHRIS).with(csrf()))
                .andExpect(flash().attribute("message", not(containsString("profile picture"))));
    }

    // ---- who can see photos ----------------------------------------------------------------

    @Test
    void listsAndTimesheetShowThumbnailsToAdmins() throws Exception {
        upload(ada, png(100, 100));
        upload(sam, png(100, 100));

        mvc.perform(get("/admin/students").with(CHRIS))
                .andExpect(content().string(containsString("/admin/people/" + ada.getId() + "/photo")));
        mvc.perform(get("/admin/mentors").with(CHRIS))
                .andExpect(content().string(containsString("/admin/people/" + sam.getId() + "/photo")));
        mvc.perform(get("/admin/students/" + ada.getId() + "/timesheet").with(CHRIS))
                .andExpect(content().string(containsString("/admin/people/" + ada.getId() + "/photo")));
    }

    @Test
    void mentorLoginsCanNotSeeOrChangePhotos() throws Exception {
        upload(ada, png(100, 100));

        mvc.perform(get("/admin/people/" + ada.getId() + "/photo").with(MONA)).andExpect(status().isForbidden());
        mvc.perform(multipart("/admin/people/" + ada.getId() + "/photo").file(file(png(10, 10))).with(MONA).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/people/" + ada.getId() + "/photo/delete").with(MONA).with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(photoRows.count()).isEqualTo(1);

        // The pages mentors can read don't even link to the photo.
        mvc.perform(get("/admin/students").with(MONA))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("/photo"))));
        mvc.perform(get("/admin/mentors").with(MONA))
                .andExpect(content().string(not(containsString("/photo"))));
        mvc.perform(get("/admin/students/" + ada.getId() + "/timesheet").with(MONA))
                .andExpect(content().string(not(containsString("/photo"))));
    }

    @Test
    void theKioskCanNotReachPhotos() throws Exception {
        upload(ada, png(100, 100));
        // Not signed in (which is what the kiosk is): sent to the login page, no picture.
        mvc.perform(get("/admin/people/" + ada.getId() + "/photo")).andExpect(status().is3xxRedirection());
    }
}
