package org.soarin.timesheet.account;

/**
 * A rule about accounts was broken (bad username, weak password, "you can't deactivate the last
 * admin", ...). The message is written for the person using the admin page, so controllers show
 * it as-is. It never contains a password.
 */
public class AccountException extends RuntimeException {

    public AccountException(String message) {
        super(message);
    }
}
