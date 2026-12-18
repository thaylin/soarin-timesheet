package org.soarin.timesheet.admin;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * {@code GET /admin/keep-alive}: tells the server "this person is still working", so their
 * sign-in doesn't time out while they type into a long form without clicking any links.
 *
 * <p>Called by {@code static/admin/admin-idle.js} at most once a minute, and only while there is
 * mouse or keyboard activity on the page (see {@link AdminIdleTimeout} for the whole idle
 * sign-out design, GitHub issue #39). Simply reaching this method is enough: every request that
 * uses the session resets the server's idle clock, so there is nothing to do but answer.
 *
 * <p>Any signed-in account (admin or mentor) may call it - see {@code SecurityConfig}. Someone who
 * isn't signed in is redirected to the login page like for any other admin URL, so it can't be
 * used to keep anything alive without a sign-in.
 *
 * <p>({@code @Controller} makes this a Spring web controller; {@code @GetMapping} maps the URL.)
 */
@Controller
public class AdminKeepAliveController {

    /** "204 No Content": success, with an empty body - the script only looks at the status. */
    @GetMapping("/admin/keep-alive")
    public ResponseEntity<Void> keepAlive() {
        return ResponseEntity.noContent().build();
    }
}
