package org.soarin.timesheet.kiosk;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Keeps emoji off the kiosk page (GitHub issue #41) and the admin pages (GitHub issue #63).
 *
 * <p>Why: the kiosk is Chromium on a Raspberry Pi, which has no colour-emoji font. Any emoji we put
 * on the page - the notice used to start with a pin, the season line ended with a party popper -
 * is drawn as a black symbol or an empty box. The admin pages are opened on that same Pi (and on
 * other shop computers without emoji fonts), so they follow the same rule. This test reads the
 * files straight from the classpath (no Spring context, no database, so it runs in milliseconds)
 * and fails if one sneaks back.
 *
 * <p>Ordinary punctuation such as the en dash in "2026–27" or the arrow in "&larr; All students"
 * is fine: every font has it. Only the emoji/symbol ranges listed in {@link #isEmoji(int)} are
 * refused.
 *
 * <p>Not covered (on purpose): text an admin types in, such as the team name on Settings. That's
 * the team's own data; if they put an emoji in it, that's their choice.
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

    /**
     * Where the admin area's files live, as Spring "classpath patterns" ({@code **} = any number of
     * folders). Every admin page is a Thymeleaf template under {@code templates/} (including the
     * shared {@code error.html}); its stylesheet and script are under {@code static/admin/}.
     * Because these are patterns, a NEW template or script is checked automatically - nobody has
     * to remember to add it here.
     */
    private static final String[] ADMIN_FILE_PATTERNS = {
            "classpath:templates/**/*.html",
            "classpath:static/admin/**/*.css",
            "classpath:static/admin/**/*.js",
    };

    /**
     * Every admin file (issue #63), one test run per file so a failure names it.
     * {@code @MethodSource} takes the list of files from {@link #adminFiles()} below.
     */
    @ParameterizedTest
    @MethodSource("adminFiles")
    void adminFilesContainNoEmoji(String path) throws IOException {
        kioskFilesContainNoEmoji(path);
    }

    /**
     * Guards the guard: if the patterns above stopped matching (say the templates folder moved),
     * {@link #adminFilesContainNoEmoji} would silently run zero times and always "pass".
     */
    @Test
    void adminScanFindsTheAdminFiles() throws IOException {
        assertThat(adminFiles()).contains("templates/admin/students/list.html", "templates/admin/login.html",
                "templates/error.html", "static/admin/admin.css", "static/admin/admin-idle.js");
    }

    /**
     * Lists the files matching {@link #ADMIN_FILE_PATTERNS} as classpath paths like
     * {@code templates/admin/login.html}. {@link PathMatchingResourcePatternResolver} is the class
     * Spring itself uses to find files by pattern; it works both for folders (when the tests run)
     * and inside a jar.
     */
    static List<String> adminFiles() throws IOException {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        List<String> paths = new ArrayList<>();
        for (String pattern : ADMIN_FILE_PATTERNS) {
            for (Resource resource : resolver.getResources(pattern)) {
                // The full URL ends in ".../templates/admin/login.html"; keep the part from the
                // top-level folder on, which is the name read() and the failure message use.
                String url = resource.getURL().toString();
                int start = url.lastIndexOf(pattern.startsWith("classpath:templates") ? "/templates/" : "/static/");
                paths.add(url.substring(start + 1));
            }
        }
        return paths;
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
