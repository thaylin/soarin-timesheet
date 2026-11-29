package org.soarin.timesheet.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.soarin.timesheet.support.TestcontainersConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/**
 * The app behind the HTTPS proxy ({@code proxy/Caddyfile}): Caddy talks to the app over plain
 * HTTP and adds {@code X-Forwarded-Proto: https}. With {@code server.forward-headers-strategy:
 * native} Tomcat believes that header (from private addresses such as the proxy - and this test,
 * which connects from 127.0.0.1), so the app's redirects stay on https:// and the session cookie
 * is marked {@code Secure}.
 * <p>
 * This starts a <b>real Tomcat</b> on a random port (unlike the other tests, which use MockMvc),
 * because the header handling happens inside Tomcat itself (its RemoteIpValve), which MockMvc
 * skips.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "soarin.scheduling.enabled=false")
@Import(TestcontainersConfiguration.class)
class ProxyHeadersTest {

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    private HttpResponse<Void> getAdmin(boolean viaHttpsProxy) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/admin"));
        if (viaHttpsProxy) {
            request.header("X-Forwarded-Proto", "https").header("X-Forwarded-For", "192.168.1.23");
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.discarding());
    }

    @Test
    void behindTheHttpsProxyRedirectsStayOnHttpsAndTheCookieIsSecure() throws Exception {
        HttpResponse<Void> response = getAdmin(true);

        assertThat(response.statusCode()).isEqualTo(302);
        // https, and the default HTTPS port (443) rather than the app's own port.
        assertThat(response.headers().firstValue("Location")).hasValue("https://localhost/admin/login");
        // The visit was remembered in a session (to return here after signing in); its cookie
        // must only ever be sent over HTTPS.
        assertThat(response.headers().allValues("Set-Cookie"))
                .anySatisfy(cookie -> assertThat(cookie).startsWith("JSESSIONID=").contains("; Secure"));
        // No HSTS: the kiosk deliberately stays on plain HTTP (see SecurityConfig).
        assertThat(response.headers().firstValue("Strict-Transport-Security")).isEmpty();
    }

    @Test
    void withoutTheProxyNothingChanges() throws Exception {
        HttpResponse<Void> response = getAdmin(false);

        assertThat(response.statusCode()).isEqualTo(302);
        assertThat(response.headers().firstValue("Location")).hasValue("http://localhost:" + port + "/admin/login");
        assertThat(response.headers().allValues("Set-Cookie"))
                .allSatisfy(cookie -> assertThat(cookie).doesNotContain("Secure"));
    }
}
