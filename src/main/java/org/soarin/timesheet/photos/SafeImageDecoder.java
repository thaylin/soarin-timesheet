package org.soarin.timesheet.photos;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Locale;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * Reads an uploaded JPEG or PNG safely and cheaply. Shared by profile photos ({@link PhotoService})
 * and the team logo ({@code org.soarin.timesheet.branding.TeamLogoProcessing}), so both get the
 * same protections:
 *
 * <ul>
 *   <li><b>The file is identified by decoding it</b>, not by its name or the browser's claimed type.
 *       Only JPEG and PNG are accepted (GIF, BMP, WebP, HEIC ... are refused).</li>
 *   <li><b>The size is checked before the pixels are read</b>: images over {@value #MAX_PIXELS} pixels
 *       are refused. Reading the width/height only looks at the file header, so a "decompression
 *       bomb" (a tiny file that claims to be enormous) is rejected before it can use any memory.</li>
 *   <li><b>Big images are decoded at reduced size</b> ("subsampling": only every Nth pixel of every
 *       Nth row is kept). A 12-megapixel phone photo would need ~50 MB as a full image - far too much
 *       on a 1 GB Raspberry Pi running Java with {@code -Xmx224m}. Decoded to roughly twice the final
 *       size it needs well under 1 MB, and still shrinks smoothly afterwards.</li>
 * </ul>
 *
 * <p>Errors are thrown as {@link PhotoException} with a friendly, admin-facing message. The
 * {@code noun} parameter ("photo", "logo") makes the message fit the page it's shown on.
 *
 * <p>This class only has static methods (it keeps no state), so it's {@code final} with a private
 * constructor - nobody needs to create one.
 */
public final class SafeImageDecoder {

    /** Largest image (width × height) we'll even try to read. */
    public static final long MAX_PIXELS = 50_000_000L;

    private SafeImageDecoder() {
    }

    /**
     * Decodes a JPEG or PNG, subsampled so its longest side is roughly {@code 2 × targetSide} (or the
     * original size, if that's smaller already).
     *
     * @param upload     the uploaded bytes
     * @param targetSide the longest side the caller will shrink the image to afterwards, in pixels
     * @param noun       what the image is, for error messages ("photo", "logo")
     * @return the decoded image; PNG transparency is kept (the caller decides what to do with it)
     * @throws PhotoException if the file is empty, not a JPEG/PNG, too large or unreadable
     */
    public static BufferedImage decode(byte[] upload, int targetSide, String noun) {
        if (upload == null || upload.length == 0) {
            throw new PhotoException("Please choose a " + noun + " to upload.");
        }
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(upload))) {
            // ImageIO looks at the first bytes of the file ("magic number") to find a reader.
            Iterator<ImageReader> readers = input == null ? null : ImageIO.getImageReaders(input);
            if (readers == null || !readers.hasNext()) {
                throw notAnImage(noun);
            }
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!format.equals("jpeg") && !format.equals("jpg") && !format.equals("png")) {
                    throw notAnImage(noun);
                }
                // seekForwardOnly=true, ignoreMetadata=true: we never need the metadata, and skipping
                // it saves memory (and the metadata is thrown away anyway when we re-save the image).
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if ((long) width * height > MAX_PIXELS) {
                    throw new PhotoException("That " + noun + " is too large (over 50 megapixels). Please use a smaller one.");
                }
                // Read every Nth pixel so the decoded image is roughly 2x the final size (keeps
                // quality when the caller shrinks it smoothly afterwards).
                int step = Math.max(1, Math.max(width, height) / (targetSide * 2));
                ImageReadParam param = reader.getDefaultReadParam();
                param.setSourceSubsampling(step, step, 0, 0);
                BufferedImage image = reader.read(0, param);
                if (image == null) {
                    throw notAnImage(noun);
                }
                return image;
            } finally {
                reader.dispose(); // frees the reader's native memory straight away
            }
        } catch (PhotoException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            // Corrupt files, unsupported JPEG variants (e.g. CMYK), etc.
            throw new PhotoException("That " + noun + " couldn't be read. Please save it as a normal JPEG or PNG and try again.");
        }
    }

    /**
     * Turns a decoded <b>JPEG</b> upright if the phone that took it marked it as rotated (see
     * {@link ExifOrientation}). Call it after shrinking (turning a small image is quick). PNG files
     * are returned unchanged: they don't carry the JPEG rotation marker, and the rotation helper
     * draws onto a non-transparent canvas, which would flatten a transparent logo.
     *
     * @param image  the decoded (usually already shrunk) image
     * @param upload the original uploaded bytes, where the rotation marker is read from
     */
    public static BufferedImage uprightIfJpeg(BufferedImage image, byte[] upload) {
        boolean jpeg = upload != null && upload.length > 2
                && (upload[0] & 0xFF) == 0xFF && (upload[1] & 0xFF) == 0xD8; // JPEG files start FF D8
        return jpeg ? ExifOrientation.apply(image, ExifOrientation.read(upload)) : image;
    }

    private static PhotoException notAnImage(String noun) {
        return new PhotoException("That file isn't a JPEG or PNG " + noun + ". (iPhone HEIC photos need to be "
                + "converted to JPEG first.)");
    }
}
