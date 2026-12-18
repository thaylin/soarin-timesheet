-- =====================================================================================
-- V12__team_branding.sql - the team's name, FIRST team number, banner colours and logo
-- (Admin -> Settings -> Team and banner; issues #35, #44, #45).
--
-- So the app isn't hard-wired to one team: the kiosk heading, the admin top bar and the
-- browser tab titles are all built from these settings.
--
--   shop_settings.team_name          e.g. "Soarin" - always DISPLAYED in capitals ("SOARIN").
--                                    Stored as typed so nothing is lost if that rule changes.
--   shop_settings.team_number        the FIRST Robotics team number, optional (NULL = not shown)
--   shop_settings.banner_background  banner colours, as "#rrggbb" (lower case). The app only
--   shop_settings.banner_text        ever writes validated colour codes; the CHECKs below are a
--   shop_settings.accent_colour      second line of defence, because these values end up in a
--                                    stylesheet served to every page, including the public kiosk.
--   team_logo                        the optional logo (ONE row), a small PNG made by the app
--
-- The defaults are exactly what the app looked like before this migration, so upgrading a
-- Pi changes nothing until an admin edits the settings.
-- =====================================================================================

ALTER TABLE shop_settings
    ADD COLUMN team_name         VARCHAR(30) NOT NULL DEFAULT 'Soarin',
    ADD COLUMN team_number       INTEGER,
    ADD COLUMN banner_background VARCHAR(7)  NOT NULL DEFAULT '#17202b',
    ADD COLUMN banner_text       VARCHAR(7)  NOT NULL DEFAULT '#ffffff',
    ADD COLUMN accent_colour     VARCHAR(7)  NOT NULL DEFAULT '#1f5fae',
    ADD CONSTRAINT ck_shop_settings_team_name CHECK (length(btrim(team_name)) > 0),
    -- FIRST team numbers are positive; 5 digits leaves plenty of room.
    ADD CONSTRAINT ck_shop_settings_team_number CHECK (team_number IS NULL OR team_number BETWEEN 1 AND 99999),
    -- "~" is PostgreSQL's regular-expression match: exactly "#" and six lower-case hex digits.
    ADD CONSTRAINT ck_shop_settings_banner_colours CHECK (
        banner_background ~ '^#[0-9a-f]{6}$'
        AND banner_text ~ '^#[0-9a-f]{6}$'
        AND accent_colour ~ '^#[0-9a-f]{6}$');

CREATE TABLE team_logo (
    -- Always exactly one logo at most: the row has id 1 (like shop_settings).
    id           SMALLINT     PRIMARY KEY DEFAULT 1,
    -- A PNG of at most 80x80 px made by the app (shown at 40x40, so it's sharp on high-resolution
    -- screens). Transparency is kept; all hidden metadata is removed. A few kilobytes.
    -- In the database (not a file) so the nightly backup includes it, like profile photos (V8).
    content      BYTEA        NOT NULL,
    width        INTEGER      NOT NULL,
    height       INTEGER      NOT NULL,
    uploaded_by  VARCHAR(50)  NOT NULL,
    uploaded_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT ck_team_logo_single_row CHECK (id = 1)
);
