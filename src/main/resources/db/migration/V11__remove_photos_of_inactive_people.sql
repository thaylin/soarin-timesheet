-- From now on, deactivating a student or mentor (they've left the team) also deletes their
-- profile picture (PhotoService listens for PersonDeactivatedEvent). This applies the same rule
-- once to people who were ALREADY inactive before this change, so no photos of people who have
-- left are kept. Their time history is untouched.
DELETE FROM student_photo
WHERE student_id IN (SELECT id FROM student WHERE NOT active);
