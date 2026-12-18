#!/usr/bin/env bash
# =====================================================================================
# rollback.sh - undo the last scripts/update.sh: go back to the version from before it.
#
# Usage (on the Pi, in the soarin-timesheet folder):
#     scripts/rollback.sh              # asks before changing anything
#     scripts/rollback.sh --dry-run    # only show what would happen; changes nothing
#     scripts/rollback.sh --yes        # don't ask (for automated tests)
#
# Step-by-step instructions for people: docs/UPDATING.md -> "Going back (rollback)".
#
# What it does:
#   1. Reads the last update from backups/update-history.tsv (written by update.sh): which
#      version it came from, and the backup taken just before it.
#   2. Works out whether that update changed the database (any new or changed files in
#      src/main/resources/db/migration between the two versions).
#   3. Makes a fresh backup of the data as it is now, just in case.
#   4. Switches the code back and builds the previous version (the current one keeps running
#      meanwhile).
#   5a. No database change: restarts the app on the previous version. No data is lost.
#   5b. Database change: the previous version can't read the updated database, so the
#       database is replaced with the backup from before the update (same steps as
#       scripts/restore.sh).
#       ANYTHING RECORDED SINCE THE UPDATE IS LOST (it's still in the fresh backup from step 3,
#       so it isn't gone for good, but the app won't show it).
#   6. Waits until the app is up again and prints the version.
#
# Only the most recent update can be undone this way, once. For anything else, see
# docs/UPDATING.md -> "Going back by hand".
# =====================================================================================
set -euo pipefail

# --help prints this and exits 0; a wrong command line prints it as an error (exit 2).
usage_text() {
    cat <<EOF
Usage: scripts/rollback.sh [--dry-run] [--yes]

  Undoes the last scripts/update.sh: goes back to the version from before it. If that update
  changed the database, this restores the backup taken just before it.
  --dry-run   only show what would happen; change nothing
  --yes       don't ask before changing anything (for automated tests)

Step-by-step instructions: docs/UPDATING.md (section "Going back").
EOF
}
usage() {
    usage_text >&2
    exit 2
}

cd "$(dirname "$0")/.."
# shellcheck source=scripts/update-common.sh
source scripts/update-common.sh

# Everything below is inside main(), which is only CALLED on the very last line. That matters:
# bash reads a script bit by bit while running it, and this script switches the code to another
# version with "git checkout" - which replaces this very file on disk. Wrapping the steps in a
# function makes bash read all of them first, so the swap can't change what runs.
main() {
    while [ $# -gt 0 ]; do
        case "$1" in
            --dry-run) DRY_RUN=true ;;
            --yes) ASSUME_YES=true ;;
            -h|--help) usage_text; exit 0 ;;
            *) usage ;;
        esac
        shift
    done

    [ "$DRY_RUN" = true ] && echo "DRY RUN: nothing will be changed. Steps that would change something are only listed."

    # ---- 1. what was the last update? --------------------------------------------------------
    step "Step 1 of 5: Finding the last update"
    require_tools

    if [ ! -s "$HISTORY_FILE" ]; then
        fail "No update made with scripts/update.sh is recorded on this Pi ($HISTORY_FILE)." \
             "See docs/UPDATING.md -> 'Going back by hand'."
    fi
    # The last line, split on tabs into its fields (see HISTORY_FILE in update-common.sh).
    IFS=$'\t' read -r kind _when from_commit from_desc to_tag pre_update_backup < <(tail -n 1 "$HISTORY_FILE")

    if [ "$kind" = "rollback" ]; then
        fail "The last update ($to_tag) has already been rolled back; this Pi is on $from_desc again." \
             "rollback.sh only undoes one update. See docs/UPDATING.md -> 'Going back by hand'."
    fi
    if [ "$kind" = "reset" ]; then
        # Written by scripts/staging-rehearse.sh (staging Pi only) when it replaced all data.
        fail "The last change on this Pi was a staging rehearsal reset (scripts/staging-rehearse.sh), not an update." \
             "There's no update to undo. See docs/RELEASING.md -> 'Test it on staging'."
    fi
    if [ "$kind" != "update" ]; then
        fail "Can't read the last line of $HISTORY_FILE." "See docs/UPDATING.md -> 'Going back by hand'."
    fi

    current_commit="$(git rev-parse HEAD)"
    if [ "$current_commit" != "$(git rev-parse --quiet --verify "$to_tag^{commit}" || true)" ]; then
        fail "The last recorded update installed $to_tag, but this Pi is now on $(describe_commit HEAD)." \
             "Someone changed it by hand since, so going back automatically isn't safe." \
             "See docs/UPDATING.md -> 'Going back by hand'."
    fi
    git cat-file -e "$from_commit^{commit}" 2>/dev/null \
        || fail "The previous version ($from_desc) is no longer in this folder's history." \
                "See docs/UPDATING.md -> 'Going back by hand'."
    require_unchanged_files

    info "Last update: $from_desc -> $to_tag"
    info "Going back to: $from_desc"

    # ---- 2. did it change the database? ------------------------------------------------------
    db_changes="$(migration_changes "$from_commit" "$current_commit")"
    if [ -n "$db_changes" ]; then
        if [ "$DRY_RUN" != true ] && [ ! -f "$pre_update_backup" ]; then
            fail "$to_tag changed the database, so going back needs the backup from before the update," \
                 "but that file is missing: $pre_update_backup" \
                 "Nothing was changed. See docs/UPDATING.md -> 'Going back by hand'."
        fi
        cat <<EOF

    *****************************************************************************
    $to_tag CHANGED THE DATABASE. Going back means REPLACING ALL DATA with the
    backup taken just before the update:
        $pre_update_backup
    Anything recorded since then (sign-ins, edits, new students) will no longer
    show in the app. A copy of today's data is saved first, just in case.
    *****************************************************************************
