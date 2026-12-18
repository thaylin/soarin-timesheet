-- =====================================================================================
-- V13__retired_usernames.sql - remember the usernames of DELETED admin-area accounts.
--
-- (Reminder: never edit a migration once released - add a new V__ file for changes.)
--
-- Why this table exists (issue #37, "Accounts: Delete, in addition to Deactivate"):
-- History rows don't point at admin_account with a foreign key. They store the admin's
-- USERNAME as plain text instead:
--     time_entry_audit.admin_username   (who changed a student's hours)
--     student_form.recorded_by          (who ticked a form as turned in)
-- So deleting an account never breaks or removes history - but it creates a different
-- risk: if someone later created a NEW account with the same username, every old history
-- row would silently look like the new person did it.
--
-- Deleting an account therefore "retires" its username here, and AccountService refuses
-- to create an account whose username is retired. This keeps every history reference
-- pointing at exactly one person, forever. It also remembers the display name, so there
-- is still a human-readable answer to "who was 'jsmith'?" after the account is gone.
--
-- Rows are never updated or deleted by the app.
-- =====================================================================================

CREATE TABLE retired_username (
    -- Same format as admin_account.username (already lower-case).
    username       VARCHAR(50)  PRIMARY KEY,
    -- The deleted account's display name at the time it was deleted, e.g. "Coach Smith".
    display_name   VARCHAR(100) NOT NULL,
    -- ADMIN or MENTOR, at the time it was deleted.
    role           VARCHAR(20)  NOT NULL,
    -- Who deleted it (their username - text, for the same reasons as above) and when.
    deleted_by     VARCHAR(50)  NOT NULL,
    deleted_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
