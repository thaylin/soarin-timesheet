package org.soarin.timesheet.branding;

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
 * Unit tests for {@link TeamLogoProcessing}: logos are shrunk to fit 80×80 keeping their shape,
 * transparency survives (unlike profile photos), metadata is stripped and non-images are refused.
 * No Spring or database needed.
 */
class TeamLogoProcessingTest {

    /** A test logo: transparent (or blue) background with a red square in the middle. */
    static byte[] logo(int width, int height, String format, boolean transparent) throws IOException {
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

    private static BufferedImage read(byte[] png) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(png));
    }

    private static int alpha(BufferedImage image, int x, int y) {
        return (image.getRGB(x, y) >>> 24) & 0xFF;
    }

    @Test
    void bigLogosAreShrunkToEightyPixelsAndSavedAsPng() throws IOException {
        TeamLogoProcessing.Processed result = TeamLogoProcessing.process(logo(1000, 1000, "png", false));

        assertThat(result.width()).isEqualTo(80);
        assertThat(result.height()).isEqualTo(80);
        // PNG files start with the bytes 0x89 'P' 'N' 'G'.
        assertThat(result.png()[0]).isEqualTo((byte) 0x89);
        assertThat(new String(result.png(), 1, 3, StandardCharsets.US_ASCII)).isEqualTo("PNG");
        assertThat(read(result.png()).getWidth()).isEqualTo(80);
    }

    @Test
    void transparencyIsKept() throws IOException {
        BufferedImage stored = read(TeamLogoProcessing.process(logo(400, 400, "png", true)).png());

        assertThat(stored.getColorModel().hasAlpha()).isTrue();
        assertThat(alpha(stored, 2, 2)).as("transparent corner stays transparent").isZero();
        assertThat(alpha(stored, 40, 40)).as("the red middle stays solid").isEqualTo(255);
        assertThat((stored.getRGB(40, 40) >> 16) & 0xFF).isGreaterThan(200);
    }

    @Test
    void wideLogosKeepTheirShape() throws IOException {
        TeamLogoProcessing.Processed result = TeamLogoProcessing.process(logo(400, 200, "png", true));
        assertThat(result.width()).isEqualTo(80);
        assertThat(result.height()).isEqualTo(40);
    }

    @Test
    void smallLogosAreNotEnlarged() throws IOException {
        TeamLogoProcessing.Processed result = TeamLogoProcessing.process(logo(32, 32, "png", true));
        assertThat(result.width()).isEqualTo(32);
        assertThat(result.height()).isEqualTo(32);
    }

    @Test
    void jpegLogosAreAcceptedAndStoredAsPng() throws IOException {
        TeamLogoProcessing.Processed result = TeamLogoProcessing.process(logo(300, 300, "jpg", false));
        assertThat(new String(result.png(), 1, 3, StandardCharsets.US_ASCII)).isEqualTo("PNG");
        assertThat(result.width()).isEqualTo(80);
    }

    @Test
    void hiddenTextInThePngIsStripped() throws IOException {
        byte[] withText = insertTextChunk(logo(200, 200, "png", true), "Author", "hidden-note-123");
        byte[] marker = "hidden-note-123".getBytes(StandardCharsets.US_ASCII);
        assertThat(contains(withText, marker)).isTrue();

        byte[] stored = TeamLogoProcessing.process(withText).png();

        assertThat(contains(stored, marker)).isFalse();
        assertThat(contains(stored, "tEXt".getBytes(StandardCharsets.US_ASCII))).isFalse();
    }

    @Test
    void onlyJpegAndPngAreAccepted() throws IOException {
        byte[] gif = logo(50, 50, "gif", false);
        assertThatThrownBy(() -> TeamLogoProcessing.process(gif)).isInstanceOf(BrandingException.class)
                .hasMessageContaining("isn't a JPEG or PNG logo");
        assertThatThrownBy(() -> TeamLogoProcessing.process("<svg></svg>".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(BrandingException.class).hasMessageContaining("JPEG or PNG");
        assertThatThrownBy(() -> TeamLogoProcessing.process(new byte[0])).isInstanceOf(BrandingException.class)
                .hasMessageContaining("choose a logo");
        assertThatThrownBy(() -> TeamLogoProcessing.process(null)).isInstanceOf(BrandingException.class)
                .hasMessageContaining("choose a logo");
    }

    @Test
    void truncatedFilesAreReportedNotCrashed() throws IOException {
        byte[] png = logo(400, 300, "png", true);
        byte[] cut = java.util.Arrays.copyOf(png, 60);
        assertThatThrownBy(() -> TeamLogoProcessing.process(cut)).isInstanceOf(BrandingException.class);
    }

    // ---- helpers ------------------------------------------------------------------------------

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

    /**
     * Inserts a PNG "tEXt" chunk (a hidden keyword/value note, like the author or editing software)
     * right after the IHDR chunk. PNG layout: 8-byte signature, then chunks of
     * [length][type][data][CRC of type+data]; IHDR is always first and 13 bytes long.
     */
    private static byte[] insertTextChunk(byte[] png, String keyword, String text) {
        byte[] data = (keyword + "\0" + text).getBytes(StandardCharsets.ISO_8859_1);
        ByteBuffer typeAndData = ByteBuffer.allocate(4 + data.length);
        typeAndData.put("tEXt".getBytes(StandardCharsets.US_ASCII)).put(data);
        CRC32 crc = new CRC32();
        crc.update(typeAndData.array());

        int afterIhdr = 8 + 4 + 4 + 13 + 4;
        ByteBuffer out = ByteBuffer.allocate(png.length + 4 + typeAndData.capacity() + 4);
        out.put(png, 0, afterIhdr);
        out.putInt(data.length).put(typeAndData.array()).putInt((int) crc.getValue());
        out.put(png, afterIhdr, png.length - afterIhdr);
        return out.array();
    }
}
