package org.soarin.timesheet.kiosk;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Keeps emoji off the kiosk page (GitHub issue #41).
 *
 * <p>Why: the kiosk is Chromium on a Raspberry Pi, which has no colour-emoji font. Any emoji we put
 * on the page - the notice used to start with a pin, the season line ended with a party popper -
 * is drawn as a black symbol or an empty box. This test reads the kiosk's own files straight from
 * the classpath (no Spring, no database, so it runs in milliseconds) and fails if one sneaks back.
 *
 * <p>Ordinary punctuation such as the en dash in "2026–27" is fine: every font has it. Only the
 * emoji/symbol ranges listed in {@link #isEmoji(int)} are refused.
 */
class KioskPageTextTest {

    /**
     * Every file that makes up the kiosk page (served from {@code src/main/resources/static/}).
     * {@code @ParameterizedTest} + {@code @ValueSource} runs the test once per file, so a failure
     * names the file.
     */
    @ParameterizedTest
    @ValueSource(strings = {"static/index.html", "static/kiosk.js", "static/kiosk.css", "static/kiosk-banner.js"})
    void kioskFilesContainNoEmoji(String path) throws IOException {
        String text = read(path);
        List<String> found = new ArrayList<>();
        text.codePoints().filter(KioskPageTextTest::isEmoji)
                .forEach(cp -> found.add(String.format("U+%04X", cp)));
        assertThat(found).as("emoji in %s (the Pi draws them as black boxes)", path).isEmpty();
    }

    /** The server's own kiosk sentences are shown on the same screen, so check them too. */
    @ParameterizedTest
    @ValueSource(strings = {"SIGNED_IN", "SIGNED_OUT", "ALREADY_SIGNED_IN", "ALREADY_SIGNED_OUT",
            "UNKNOWN_ID", "UNKNOWN_NAME", "NAME_ENTRY_OFF"})
    void serverMessagesContainNoEmoji(String outcome) {
        String message = KioskController.messageFor(ScanOutcome.valueOf(outcome));
        assertThat(message.codePoints().filter(KioskPageTextTest::isEmoji).count()).isZero();
    }

    /** The checker itself must recognise the two emoji that caused issue #41. */
    @ParameterizedTest
    @ValueSource(ints = {0x1F4CC /* pushpin */, 0x1F389 /* party popper */, 0x2705 /* check mark button */})
    void theCheckerRecognisesEmoji(int codePoint) {
        assertThat(isEmoji(codePoint)).isTrue();
        assertThat(isEmoji('–')).isFalse(); // en dash: a normal character
    }

    /**
     * True for code points in the Unicode blocks where emoji live: the big "supplementary" emoji
     * blocks (U+1F000 and up), Miscellaneous Symbols and Dingbats (U+2600-U+27BF), the arrows/stars
     * block many emoji borrow (U+2B00-U+2BFF), and the "show as emoji" variation selector U+FE0F.
     */
    static boolean isEmoji(int cp) {
        return cp >= 0x1F000
                || (cp >= 0x2600 && cp <= 0x27BF)
                || (cp >= 0x2B00 && cp <= 0x2BFF)
                || cp == 0xFE0F;
    }

    private static String read(String path) throws IOException {
        try (InputStream in = KioskPageTextTest.class.getClassLoader().getResourceAsStream(path)) {
            assertThat(in).as("classpath resource %s", path).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
