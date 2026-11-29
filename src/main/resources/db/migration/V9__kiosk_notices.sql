-- Kiosk notices ("When they sign in: display a notice per student", key-features.md).
--
-- An admin can leave a short message for one person (student or mentor - both live in the
-- "student" table, see V7). The kiosk shows it when that person SIGNS IN (not on sign-out or
-- a repeat scan). At most one notice per person, so student_id is the primary key.
--
-- FERPA: the kiosk screen is visible to everyone nearby, so the admin page warns that notices
-- are for reminders ("Bring your safety glasses"), never grades, health or discipline.
--
--   show_once   TRUE  = deleted automatically right after it has been shown once
--               FALSE = shown at every sign-in until an admin removes it (or show_until passes)
--   show_until  last shop day (New York date) it is shown; NULL = no end date.
--               Expired notices are deleted the next time that person signs in.
--   version     optimistic lock: the kiosk only deletes a show-once notice if nobody has
--               changed it since it was read (so an admin's new notice is never lost).

CREATE TABLE student_notice (
    student_id BIGINT       PRIMARY KEY REFERENCES student (id) ON DELETE CASCADE,
    message    VARCHAR(200) NOT NULL CHECK (length(btrim(message)) > 0),
    show_once  BOOLEAN      NOT NULL DEFAULT FALSE,
    show_until DATE,
    set_by     VARCHAR(50)  NOT NULL,
    set_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version    INTEGER      NOT NULL DEFAULT 0
);
