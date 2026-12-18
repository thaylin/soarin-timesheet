package org.soarin.timesheet.branding;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.soarin.timesheet.photos.PhotoException;
import org.soarin.timesheet.photos.SafeImageDecoder;

/**
 * Turns an uploaded logo into the small PNG we store (issue #44). Same idea as profile photos
 * ({@code photos.PhotoService}), with two differences:
 *
 * <ul>
 *   <li><b>Transparency is kept.</b> Photos are flattened onto white and saved as JPEG; a logo stays
 *       a PNG with its transparent background, so it looks right on the dark kiosk and the coloured
 *       admin bar.</li>
 *   <li><b>Much smaller:</b> it fits inside {@value #MAX_SIDE}×{@value #MAX_SIDE} px. The banner shows it
 *       at 40×40; storing twice that keeps it sharp on high-resolution ("retina") screens.</li>
 * </ul>
 *
 * <h2>Steps</h2>
 * <ol>
 *   <li>{@link SafeImageDecoder} checks it really is a JPEG/PNG, refuses huge images, and decodes
 *       big ones at reduced size - so a 4000×4000 PNG doesn't need 64 MB on the Raspberry Pi.</li>
 *   <li>Shrunk to fit inside {@value #MAX_SIDE}×{@value #MAX_SIDE}, keeping its shape (a wide logo stays
 *       wide). Small logos are not enlarged.</li>
 *   <li>Turned upright if it's a phone JPEG marked as rotated.</li>
 *   <li>Re-saved as a brand-new PNG. Only the pixels are copied, so hidden metadata (camera
 *       details, GPS location, editing history, text comments) is dropped.</li>
 * </ol>
 */
final class TeamLogoProcessing {

    /** Longest side of the stored logo, in pixels (2× the 40 px it's shown at). */
    static final int MAX_SIDE = 80;

    /** A processed logo, ready to store. */
    record Processed(byte[] png, int width, int height) {
    }

    private TeamLogoProcessing() {
    }

    /**
     * Processes an upload (see the class notes).
     *
     * @throws BrandingException with an admin-friendly message if the file isn't a usable JPEG/PNG
     */
    static Processed process(byte[] upload) {
        BufferedImage decoded;
        try {
            decoded = SafeImageDecoder.decode(upload, MAX_SIDE, "logo");
        } catch (PhotoException e) {
            // Same friendly message, as the exception type the Settings page expects.
            throw new BrandingException(e.getMessage());
        }
        int width = decoded.getWidth();
        int height = decoded.getHeight();
        double scale = Math.min(1.0, MAX_SIDE / (double) Math.max(width, height));
        int targetWidth = Math.max(1, (int) Math.round(width * scale));
        int targetHeight = Math.max(1, (int) Math.round(height * scale));

        // TYPE_INT_ARGB = red, green, blue AND alpha (transparency). A new canvas starts fully
        // transparent, so transparent parts of the logo stay transparent.
        BufferedImage out = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.drawImage(decoded, 0, 0, targetWidth, targetHeight, null);
        } finally {
            g.dispose(); // frees the drawing resources straight away
        }
        out = SafeImageDecoder.uprightIfJpeg(out, upload);
        return new Processed(encodePng(out), out.getWidth(), out.getHeight());
    }

    /**
     * Writes a fresh PNG. {@code ImageIO.write} on a newly drawn image writes only the pixels - no
     * text, time or camera chunks - which is what strips the original file's metadata.
     */
    private static byte[] encodePng(BufferedImage image) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            if (!ImageIO.write(image, "png", bytes)) {
                throw new IOException("no PNG writer");
            }
        } catch (IOException e) {
            throw new BrandingException("The logo couldn't be saved. Please try again.");
        }
        return bytes.toByteArray();
    }
}
