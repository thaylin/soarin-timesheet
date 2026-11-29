package org.soarin.timesheet.photos;

/** A photo couldn't be accepted (not an image, too big, ...). The message is shown to the admin. */
public class PhotoException extends RuntimeException {

    public PhotoException(String message) {
        super(message);
    }
}
