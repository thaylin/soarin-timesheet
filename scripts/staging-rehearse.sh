#!/usr/bin/env bash
# =====================================================================================
# staging-rehearse.sh - STAGING PI ONLY: rehearse a release update exactly as the live Pi
# will do it, starting from the previous release's code AND data.
#
# Usage (on the staging Pi, in the soarin-timesheet folder, normally while it's on "main"):
#     scripts/staging-rehearse.sh v1.1.0 v1.2.0             # from v1.1.0 to v1.2.0
#     SOARIN_UPDATE_REMOTE=. scripts/staging-rehearse.sh v1.1.0 v1.2.0
#                                                          # v1.2.0 is a temporary local tag
#     scripts/staging-rehearse.sh --data backups/x.dump v1.1.0 v1.2.0   # start from that data
#     scripts/staging-rehearse.sh c2a7de6 v1.0.0           # first release: from a plain commit
#     scripts/staging-rehearse.sh --yes ...                 # don't ask (for automated tests)
#
# The owner's checklist: docs/RELEASING.md -> "Test it on staging".
#
# WHY THIS EXISTS: staging follows "main", so its database already has every newer migration.
# Just checking out the previous release there would run OLD code on a NEWER database, and the
# release's own migrations would never run as an update. The live Pi's database, however, is
# exactly at the previous release. So this script puts BOTH the code and the data back to the
# previous release first, and then updates the way the live Pi will.
#
# What it does:
#   1. Checks, and decides which data to start from (it says which):
#        a. --data FILE, if given;
#        b. otherwise backups/release-<from>.dump, saved by the last rehearsal of <from>;
#        c. otherwise an empty database with the demo profile's 3 made-up students (e.g. for
#           the very first release, when no release dump exists yet).
#      NEVER copy live data to staging: it's student records, the owner has no access to the
#      live Pi, and backups must not be sent around (docs/UPDATING.md -> Privacy).
#   2. Saves staging's current data as backups/before-rehearsal-<date>-<time>.dump.
#   3. Switches the code to <from> and builds it.
#   4. REPLACES ALL DATA with the data from step 1 and starts <from> on it.
#   5. Updates to <to> with <from>'s own scripts/update.sh, like the live Pi will. If <from> is
#      older than update.sh (the first release), it does docs/UPDATING.md section 3 instead:
#      switch to <to> by hand, then run <to>'s update.sh.
#   6. Saves the updated data as backups/release-<to>.dump, ready for rehearsing the next
#      release from <to>.
#
# Afterwards (it prints this): click through, try scripts/rollback.sh, then put staging back on
# main. All files are under backups/ and stay on the Pi.
# =====================================================================================
set -euo pipefail

# --help prints this and exits 0; a wrong command line prints it as an error (exit 2).
usage_text() {
    cat <<EOF
Usage: scripts/staging-rehearse.sh [--yes] [--data FILE] <from: previous release or commit> <to: new release>

  STAGING PI ONLY. Replaces ALL data on this Pi with the previous release's data (or demo data),
  switches to <from>, then updates to <to> the way the live Pi will.
  --data FILE   start from this backup instead of backups/release-<from>.dump
  --yes         don't ask before changing anything (for automated tests)

Instructions: docs/RELEASING.md (section "Test it on staging").
EOF
}
usage() {
    usage_text >&2
    exit 2
}

cd "$(dirname "$0")/.."
# shellcheck source=scripts/update-common.sh
source scripts/update-common.sh

