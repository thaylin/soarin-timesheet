package org.soarin.timesheet.season;

/** A season setting was invalid, or a report needs a season that isn't set. Shown to the admin. */
public class SeasonException extends RuntimeException {

    public SeasonException(String message) {
        super(message);
    }
}
