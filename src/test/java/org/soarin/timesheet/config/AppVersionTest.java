package org.soarin.timesheet.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Unit tests for {@link AppVersion} (no Spring context or database needed).
 *
 * <p>{@link StaticListableBeanFactory} is a tiny hand-filled Spring bean container; its
 * {@code getBeanProvider(...)} gives the same {@code ObjectProvider} that Spring would inject.
 */
@ExtendWith(OutputCaptureExtension.class)
class AppVersionTest {

    private static AppVersion withBuildVersion(String version) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        if (version != null) {
            Properties props = new Properties();
            props.setProperty("version", version);
            beans.addBean("buildProperties", new BuildProperties(props));
        }
        return new AppVersion(beans.getBeanProvider(BuildProperties.class));
    }

    @Test
    void showsTheBuildVersionWithAV() {
        AppVersion version = withBuildVersion("1.4.2");
        assertThat(version.version()).isEqualTo("1.4.2");
        assertThat(version.display()).isEqualTo("v1.4.2");
    }

    /**
     * Between releases main's pom.xml says e.g. 2.0.0-dev (docs/RELEASING.md). That must never look
     * like the release v2.0.0 in the footer or on Settings.
     */
    @Test
    void marksADevVersionAsNotARelease() {
        AppVersion version = withBuildVersion("2.0.0-dev");
        assertThat(version.version()).isEqualTo("2.0.0-dev");
        assertThat(version.isRelease()).isFalse();
        assertThat(version.display()).isEqualTo("v2.0.0-dev (development build, not a release)");
    }

    @Test
    void aPlainNumberIsARelease() {
        assertThat(withBuildVersion("1.0.0").isRelease()).isTrue();
        assertThat(withBuildVersion("10.20.30").isRelease()).isTrue();
        assertThat(withBuildVersion("1.0").isRelease()).isFalse();
        assertThat(withBuildVersion("1.0.0-SNAPSHOT").isRelease()).isFalse();
        assertThat(withBuildVersion(null).isRelease()).isFalse();
    }

    @Test
    void saysDevelopmentBuildWithoutBuildInfo() {
        AppVersion version = withBuildVersion(null);
        assertThat(version.version()).isEqualTo("development build");
        assertThat(version.display()).isEqualTo("development build");
    }

    @Test
    void logsTheReadyLineTheUpdateScriptWaitsFor(CapturedOutput output) {
        withBuildVersion("1.4.2").logReady();
        assertThat(output.getOut()).contains("Soarin Timesheet version 1.4.2 is ready");
        assertThat(output.getOut()).doesNotContain("not a release");
    }

    /** A dev build keeps the exact ready line (the scripts need it) and adds a warning after it. */
    @Test
    void aDevBuildLogsTheSameReadyLinePlusAWarning(CapturedOutput output) {
        withBuildVersion("2.0.0-dev").logReady();
        assertThat(output.getOut()).contains("Soarin Timesheet version 2.0.0-dev is ready");
        assertThat(output.getOut()).contains("This is a development build (2.0.0-dev), not a release");
    }

    /**
     * scripts/update.sh and scripts/rollback.sh grep the app's log for this exact sentence. If
     * someone rewords the log line in AppVersion, the scripts would wait forever and then report
     * a failed update - so check both still agree. (Maven runs tests from the project folder.)
     */
    @Test
    void theUpdateScriptsLookForTheSameReadyLine() throws IOException {
        String script = Files.readString(Path.of("scripts", "update-common.sh"));
        assertThat(script).contains("READY_MESSAGE='Soarin Timesheet version %s is ready'");
    }
}