# Everything below is inside main(), which is only CALLED on the very last line: this script
# switches the code to another version with "git checkout", which replaces (or, for older
# versions, removes) this very file. Wrapping the steps in a function makes bash read all of them
# first. (Same reason as in update.sh.)
main() {
    local from="" to="" data_file=""
    while [ $# -gt 0 ]; do
        case "$1" in
            --yes) ASSUME_YES=true ;;
            --data) [ $# -ge 2 ] || usage; data_file="$2"; shift ;;
            -h|--help) usage_text; exit 0 ;;
            -*) echo "Unknown option: $1" >&2; usage ;;
            *)
                if [ -z "$from" ]; then from="$1"
                elif [ -z "$to" ]; then to="$1"
                else usage
                fi ;;
        esac
        shift
    done
    [ -n "$from" ] && [ -n "$to" ] || usage
    case "$to" in v*) ;; *) to="v$to" ;; esac
    printf '%s' "$to" | grep -Eq '^v[0-9]+\.[0-9]+\.[0-9]+$' \
        || fail "'$to' is not a release number (like v1.2.0)."

    # ---- 1. checks and which data ------------------------------------------------------------
    step "Step 1 of 6: Checking, and choosing the data to start from"
    require_tools
    require_unchanged_files

    # <from> is a release tag (v1.1.0) - download it like update.sh does - or, for the first
    # release, the plain commit the live Pi was installed from (e.g. c2a7de6).
    if printf '%s' "$from" | grep -Eq '^v[0-9]+\.[0-9]+\.[0-9]+$'; then
        fetch_tag "$from" || fail_fetch "$from"
    fi
    local from_commit
    from_commit="$(git rev-parse --quiet --verify "$from^{commit}")" \
        || fail "'$from' is not a release or commit in this folder." "Try: git fetch origin   (then run this again)"
    # <to> must exist here too: update.sh downloads it itself, but section-3 rehearsals switch
    # to it by hand first.
    fetch_tag "$to" || fail_fetch "$to"

    local data_desc data_kind
    # Release dumps are worth protecting (e.g. "chmod 600", owned by root, as docs/RELEASING.md
    # suggests), so check we can actually READ the chosen one before changing anything.
    if [ -z "$data_file" ] && [ -e "$BACKUP_DIR/release-$from.dump" ] && [ ! -r "$BACKUP_DIR/release-$from.dump" ]; then
        fail "$BACKUP_DIR/release-$from.dump exists but you can't read it (it's protected, e.g. owned by root)." \
             "Nothing was changed. Run this script with sudo, or give yourself a readable copy:" \
             "  sudo cp $BACKUP_DIR/release-$from.dump /tmp/release-$from.dump && sudo chown \"\$USER\" /tmp/release-$from.dump" \
             "  scripts/staging-rehearse.sh --data /tmp/release-$from.dump $from $to   (delete the copy afterwards)"
    fi
    if [ -n "$data_file" ]; then
        [ -r "$data_file" ] || fail "Can't read the data file '$data_file'." "Nothing was changed."
        [ -s "$data_file" ] || fail "The data file '$data_file' doesn't exist (or is empty)."
        data_kind=dump; data_desc="$data_file (given with --data)"
    elif [ -s "$BACKUP_DIR/release-$from.dump" ]; then
        data_file="$BACKUP_DIR/release-$from.dump"
        data_kind=dump; data_desc="$data_file (saved by the last rehearsal of $from)"
    else
        data_kind=demo
        data_desc="an empty database with the demo profile's made-up students (no $BACKUP_DIR/release-$from.dump yet)"
    fi
    info "Rehearsing: $from -> $to"
    info "Starting data: $data_desc"

    cat <<EOF

    *****************************************************************************
    STAGING PI ONLY. This REPLACES ALL DATA on this Pi with the data above.
    Today's data is saved first as $BACKUP_DIR/before-rehearsal-<date>-<time>.dump
    NEVER run this on the live Pi.
    *****************************************************************************
