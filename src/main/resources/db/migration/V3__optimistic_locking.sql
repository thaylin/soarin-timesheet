-- =====================================================================================
-- V3__optimistic_locking.sql - stop stale saves from undoing newer changes.
--
-- Why: Hibernate writes every column when it saves an entity. Example: admin A loads
-- their account to change their password; a moment later admin B deactivates that
-- account. When A's change is saved, it writes back the "active = true" it loaded earlier
-- - silently undoing B's deactivation. The same can happen to a student (one admin edits
-- the name while another deactivates them, or a CSV import runs at the same time).
--
-- With a version counter (mapped with @Version in AdminAccount and Student), every UPDATE
-- says "... WHERE id = ? AND version = <the version I loaded>" and adds 1. A stale save
-- matches no row, so Hibernate raises an error instead of overwriting newer data and the
-- admin is asked to try again. time_entry has had the same protection since V1.
-- =====================================================================================

ALTER TABLE admin_account
    ADD COLUMN version INTEGER NOT NULL DEFAULT 0;

ALTER TABLE student
    ADD COLUMN version INTEGER NOT NULL DEFAULT 0;
