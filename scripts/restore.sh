#!/usr/bin/env bash
# =====================================================================================
# restore.sh - replace the timesheet database with a backup made by backup.sh.
#
# Usage:
#     scripts/restore.sh backups/soarin-20261115-020000.dump
#     scripts/restore.sh --yes backups/soarin-20261115-020000.dump   # skip the prompt
#
# !!! THIS OVERWRITES ALL CURRENT DATA with the contents of the backup. Anything recorded
# !!! since that backup was made is lost. Consider running scripts/backup.sh first.
#
# What it does:
#   1. Makes sure the database container is running.
#   2. Stops the app container so nobody scans while the restore runs.
#   3. Removes the app's tables and loads the backup inside the database container, in a single
#      transaction (if anything goes wrong, the database is left exactly as it was). Removing
#      first matters when the backup is from an older version with fewer tables.
#   4. Starts the app again (the version currently built). On start-up the app runs any newer Flyway migrations, so
#      restoring an older backup into a newer version of the app is fine.
# =====================================================================================
set -euo pipefail

assume_yes=false
if [ "${1:-}" = "--yes" ]; then
    assume_yes=true
    shift
fi

if [ $# -ne 1 ]; then
    echo "Usage: $0 [--yes] <backup-file.dump>" >&2
    exit 2
fi

# Resolve the backup path before changing directory.
backup="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
if [ ! -f "$backup" ]; then
    echo "Backup file not found: $1" >&2
    exit 1
fi

cd "$(dirname "$0")/.."

if [ "$assume_yes" != true ]; then
    echo "This will REPLACE ALL timesheet data with: $backup"
    read -r -p "Type 'restore' to continue: " answer
    if [ "$answer" != "restore" ]; then
        echo "Cancelled."
        exit 1
    fi
fi

# The restore itself is restore_backup in update-common.sh (shared with scripts/rollback.sh, so
# there is only one copy of these careful steps): stop the app, wipe the app's tables and load
# the backup in ONE transaction (if anything fails, the database is left exactly as it was), then
# start the app with "docker compose up -d" (if the app was rebuilt since its container was
# made, that starts the rebuilt version).
# shellcheck source=scripts/update-common.sh
source scripts/update-common.sh
echo "Restoring (the app is stopped meanwhile) ..."
restore_backup "$backup"
echo "Restore complete."