EOF
    confirm "Is this the staging Pi, and should all its data be replaced?" "staging"

    # ---- 2. save staging's data ----------------------------------------------------------------
    step "Step 2 of 6: Saving this Pi's current data"
    scripts/backup.sh || fail "The backup did not work, so nothing was changed." "Is the app running? Check with: docker compose ps"
    local newest saved
    newest="$(latest_backup)"
    # Renamed out of backup.sh's rotation (it only deletes soarin-*.dump), like update.sh does.
    saved="$BACKUP_DIR/before-rehearsal-$(basename "$newest" .dump | sed 's/^soarin-//').dump"
    mv "$newest" "$saved"
    info "Saved: $saved"

    # ---- 3. switch to <from> and build ---------------------------------------------------------
    local from_desc
    from_desc="$(describe_commit "$from_commit")"
    step "Step 3 of 6: Switching to $from_desc and building it (can take 15 minutes)"
    git checkout --quiet --detach "$from_commit"
    docker compose build app || fail "Building $from_desc failed." "This Pi's data is unchanged; see $saved."

    # ---- 4. put <from>'s data in place and start it -------------------------------------------
    step "Step 4 of 6: Replacing all data and starting $from_desc"
    # Remove the old app container first, so its log (with an earlier "is ready" line) can't make
    # the wait below finish before the new one has really started.
    docker compose rm -sf app
    if [ "$data_kind" = dump ]; then
        restore_backup "$data_file" || fail "Restoring $data_file failed." "This Pi's earlier data is in $saved."
    else
        # Empty the database (same SQL a restore uses, run just as quietly - QUIET_PSQL_ENV in
        # update-common.sh, issue #69), then start with the demo profile, which
        # adds 3 made-up students to an empty roster. Flyway creates every table of <from>.
        # SPRING_PROFILES_ACTIVE set here only for this one start: docker compose prefers it over
        # .env, and update.sh's own restart later goes back to .env's setting.
        # The braces group the three steps so that ANY of them failing ends up in "fail" (a plain
        # "a && b || fail" would be ambiguous, and shellcheck rightly warns about it).
        # shellcheck disable=SC2016
        if ! { docker compose up -d --wait db \
                && printf '%s\n' "$WIPE_SCHEMA_SQL" | docker compose exec -T -e "$QUIET_PSQL_ENV" db sh -c \
                    'psql -X -q -o /dev/null -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
                && SPRING_PROFILES_ACTIVE=demo docker compose up -d; }; then
            fail "Emptying the database or starting $from_desc failed." "This Pi's earlier data is in $saved."
        fi
    fi
    # A history line, so update.sh/rollback.sh don't mistake earlier rehearsals for this one.
    record_history reset "$from_commit" "$from_desc" "-" "$data_desc"

    # Versions from v1.0.0 on log a versioned "ready" line; older ones only Spring Boot's own.
    local from_version=""
    if git cat-file -e "$from_commit:src/main/java/org/soarin/timesheet/config/AppVersion.java" 2>/dev/null; then
        from_version="$(pom_version_at "$from_commit")"
    fi
    wait_until_ready "$from_version" \
        || fail "$from_desc did not start on the starting data." "See: docker compose logs --tail 100 app"

    # ---- 5. the update itself ------------------------------------------------------------------
    local yes=()
    [ "$ASSUME_YES" = true ] && yes=(--yes)
    if git cat-file -e "$from_commit:scripts/update.sh" 2>/dev/null; then
        step "Step 5 of 6: Updating to $to with $from_desc's own scripts/update.sh (as the live Pi will)"
        # The update.sh on disk is now <from>'s - exactly the one the live Pi has.
        scripts/update.sh "${yes[@]}" "$to" \
            || fail "The update from $from_desc to $to FAILED. That's what rehearsing is for: don't release it yet." \
                    "Try going back with scripts/rollback.sh, and see: docker compose logs --tail 100 app"
    else
        step "Step 5 of 6: First update ($from_desc has no update.sh): following docs/UPDATING.md section 3"
        git checkout --quiet --detach "$to"
        scripts/update.sh "${yes[@]}" "$to" \
            || fail "The first update to $to FAILED. That's what rehearsing is for: don't release it yet." \
                    "Try going back with scripts/rollback.sh, and see: docker compose logs --tail 100 app"
    fi

    # ---- 6. keep the result for next time ------------------------------------------------------
    step "Step 6 of 6: Saving the updated data for the next rehearsal"
    scripts/backup.sh || fail "The update worked, but saving its data did not." "Run scripts/backup.sh to see why."
    newest="$(latest_backup)"
    local release_dump="$BACKUP_DIR/release-$to.dump"
    if [ -e "$release_dump" ]; then
        # Never replace an existing release dump: it may be the protected snapshot the next
        # rehearsal is meant to start from. Keep this one next to it, dated; swapping is a choice
        # for a person (docs/RELEASING.md).
        release_dump="$BACKUP_DIR/release-$to-$(basename "$newest" .dump | sed 's/^soarin-//').dump"
        info "$BACKUP_DIR/release-$to.dump already exists, so it was left alone."
    fi
    mv "$newest" "$release_dump"
    info "Saved: $release_dump"
    info "(Rehearsing the release after $to starts from $BACKUP_DIR/release-$to.dump. Protect it:"
    info " chmod 600 it, and keep it on this Pi.)"

    cat <<EOF

Rehearsal finished: $from_desc -> $to.
Starting data: $data_desc

Next (docs/RELEASING.md):
  - click through what changed, and do the release's extra steps;
  - try going back: scripts/rollback.sh   then update again: scripts/update.sh $to
  - put staging back on main afterwards:
        git checkout main && git pull && docker compose up -d --build
    (It keeps the rehearsal data. To get staging's own data back after that:
        scripts/restore.sh $saved )
EOF
}

main "$@"
exit $?
