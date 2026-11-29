-- =====================================================================================
-- V8__profile_photos.sql - optional profile pictures (admin area only, never the kiosk).
--
-- One small photo per person (student or mentor). The app shrinks every upload to at most
-- 400 px and re-saves it as JPEG before storing it (that also strips hidden metadata such
-- as GPS location), so each photo is only a few tens of kilobytes.
--
-- Why in the database instead of files on disk? So the nightly pg_dump backup and
-- scripts/restore.sh cover photos automatically - nothing extra to back up or forget.
-- =====================================================================================

CREATE TABLE student_photo (
    -- One photo per person. CASCADE is moot in practice (people are never deleted).
    student_id    BIGINT       PRIMARY KEY REFERENCES student (id) ON DELETE CASCADE,
    content       BYTEA        NOT NULL,
    content_type  VARCHAR(30)  NOT NULL DEFAULT 'image/jpeg',
    width         INTEGER      NOT NULL,
    height        INTEGER      NOT NULL,
    uploaded_by   VARCHAR(50)  NOT NULL,
    uploaded_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
