-- Kiosk name entry: someone without their badge can type their full name instead of their ID
-- ("Inputs: scanner of studentID barcode or enter ID/Name", key-features.md).
--
-- 1. An admin switch (Admin > Settings), ON by default as the team asked. Turning it off makes the
--    kiosk say "signing in by name is turned off" for anything that looks like a name.
ALTER TABLE shop_settings
    ADD COLUMN kiosk_name_entry BOOLEAN NOT NULL DEFAULT TRUE;

-- 2. Which sign-ins / sign-outs were done by typing a name rather than with the badge or ID.
--    Typing a name makes it easier to sign in a friend who isn't there, so the timesheet marks
--    these "by name" for admins. Existing entries were all badge/ID scans or admin edits: FALSE.
ALTER TABLE time_entry
    ADD COLUMN signed_in_by_name  BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN signed_out_by_name BOOLEAN NOT NULL DEFAULT FALSE;
