package org.soarin.timesheet.account;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.stereotype.Component;

/**
 * Reacts to sign-in successes and failures.
 *
 * <p>Spring Security publishes an "event" every time someone signs in or fails to. Methods marked
 * {@code @EventListener} are called automatically for the event type in their parameter. We use
 * them to feed the lock-out counter ({@link LoginAttemptService}), remember the last sign-in time,
 * and write an audit line to the log.
 */
@Component
public class LoginEvents {

    private static final Logger log = LoggerFactory.getLogger(LoginEvents.class);

    private final LoginAttemptService attempts;
    private final AccountService accountService;

    public LoginEvents(LoginAttemptService attempts, AccountService accountService) {
        this.attempts = attempts;
        this.accountService = accountService;
    }

    @EventListener
    public void onSuccess(AuthenticationSuccessEvent event) {
        String username = event.getAuthentication().getName();
        attempts.recordSuccess(username);
        accountService.recordSuccessfulLogin(username);
        log.info("Admin '{}' signed in", username);
    }

    @EventListener
    public void onBadPassword(AuthenticationFailureBadCredentialsEvent event) {
        attempts.recordFailure(event.getAuthentication().getName());
        // Deliberately no username here: people sometimes type their password into the username box.
        log.warn("Failed admin sign-in attempt");
    }
}
