package org.soarin.timesheet.photos;

import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Keeps phone photos the right way up.
 *
 * <h2>Why this exists</h2>
 * Phones usually save every photo in the camera sensor's landscape layout and add an EXIF tag,
 * "Orientation", saying how to turn it for display. {@link PhotoService} deliberately throws all
 * EXIF data away (it can contain the phone's GPS location). Without this class, a portrait photo
 * taken on a phone would then be stored lying on its side. So, before the EXIF data is dropped,
 * {@link #read} finds that one tag, and {@link #apply} turns the pixels the way it says.
 *
 * <h2>How the tag is found</h2>
 * A JPEG is a list of "segments", each starting with the byte {@code FF} and a marker byte. EXIF
 * lives in the APP1 segment ({@code FF E1}), which starts with {@code "Exif\0\0"} followed by a
 * small TIFF structure: a byte-order mark ({@code II} = little-endian, {@code MM} = big-endian),
 * the number 42, then the position of the first list of tags ("IFD0"). Each tag entry is 12
 * bytes; Orientation is tag {@code 0x0112} and its value is a number from 1 to 8.
 * <p>
 * The file comes from a user, so every read is bounds-checked; anything odd simply means "1"
 * (leave the photo as it is) rather than an error.
 */
final class ExifOrientation {

    /** "Leave it as it is" - also the answer for PNGs and anything we can't read. */
    static final int NORMAL = 1;

    private static final int ORIENTATION_TAG = 0x0112;
    private static final byte[] EXIF_HEADER = "Exif\0\0".getBytes(StandardCharsets.US_ASCII);

    private ExifOrientation() {
    }

    /** The EXIF Orientation (1-8) of a JPEG, or {@link #NORMAL} if there isn't one. */
    static int read(byte[] file) {
        try {
            return find(file);
        } catch (IndexOutOfBoundsException e) {
            return NORMAL; // a cut-off or malformed segment: ignore it
        }
    }

    private static int find(byte[] b) {
        if (b.length < 4 || (b[0] & 0xFF) != 0xFF || (b[1] & 0xFF) != 0xD8) {
            return NORMAL; // not a JPEG
        }
        int pos = 2;
        while (pos + 4 <= b.length) {
            if ((b[pos] & 0xFF) != 0xFF) {
                return NORMAL;
            }
            int marker = b[pos + 1] & 0xFF;
            if (marker == 0xD9 || marker == 0xDA) {
                return NORMAL; // end of image / start of the pixel data: no EXIF before it
            }
            int length = u16(b, pos + 2, true); // includes the 2 length bytes
            if (length < 2) {
                return NORMAL;
            }
            int data = pos + 4;
            if (marker == 0xE1 && length >= 2 + EXIF_HEADER.length + 8
                    && Arrays.equals(b, data, data + EXIF_HEADER.length, EXIF_HEADER, 0, EXIF_HEADER.length)) {
                return fromTiff(b, data + EXIF_HEADER.length, pos + 2 + length);
            }
            pos += 2 + length;
        }
        return NORMAL;
    }

    /** Reads Orientation from the TIFF structure starting at {@code tiff} (ending before {@code end}). */
    private static int fromTiff(byte[] b, int tiff, int end) {
        boolean bigEndian;
        if (b[tiff] == 'M' && b[tiff + 1] == 'M') {
            bigEndian = true;
        } else if (b[tiff] == 'I' && b[tiff + 1] == 'I') {
            bigEndian = false;
        } else {
            return NORMAL;
        }
        if (u16(b, tiff + 2, bigEndian) != 42) {
            return NORMAL;
        }
        long ifdOffset = u32(b, tiff + 4, bigEndian);
        if (ifdOffset < 8 || tiff + ifdOffset + 2 > end) {
            return NORMAL;
        }
        int ifd = (int) (tiff + ifdOffset);
        int count = u16(b, ifd, bigEndian);
        for (int i = 0; i < count; i++) {
            int entry = ifd + 2 + i * 12;
            if (entry + 12 > end) {
                return NORMAL;
            }
            if (u16(b, entry, bigEndian) == ORIENTATION_TAG) {
                int value = u16(b, entry + 8, bigEndian); // a SHORT, stored in the first 2 value bytes
                return value >= 1 && value <= 8 ? value : NORMAL;
            }
        }
        return NORMAL;
    }

    private static int u16(byte[] b, int i, boolean bigEndian) {
        int hi = bigEndian ? b[i] : b[i + 1];
        int lo = bigEndian ? b[i + 1] : b[i];
        return ((hi & 0xFF) << 8) | (lo & 0xFF);
    }

    private static long u32(byte[] b, int i, boolean bigEndian) {
        long a = u16(b, bigEndian ? i : i + 2, bigEndian);
        long c = u16(b, bigEndian ? i + 2 : i, bigEndian);
        return (a << 16) | c;
    }

    /**
     * Returns the image turned/flipped the way the EXIF orientation says, so it displays upright.
     * Orientations 5-8 swap width and height (the photo was taken in portrait).
     *
     * <pre>
     *   1 as is          2 mirror left-right     3 turn 180°        4 mirror top-bottom
     *   5 swap x and y   6 turn 90° clockwise    7 swap + 180°      8 turn 90° anticlockwise
     * </pre>
     */
    static BufferedImage apply(BufferedImage image, int orientation) {
        if (orientation <= NORMAL || orientation > 8) {
            return image;
        }
        int w = image.getWidth();
        int h = image.getHeight();
        // AffineTransform(m00, m10, m01, m11, m02, m12) maps a pixel (x, y) to
        // (m00*x + m01*y + m02,  m10*x + m11*y + m12).
        AffineTransform t = switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);   // x' = w - x
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);  // x' = w - x, y' = h - y
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);   // y' = h - y
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);    // x' = y,     y' = x
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);   // x' = h - y, y' = x
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);  // x' = h - y, y' = w - x
            default -> new AffineTransform(0, -1, 1, 0, 0, w);  // 8: x' = y,  y' = w - x
        };
        boolean swap = orientation >= 5;
        BufferedImage out = new BufferedImage(swap ? h : w, swap ? w : h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.drawImage(image, t, null);
        } finally {
            g.dispose();
        }
        return out;
    }
}
