-- =====================================================================================
-- V7__mentor_time.sql - mentors can scan in at the kiosk too ("Mentor time").
--
-- DESIGN NOTE (read this before adding "mentor" tables):
-- Mentors who scan in are stored in the existing `student` table with kind = 'MENTOR'.
-- That way they get everything students already have, with no duplicated code: the kiosk
-- toggle, midnight auto sign-out, the review queue, timesheets, audited corrections and
-- the individual CSV. Student-only features (students list, groups/requirements, the
-- forms grid, team time, daily attendance, roster) filter to kind = 'STUDENT'.
-- The table name `student` simply predates mentor time; think of it as "people who scan in".
--
-- Mentor badge rows are separate from mentor *logins* (admin_account with role MENTOR).
-- Existing rows are all students.
-- =====================================================================================

ALTER TABLE student
    ADD COLUMN kind VARCHAR(10) NOT NULL DEFAULT 'STUDENT';

ALTER TABLE student
    ADD CONSTRAINT ck_student_kind CHECK (kind IN ('STUDENT', 'MENTOR'));

CREATE INDEX ix_student_kind_active ON student (kind, active);