EOF
        confirm "Go back to $from_desc and restore the pre-update backup?" "restore"
    else
        info "$to_tag did not change the database, so no data is lost by going back."
        confirm "Go back from $to_tag to $from_desc?" "yes"
    fi

    # ---- 3. safety backup --------------------------------------------------------------------
    step "Step 2 of 5: Saving a copy of the data as it is now (just in case)"
    run scripts/backup.sh \
        || fail "The backup did not work, so nothing was changed." "Is the app running? Check with: docker compose ps"

    # ---- 4. switch code back and build --------------------------------------------------------
    step "Step 3 of 5: Building $from_desc (this can take 15 minutes on a Pi; $to_tag keeps running)"
    run git checkout --quiet --detach "$from_commit"
    if ! run docker compose build app; then
        git checkout --quiet --detach "$current_commit"
        fail "Building $from_desc failed." \
             "The code was switched back; $to_tag is still running and nothing else was changed."
    fi

    # ---- 5. restart (and restore if needed) ---------------------------------------------------
    if [ -n "$db_changes" ]; then
        step "Step 4 of 5: Restoring the database from before the update and starting $from_desc"
        # restore_backup (update-common.sh) stops the app, restores the backup in one transaction,
        # then "docker compose up -d", which starts a container from the image we just built.
        restore_backup "$pre_update_backup" \
            || fail "Restoring the backup failed." \
                    "Tell the team straight away, and don't run any more scripts." \
                    "The backup file is $pre_update_backup."
    else
        step "Step 4 of 5: Starting $from_desc"
        run docker compose up -d || fail "Docker could not start $from_desc." "Tell the team."
    fi

    record_history rollback "$from_commit" "$from_desc" "$to_tag" "$pre_update_backup"

    # ---- 6. wait and report ------------------------------------------------------------------
    step "Step 5 of 5: Waiting for $from_desc to start"
    # Versions from v1.0.0 on log the READY_MESSAGE with their version; anything older only logs
    # Spring Boot's "Started ..." line, so wait for that instead.
    old_version=""
    if git cat-file -e "$from_commit:src/main/java/org/soarin/timesheet/config/AppVersion.java" 2>/dev/null; then
        old_version="$(pom_version_at "$from_commit")"
    fi
    if [ "$DRY_RUN" = true ]; then
        info "[dry run] would wait for the app to start (version ${old_version:-from before v1.0.0})"
        printf '\nDry run finished. Nothing was changed.\n'
        exit 0
    fi
    if ! wait_until_ready "$old_version"; then
        fail "$from_desc did not start properly within $(timeout_text)." \
             "Tell the team. To see what went wrong: docker compose logs --tail 100 app" \
             "(read it before sending it to anyone - see docs/UPDATING.md)."
    fi

    printf '\nRollback finished. This Pi is back on %s.\n' "$from_desc"
    [ -n "$old_version" ] && printf 'The app reports version v%s.\n' "$(running_version)"
    printf 'Please sign in to the admin pages and check everything looks right.\n'
}

main "$@"
exit $?
