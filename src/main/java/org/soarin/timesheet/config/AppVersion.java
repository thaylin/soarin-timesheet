package org.soarin.timesheet.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Which version of the app is running (GitHub issue #51).
 *
 * <p><b>Where the number comes from:</b> {@code <version>} in {@code pom.xml} is the only place it
 * is written down. When Maven builds the app, the {@code build-info} goal of the Spring Boot Maven
 * plugin (configured in {@code pom.xml}) writes it to {@code META-INF/build-info.properties} inside
 * the jar. On start-up Spring Boot reads that file and offers it as a {@link BuildProperties} bean.
 * Nothing contacts the internet: the version is baked into the jar when the Pi builds it.
 *
 * <p><b>Where it is shown:</b> the admin footer ({@code admin/fragments.html :: footer}, only when
 * signed in) and the "About this install" box on the Settings page. Templates call it as a Spring
 * bean: {@code ${@appVersion.display()}}. It is deliberately <em>not</em> shown on the kiosk, which
 * anyone in the shop can see and has no use for it.
 *
 * <p><b>The "ready" log line:</b> when the app has finished starting, {@link #logReady()} writes
 * {@code Soarin Timesheet version 1.2.0 is ready} to the log. {@code scripts/update.sh} and
 * {@code scripts/rollback.sh} wait for exactly that line (via {@code docker compose logs app}) to
 * know the update worked. <b>If you change the wording, change {@code READY_MESSAGE} in
 * {@code scripts/update-common.sh} too</b> (CI checks both together).
 */
@Component("appVersion")
public class AppVersion {

    private static final Logger log = LoggerFactory.getLogger(AppVersion.class);

    /** Shown when the jar has no build-info, e.g. when started from an IDE without Maven. */
    static final String UNKNOWN = "development build";

    private final String version;

    /**
     * {@link ObjectProvider} instead of a plain {@code BuildProperties} parameter: the bean only
     * exists when {@code build-info.properties} is on the classpath. {@code getIfAvailable()}
     * returns null instead of failing to start when it's missing.
     */
    public AppVersion(ObjectProvider<BuildProperties> buildProperties) {
        BuildProperties build = buildProperties.getIfAvailable();
        String fromBuild = build == null ? null : build.getVersion();
        this.version = fromBuild == null || fromBuild.isBlank() ? UNKNOWN : fromBuild;
    }

    /** The bare version from pom.xml, e.g. {@code "1.2.0"}, or "development build". */
    public String version() {
        return version;
    }

    /**
     * The version as people see it: {@code "v1.2.0"} (matching the release tag and the CHANGELOG
     * heading), or "development build".
     */
    public String display() {
        return UNKNOWN.equals(version) ? UNKNOWN : "v" + version;
    }

    /**
     * Logs the "ready" line once the app is fully started and accepting requests.
     *
     * <p>{@link ApplicationReadyEvent} is published by Spring Boot after the database migrations
     * (Flyway) have run and the web server is listening - so if this line appears, the update
     * really worked.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void logReady() {
        log.info("Soarin Timesheet version {} is ready", version);
    }
}
