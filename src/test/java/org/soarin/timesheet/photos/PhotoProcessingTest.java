package org.soarin.timesheet.photos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link PhotoService#process}: resizing, re-encoding, metadata stripping and
 * rejecting things that aren't usable photos. No Spring or database needed.
 */
class PhotoProcessingTest {

    /** Makes a test image in memory, encoded as the given format ("png" / "jpg" / "gif"). */
    static byte[] image(int width, int height, String format, boolean transparent) throws IOException {
        BufferedImage img = new BufferedImage(width, height,
                transparent ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(transparent ? new Color(0, 0, 0, 0) : Color.BLUE);
        g.fillRect(0, 0, width, height);
        g.setColor(Color.RED);
        g.fillRect(width / 4, height / 4, width / 2, height / 2);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, format, out);
        return out.toByteArray();
    }

    private static BufferedImage read(byte[] jpeg) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(jpeg));
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    @Test
    void largePhotosAreShrunkToFitWithinTheMaximumSize() throws IOException {
        PhotoService.Processed result = PhotoService.process(image(3000, 2000, "png", false));

        assertThat(result.width()).isEqualTo(400);
        assertThat(result.height()).isEqualTo(267);
        BufferedImage stored = read(result.jpeg());
        assertThat(stored.getWidth()).isEqualTo(400);
        assertThat(result.jpeg()[0]).isEqualTo((byte) 0xFF); // JPEG starts FF D8
        assertThat(result.jpeg()[1]).isEqualTo((byte) 0xD8);
    }

    @Test
    void smallPhotosKeepTheirSize() throws IOException {
        PhotoService.Processed result = PhotoService.process(image(120, 80, "jpg", false));
        assertThat(result.width()).isEqualTo(120);
        assertThat(result.height()).isEqualTo(80);
    }

    @Test
    void transparencyBecomesWhite() throws IOException {
        PhotoService.Processed result = PhotoService.process(image(100, 100, "png", true));
        int corner = read(result.jpeg()).getRGB(1, 1) & 0xFFFFFF;
        assertThat(corner).isGreaterThan(0xF0F0F0); // (near) white, not black
    }

    @Test
    void metadataSuchAsGpsIsStripped() throws IOException {
        byte[] withExif = insertExifSegment(image(800, 600, "jpg", false));
        byte[] exifMarker = "Exif".getBytes(StandardCharsets.US_ASCII);
        assertThat(contains(withExif, exifMarker)).isTrue();

        PhotoService.Processed result = PhotoService.process(withExif);

        assertThat(contains(result.jpeg(), exifMarker)).isFalse();
    }

    // ---- phone photos marked as rotated (EXIF Orientation) ------------------------------------

    /** 300 x 200 JPEG: left half red, right half blue - so we can tell which way it was turned. */
    private static byte[] leftRedRightBlue() throws IOException {
        BufferedImage img = new BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, 150, 200);
        g.setColor(Color.BLUE);
        g.fillRect(150, 0, 150, 200);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "jpg", out);
        return out.toByteArray();
    }

    private static boolean isRed(BufferedImage image, int x, int y) {
        int rgb = image.getRGB(x, y);
        return ((rgb >> 16) & 0xFF) > 200 && (rgb & 0xFF) < 60;
    }

    private static boolean isBlue(BufferedImage image, int x, int y) {
        int rgb = image.getRGB(x, y);
        return (rgb & 0xFF) > 200 && ((rgb >> 16) & 0xFF) < 60;
    }

    @Test
    void portraitPhonePhotosAreTurnedUpright() throws IOException {
        // Orientation 6 = "turn 90° clockwise to display" (the usual portrait phone photo).
        for (boolean bigEndian : new boolean[] {true, false}) {
            PhotoService.Processed result = PhotoService.process(
                    insertExifSegment(leftRedRightBlue(), orientationTiff(6, bigEndian)));

            assertThat(result.width()).isEqualTo(200);   // width and height swapped
            assertThat(result.height()).isEqualTo(300);
            BufferedImage stored = read(result.jpeg());
            assertThat(stored.getWidth()).isEqualTo(200);
            assertThat(isRed(stored, 100, 40)).as("left side is now the top").isTrue();
            assertThat(isBlue(stored, 100, 260)).as("right side is now the bottom").isTrue();
            assertThat(contains(result.jpeg(), "Exif".getBytes(StandardCharsets.US_ASCII))).isFalse();
        }
    }

    @Test
    void otherOrientationsAreTurnedTheRightWay() throws IOException {
        BufferedImage anticlockwise = read(PhotoService.process(
                insertExifSegment(leftRedRightBlue(), orientationTiff(8, true))).jpeg());
        assertThat(isBlue(anticlockwise, 100, 40)).isTrue();
        assertThat(isRed(anticlockwise, 100, 260)).isTrue();

        BufferedImage upsideDown = read(PhotoService.process(
                insertExifSegment(leftRedRightBlue(), orientationTiff(3, false))).jpeg());
        assertThat(upsideDown.getWidth()).isEqualTo(300);
        assertThat(isBlue(upsideDown, 40, 100)).isTrue();
        assertThat(isRed(upsideDown, 260, 100)).isTrue();
    }

    @Test
    void brokenExifIsIgnoredNotAnError() throws IOException {
        // IFD offset pointing far past the end of the segment.
        byte[] badOffset = {'M', 'M', 0, 42, 0x7F, 0, 0, 0};
        BufferedImage stored = read(PhotoService.process(insertExifSegment(leftRedRightBlue(), badOffset)).jpeg());
        assertThat(stored.getWidth()).isEqualTo(300);
        assertThat(isRed(stored, 40, 100)).isTrue();

        // Says it has 500 tags, but the segment ends after one (which isn't Orientation), so the
        // search would run off the end.
        byte[] tooManyTags = orientationTiff(6, true);
        tooManyTags[8] = 0x01;              // count = 0x01F4 = 500
        tooManyTags[9] = (byte) 0xF4;
        tooManyTags[11] = 0x10;             // tag 0x0110 (camera model), not 0x0112
        assertThat(read(PhotoService.process(insertExifSegment(leftRedRightBlue(), tooManyTags)).jpeg()).getWidth())
                .isEqualTo(300);

        assertThat(ExifOrientation.read(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE1, 0x00}))
                .isEqualTo(ExifOrientation.NORMAL);
    }

    @Test
    void onlyJpegAndPngAreAccepted() throws IOException {
        byte[] gif = image(50, 50, "gif", false);
        assertThatThrownBy(() -> PhotoService.process(gif)).isInstanceOf(PhotoException.class)
                .hasMessageContaining("JPEG or PNG");
        assertThatThrownBy(() -> PhotoService.process("hello, not a photo".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(PhotoException.class).hasMessageContaining("JPEG or PNG");
        assertThatThrownBy(() -> PhotoService.process(new byte[0])).isInstanceOf(PhotoException.class)
                .hasMessageContaining("choose a photo");
    }

    @Test
    void absurdlyLargeImagesAreRefusedBeforeDecoding() {
        // A tiny file whose header claims 20000 x 20000 pixels (400 megapixels).
        assertThatThrownBy(() -> PhotoService.process(pngHeaderOnly(20_000, 20_000)))
                .isInstanceOf(PhotoException.class).hasMessageContaining("too large");
    }

    @Test
    void truncatedFilesAreReportedNotCrashed() throws IOException {
        byte[] jpeg = image(400, 300, "jpg", false);
        byte[] cut = java.util.Arrays.copyOf(jpeg, 200);
        assertThatThrownBy(() -> PhotoService.process(cut)).isInstanceOf(PhotoException.class);
    }

    // ---- helpers that build special test files -----------------------------------------------

    /** Inserts a minimal EXIF (APP1) segment (with no tags) right after the JPEG start marker, as phones do. */
    private static byte[] insertExifSegment(byte[] jpeg) {
        return insertExifSegment(jpeg, new byte[] {'M', 'M', 0, 42, 0, 0, 0, 8, 0, 0, 0, 0, 0, 0});
    }

    /** EXIF TIFF data holding just an Orientation tag, in big-endian ("MM") or little-endian ("II") order. */
    private static byte[] orientationTiff(int orientation, boolean bigEndian) {
        ByteBuffer tiff = ByteBuffer.allocate(8 + 2 + 12 + 4)
                .order(bigEndian ? java.nio.ByteOrder.BIG_ENDIAN : java.nio.ByteOrder.LITTLE_ENDIAN);
        tiff.put((byte) (bigEndian ? 'M' : 'I')).put((byte) (bigEndian ? 'M' : 'I'));
        tiff.putShort((short) 42).putInt(8);             // magic number, IFD0 starts at byte 8
        tiff.putShort((short) 1);                        // one tag
        tiff.putShort((short) 0x0112).putShort((short) 3).putInt(1); // Orientation, type SHORT, 1 value
        tiff.putShort((short) orientation).putShort((short) 0);
        tiff.putInt(0);                                  // no next IFD
        return tiff.array();
    }

    private static byte[] insertExifSegment(byte[] jpeg, byte[] tiff) {
        byte[] payload = new byte[6 + tiff.length];
        System.arraycopy("Exif\0\0".getBytes(StandardCharsets.US_ASCII), 0, payload, 0, 6);
        System.arraycopy(tiff, 0, payload, 6, tiff.length);
        int length = payload.length + 2;
        ByteBuffer out = ByteBuffer.allocate(jpeg.length + 4 + payload.length);
        out.put(jpeg, 0, 2); // FF D8
        out.put((byte) 0xFF).put((byte) 0xE1).put((byte) (length >> 8)).put((byte) length);
        out.put(payload);
        out.put(jpeg, 2, jpeg.length - 2);
        return out.array();
    }

    /** A PNG signature + IHDR chunk claiming the given size, with no image data. */
    private static byte[] pngHeaderOnly(int width, int height) {
        ByteBuffer ihdr = ByteBuffer.allocate(17);
        ihdr.put("IHDR".getBytes(StandardCharsets.US_ASCII)).putInt(width).putInt(height)
                .put((byte) 8).put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0);
        CRC32 crc = new CRC32();
        crc.update(ihdr.array());
        ByteBuffer png = ByteBuffer.allocate(8 + 4 + 17 + 4);
        png.put(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'});
        png.putInt(13).put(ihdr.array()).putInt((int) crc.getValue());
        return png.array();
    }
}
