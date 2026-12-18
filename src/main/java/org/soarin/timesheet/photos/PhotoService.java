package org.soarin.timesheet.photos;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Clock;
import java.util.Collection;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.soarin.timesheet.student.PersonDeactivatedEvent;
import org.soarin.timesheet.student.StudentRepository;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Profile pictures for students and mentors - shown only to admins, never on the kiosk.
 *
 * <h2>What happens to an upload</h2>
 * <ol>
 *   <li><b>Checked by decoding it</b>, not by trusting the file name or the browser's claimed type.
 *       Only JPEG and PNG are accepted (iPhone HEIC photos must be converted first).</li>
 *   <li><b>Decoded at reduced size</b> when large ("subsampling"), so a 12-megapixel phone photo
 *       doesn't need ~50 MB of memory on the Raspberry Pi. Images over {@value #MAX_PIXELS} pixels are
 *       refused.</li>
 *   <li><b>Shrunk</b> so the longest side is at most {@value #MAX_SIDE} px.</li>
 *   <li><b>Turned the right way up</b> if a phone marked it as rotated (see {@link ExifOrientation}) -
 *       needed because the next step throws that marker away.</li>
 *   <li><b>Re-saved as a fresh JPEG</b> with no metadata. This strips EXIF data such as the phone's
 *       GPS location and the time the photo was taken - privacy matters for student photos.</li>
 * </ol>
 * Only that small JPEG is stored (in the database, so backups include it); the original is never
 * kept.
 */
@Service
public class PhotoService {

    private static final Logger log = LoggerFactory.getLogger(PhotoService.class);

    /** Longest side of a stored photo, in pixels. */
    public static final int MAX_SIDE = 400;

    /** Largest image (width × height) we'll even try to read (see {@link SafeImageDecoder}). */
    public static final long MAX_PIXELS = SafeImageDecoder.MAX_PIXELS;

    /** JPEG quality for stored photos (0-1). 0.85 looks good and keeps files small. */
    static final float JPEG_QUALITY = 0.85f;

    /** What a person's photo record says (without the image bytes), for the edit page. */
    public record PhotoInfo(int width, int height, String uploadedBy, java.time.Instant uploadedAt) {
    }

    /** A processed photo, ready to store. */
    record Processed(byte[] jpeg, int width, int height) {
    }

    private final StudentPhotoRepository photos;
    private final StudentRepository people;
    private final Clock clock;

    public PhotoService(StudentPhotoRepository photos, StudentRepository people, Clock clock) {
        this.photos = photos;
        this.people = people;
        this.clock = clock;
    }

    /** Stores (or replaces) a person's photo. @throws PhotoException if the file isn't usable */
    @Transactional
    public void save(long personId, byte[] upload, String actorUsername) {
        if (!people.existsById(personId)) {
            throw new PhotoException("That person doesn't exist.");
        }
        Processed processed = process(upload);
        StudentPhoto photo = photos.findById(personId).orElseGet(() -> new StudentPhoto(personId));
        photo.replace(processed.jpeg(), processed.width(), processed.height(), actorUsername, clock.instant());
        photos.save(photo);
        log.info("Admin '{}' set the photo for person id {} ({}x{}, {} bytes)", actorUsername, personId,
                processed.width(), processed.height(), processed.jpeg().length);
    }

    /**
     * A student or mentor was deactivated (left the team): delete their photo. Runs inside the
     * deactivation's transaction (see {@link PersonDeactivatedEvent}). Keeping photos of people who
     * have left would be personal data with no purpose (FERPA data minimisation).
     */
    @EventListener
    public void onPersonDeactivated(PersonDeactivatedEvent event) {
        remove(event.personId(), event.actorUsername());
    }

    /** Removes a person's photo, if they have one. */
    @Transactional
    public void remove(long personId, String actorUsername) {
        if (photos.existsById(personId)) {
            photos.deleteById(personId);
            log.info("Admin '{}' removed the photo for person id {}", actorUsername, personId);
        }
    }

    /** The stored photo (small JPEG), if any. */
    @Transactional(readOnly = true)
    public Optional<StudentPhoto> find(long personId) {
        return photos.findById(personId);
    }

    /** Facts about the stored photo (no image bytes), if any. */
    @Transactional(readOnly = true)
    public Optional<PhotoInfo> info(long personId) {
        return photos.findById(personId)
                .map(p -> new PhotoInfo(p.getWidth(), p.getHeight(), p.getUploadedBy(), p.getUploadedAt()));
    }

    /** Which of these people have a photo (ids only - cheap, for list thumbnails). */
    @Transactional(readOnly = true)
    public Set<Long> idsWithPhoto(Collection<Long> personIds) {
        return personIds.isEmpty() ? Set.of() : new HashSet<>(photos.findIdsWithPhoto(personIds));
    }

    // ---- image processing --------------------------------------------------------------------

    /**
     * Turns an uploaded file into a small, metadata-free JPEG (see the class notes).
     *
     * @throws PhotoException with an admin-friendly message for anything that isn't a usable JPEG/PNG
     */
    static Processed process(byte[] upload) {
        BufferedImage decoded = decode(upload);
        int width = decoded.getWidth();
        int height = decoded.getHeight();
        double scale = Math.min(1.0, MAX_SIDE / (double) Math.max(width, height));
        int targetWidth = Math.max(1, (int) Math.round(width * scale));
        int targetHeight = Math.max(1, (int) Math.round(height * scale));

        // Draw onto a plain RGB canvas: shrinks it, and flattens PNG transparency onto white
        // (JPEG has no transparency).
        BufferedImage out = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, targetWidth, targetHeight);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(decoded, 0, 0, targetWidth, targetHeight, null);
        } finally {
            g.dispose();
        }
        // Done after shrinking, so it turns a small image (quick, little memory on the Pi).
        out = ExifOrientation.apply(out, ExifOrientation.read(upload));
        return new Processed(encodeJpeg(out), out.getWidth(), out.getHeight());
    }

    /**
     * Reads a JPEG or PNG, subsampling big images while decoding to save memory. The checks live in
     * {@link SafeImageDecoder}, shared with the team logo.
     */
    private static BufferedImage decode(byte[] upload) {
        return SafeImageDecoder.decode(upload, MAX_SIDE, "photo");
    }

    /** Writes a JPEG with no metadata (passing null metadata to the writer is what strips EXIF). */
    private static byte[] encodeJpeg(BufferedImage image) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream output = ImageIO.createImageOutputStream(bytes)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(JPEG_QUALITY);
            writer.setOutput(output);
            writer.write(null, new IIOImage(image, null, null), param);
        } catch (IOException e) {
            throw new PhotoException("The photo couldn't be saved. Please try again.");
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }
}
