#!/usr/bin/env bash
# =====================================================================================
# import-students.sh - add or update students from a CSV file.
#
# This is a stop-gap until the admin area ("Add, Remove and Edit Students") exists.
#
# Usage:
#     scripts/import-students.sh roster.csv
#
# The admin area's "Import CSV" page (Students -> Import CSV) does the same job with friendlier
# error messages - prefer it. This script follows the same rules.
#
# CSV format - a header row and exactly these five columns, in this order
# (years_of_service and grade_level may be empty):
#
#     student_number,first_name,last_name,years_of_service,grade_level
#     123456,Ada,Lovelace,3,Senior
#     A-778,Grace,Hopper,1,
#
# (Before v2.0.0 the fourth column was graduation_year. Old four-column files are refused.)
#
# Rules:
#   * student_number is trimmed and upper-cased. A bad row stops the whole import -
#     nothing is half-imported.
#   * years_of_service is a whole number from 1 to 12 (1 = first season). grade_level is
#     Freshman, Sophomore, Junior or Senior (any capitalisation).
#   * New student: added as active. An empty years_of_service means 1.
#   * Existing student: name updated; years_of_service and grade_level updated only where
#     the cell has a value (an empty cell keeps what's saved). (Re)activated.
#     Nobody is ever deleted.
#   * An ID that belongs to a mentor stops the import (mentors aren't on the roster).
#
# FERPA: the CSV is a student record. Delete it after importing, and don't email it
# around. (*.csv files are git-ignored so it can't be committed by accident.)
# =====================================================================================
set -euo pipefail

if [ $# -ne 1 ] || [ ! -f "$1" ]; then
    echo "Usage: $0 <students.csv>" >&2
    exit 2
fi
csv="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"

cd "$(dirname "$0")/.."

container_csv=/tmp/students-import.csv

# Copy the CSV into the database container, and make sure it's removed again afterwards
# even if the import fails.
docker compose cp "$csv" "db:$container_csv"
cleanup() { docker compose exec -T db rm -f "$container_csv" || true; }
trap cleanup EXIT

# The SQL below runs in one transaction: load the CSV into a temporary table, then
# insert-or-update the real student table from it.
docker compose exec -T db sh -c 'psql -v ON_ERROR_STOP=1 -q -U "$POSTGRES_USER" -d "$POSTGRES_DB"' <<SQL
BEGIN;

CREATE TEMP TABLE student_import (
    student_number   text,
    first_name       text,
    last_name        text,
    years_of_service text,
    grade_level      text
) ON COMMIT DROP;

\copy student_import FROM '$container_csv' WITH (FORMAT csv, HEADER true)

-- Tidy the values once: trimmed/upper-cased ID, empty cells -> NULL. A years_of_service that
-- isn't a number makes ::integer fail, and an out-of-range number or unknown grade breaks the
-- student table's CHECK constraints - either way ON_ERROR_STOP aborts and nothing is saved.
CREATE TEMP TABLE student_clean ON COMMIT DROP AS
SELECT upper(btrim(student_number))                   AS student_number,
       btrim(first_name)                              AS first_name,
       btrim(last_name)                               AS last_name,
       NULLIF(btrim(years_of_service), '')::integer   AS years_of_service,
       NULLIF(upper(btrim(grade_level)), '')          AS grade_level
FROM student_import
WHERE btrim(coalesce(student_number, '')) <> '';

DO \$\$
BEGIN
    IF EXISTS (SELECT 1 FROM student_clean c JOIN student s USING (student_number) WHERE s.kind = 'MENTOR') THEN
        RAISE EXCEPTION 'The file contains an ID that belongs to a mentor. Mentors are managed on the Mentors page.';
    END IF;
END
\$\$;

-- Existing students: an empty cell keeps the saved value (coalesce).
UPDATE student s
SET first_name       = c.first_name,
    last_name        = c.last_name,
    years_of_service = coalesce(c.years_of_service, s.years_of_service),
    grade_level      = coalesce(c.grade_level, s.grade_level),
    active           = TRUE,
    -- Bump the optimistic-lock number (V3) so an admin page that loaded this student before the
    -- import can't save stale details over it.
    version          = version + 1,
    updated_at       = now()
FROM student_clean c
WHERE s.student_number = c.student_number;

-- New students: years of service defaults to 1 (their first season).
INSERT INTO student (student_number, first_name, last_name, years_of_service, grade_level)
SELECT c.student_number, c.first_name, c.last_name, coalesce(c.years_of_service, 1), c.grade_level
FROM student_clean c
WHERE NOT EXISTS (SELECT 1 FROM student s WHERE s.student_number = c.student_number);

SELECT count(*) AS students_in_file FROM student_import;

COMMIT;
SQL

echo "Import finished."
