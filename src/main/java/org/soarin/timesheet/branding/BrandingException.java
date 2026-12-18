package org.soarin.timesheet.branding;

/**
 * A team name, number, colour or logo was refused. The message is written for the admin and is
 * shown on the Settings page as-is.
 */
public class BrandingException extends RuntimeException {

    public BrandingException(String message) {
        super(message);
    }
}
