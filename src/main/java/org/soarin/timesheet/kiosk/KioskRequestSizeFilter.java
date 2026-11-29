package org.soarin.timesheet.kiosk;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

/**
 * Refuses oversized requests to the kiosk API before they're read into memory.
 *
 * <p>Why: a real scan is a few dozen bytes ({@code {"studentId":"123456"}}). Without a limit,
 * anyone on the network could send one enormous request and make the app read it all into memory
 * - on a 1 GB Pi with a capped Java heap, that can crash the app and take the kiosk down. Admin
 * forms and uploads already have limits (Tomcat's form limit, {@code spring.servlet.multipart});
 * the kiosk's JSON body didn't.
 *
 * <p>Two checks: a declared {@code Content-Length} over {@value #MAX_BYTES} bytes is refused straight
 * away (413), and the body is wrapped so reading stops with an error after {@value #MAX_BYTES} bytes
 * even if the size wasn't declared (chunked upload) - that ends as the usual "Please scan again".
 */
@Component
public class KioskRequestSizeFilter extends OncePerRequestFilter {

    /** Plenty for an ID or a full name (210 characters) in JSON, even with multi-byte letters. */
    static final int MAX_BYTES = 2_048;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !UrlPathHelper.defaultInstance.getPathWithinApplication(request).startsWith("/api/kiosk/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getContentLengthLong() > MAX_BYTES) {
            response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("{\"status\":\"ERROR\",\"message\":\"Please scan again.\"}");
            return;
        }
        chain.doFilter(new LimitedRequest(request), response);
    }

    /** Hands out the body, but fails once more than {@link #MAX_BYTES} have been read. */
    private static final class LimitedRequest extends HttpServletRequestWrapper {

        private ServletInputStream limited;

        LimitedRequest(HttpServletRequest request) {
            super(request);
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (limited == null) {
                ServletInputStream original = super.getInputStream();
                limited = new ServletInputStream() {
                    private int count;

                    @Override
                    public int read() throws IOException {
                        int b = original.read();
                        if (b != -1 && ++count > MAX_BYTES) {
                            throw new IOException("Kiosk request body too large");
                        }
                        return b;
                    }

                    @Override
                    public boolean isFinished() {
                        return original.isFinished();
                    }

                    @Override
                    public boolean isReady() {
                        return original.isReady();
                    }

                    @Override
                    public void setReadListener(ReadListener listener) {
                        original.setReadListener(listener);
                    }
                };
            }
            return limited;
        }
    }
}
