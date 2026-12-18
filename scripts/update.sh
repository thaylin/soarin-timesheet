#!/usr/bin/env bash
# =====================================================================================
# update.sh - update this Pi to a released version of the timesheet app.
#
# Usage (on the Pi, in the soarin-timesheet folder):
#     scripts/update.sh v1.2.0              # update to v1.2.0 (asks before changing anything)
#     scripts/update.sh --dry-run v1.2.0    # only show what would happen; changes nothing
#     scripts/update.sh --yes v1.2.0        # don't ask (for automated tests)
#
# Step-by-step instructions for people: docs/UPDATING.md. Release numbers and notes: CHANGELOG.md
# or the repository's Releases page on GitHub.
#
# What it does:
#   1. Checks: git and docker work, nobody edited the app's files on this Pi, and the version
#      exists. Downloads ONLY that release (git fetch of its tag) and shows its release notes.
#   2. Backs up the database (scripts/backup.sh) - the backup a rollback goes back to.
#   3. Switches the code to the release and builds the new app. The old version keeps running
#      during the build (which can take 15 minutes on a Pi). If the build fails, the code is
#      switched back and nothing has changed.
#   4. Restarts the app on the new version (database updates run automatically on start-up).
#   5. Waits until the app reports that exact version as ready and the kiosk page answers,
#      then prints the version. If anything fails it stops with a message saying what to do -
#      usually scripts/rollback.sh.
#
# Every update is written to backups/update-history.tsv, which scripts/rollback.sh reads.
#
# Only released versions (git tags like v1.2.0) can be installed, and only newer ones: going
# back is scripts/rollback.sh's job, because it may need to restore the database too.
# =====================================================================================
set -euo pipefail

# --help prints this and exits 0 (asking for help isn't an error); a wrong command line prints it
# as an error (exit 2).
usage_text() {
    cat <<EOF
Usage: scripts/update.sh [--dry-run] [--yes] <version, e.g. v1.2.0>

  Updates this Pi to a released version: backup, download, build, start, check.
  --dry-run   only show what would happen (and the release notes); change nothing
  --yes       don't ask before changing anything (for automated tests)

Step-by-step instructions: docs/UPDATING.md. To undo an update: scripts/rollback.sh
EOF
}
usage() {
    usage_text >&2
    exit 2
}

# Load the shared helpers (step, fail, run, wait_until_ready, ...) and work from the repo root,
# so "docker compose" finds docker-compose.yml wherever the script is started from.
cd "$(dirname "$0")/.."
# shellcheck source=scripts/update-common.sh
source scripts/update-common.sh

# Everything below is inside main(), which is only CALLED on the very last line. That matters:
# bash reads a script bit by bit while running it, and this script switches the code to another
# version with "git checkout" - which replaces this very file on disk. Wrapping the steps in a
# function makes bash read all of them first, so the swap can't change what runs.
main() {
    tag=""
    while [ $# -gt 0 ]; do
        case "$1" in
            --dry-run) DRY_RUN=true ;;
            --yes) ASSUME_YES=true ;;
            -h|--help) usage_text; exit 0 ;;
            -*) echo "Unknown option: $1" >&2; usage ;;
            *) [ -z "$tag" ] || usage; tag="$1" ;;
        esac
        shift
    done
    [ -n "$tag" ] || usage

    # Accept "1.2.0" as well as "v1.2.0"; tags always start with "v".
    case "$tag" in v*) ;; *) tag="v$tag" ;; esac
    if ! printf '%s' "$tag" | grep -Eq '^v[0-9]+\.[0-9]+\.[0-9]+$'; then
        fail "'$tag' is not a version number." "Versions look like v1.2.0 (see CHANGELOG.md or the GitHub Releases page)."
    fi

    [ "$DRY_RUN" = true ] && echo "DRY RUN: nothing will be changed. Steps that would change something are only listed."

    # ---- 1. checks --------------------------------------------------------------------------
    step "Step 1 of 5: Checking this Pi and downloading the release notes for $tag"
    require_tools
    require_unchanged_files

    before_commit="$(git rev-parse HEAD)"
    before_desc="$(describe_commit HEAD)"
    # If the Pi was following a branch (e.g. "main" before releases existed), remember it so a failed
    # build can put things back exactly as they were.
    before_branch="$(git symbolic-ref --quiet --short HEAD || true)"
    info "This Pi is on: $before_desc${before_branch:+ (branch $before_branch)}"

    # Download just this one tag (fetch_tag in update-common.sh explains the details).
    fetch_tag "$tag" || fail_fetch "$tag"
    target_commit="$(git rev-parse "$tag^{commit}")"

    expected="${tag#v}"
    if [ "$target_commit" = "$before_commit" ]; then
        current="$(running_version)"
        if [ "$current" = "$expected" ]; then
            info "This Pi already has $tag, and the app reports version v$current. Nothing to do."
            exit 0
        fi
        # Was this release ALREADY installed by update.sh, which then failed while starting (step
        # 5), or has the app stopped since? Then this is NOT a first update. Taking a new
        # "pre-update" backup now would capture the database AFTER the new version changed it, and
        # rollback.sh would restore that instead of the real pre-update backup. So stop here and
        # change nothing: no backup, no history line.
        if [ -s "$HISTORY_FILE" ]; then
            local last_kind last_tag last_backup
            IFS=$'\t' read -r last_kind _ _ _ last_tag last_backup < <(tail -n 1 "$HISTORY_FILE")
            if [ "$last_kind" = "update" ] && [ "$last_tag" = "$tag" ]; then
                fail "$tag was already installed on this Pi, but the app isn't reporting it as running." \
                     "Nothing was changed. Either:" \
                     "- go back to the previous version:  scripts/rollback.sh" \
                     "  (it uses the backup from before the update: $last_backup)" \
                     "- or try starting it again:  docker compose up -d  then  docker compose logs --tail 100 app" \
                     "  and look for \"Soarin Timesheet version $expected is ready\"."
            fi
        fi
        # The code is already on this release but the app isn't running it. That's the FIRST update
        # on a Pi from before releases existed (docs/UPDATING.md -> "The very first update"): the old
        # code had no update.sh, so the person switched to the release by hand with "git checkout"
        # and then ran this script. Carry on with backup -> build -> start, and remember the commit
        # from BEFORE that checkout so scripts/rollback.sh can still go back to it.
        # "HEAD@{1}" is git's record (the reflog) of where HEAD was one move ago.
        if previous="$(git rev-parse --quiet --verify 'HEAD@{1}^{commit}')" && [ "$previous" != "$before_commit" ]; then
            before_commit="$previous"
            before_desc="$(describe_commit "$previous")"
            before_branch=""
        fi
        info "The code is already on $tag, but the app isn't running it yet (it reports: ${current:-no version})."
        info "Installing it now. Going back would return to: $before_desc"
    fi

    # The release's pom.xml must say the same version as its tag (docs/RELEASING.md). If it doesn't,
    # the release was made by mistake - better to stop than to install something unexpected.
    pom_version="$(pom_version_at "$tag")"
    if [ "$pom_version" != "$expected" ]; then
        # A "-dev" number means the tag was put on a commit from between releases (docs/RELEASING.md:
        # the release pull request sets the plain number first). Say so, it's the likeliest mistake.
        dev_hint=""
        case "$pom_version" in *-*) dev_hint="That is a development version, not a release: the tag is on the wrong commit." ;; esac
        fail "Release $tag says it is version '${pom_version:-?}' inside (pom.xml)." \
             ${dev_hint:+"$dev_hint"} \
             "The release was probably made by mistake. Don't install it; tell the team." \
             "Nothing was changed."
    fi

    # Only go forwards. "Is the release an ancestor of what we have?" = it's older.
    if [ "$target_commit" != "$before_commit" ] && git merge-base --is-ancestor "$target_commit" "$before_commit"; then
        fail "$tag is older than what this Pi has ($before_desc)." \
             "To undo the last update, use: scripts/rollback.sh" \
             "Nothing was changed."
    fi

    notes="$(release_notes "$tag")"
    if [ -n "$notes" ]; then
        printf '\n----- Release notes for %s (from CHANGELOG.md) -----\n%s\n-----\n' "$tag" "$notes"
    else
        info "(No release notes found in CHANGELOG.md for $tag - see the GitHub Releases page.)"
    fi

    db_changes="$(migration_changes "$before_commit" "$target_commit")"
    if [ -n "$db_changes" ]; then
        info "Database change: YES. The database is updated automatically when the new version starts."
        info "Going back afterwards means restoring the backup made in step 2: anything recorded"
        info "after the update would be lost. Update outside shop hours and check straight away."
    else
        info "Database change: no."
    fi

    confirm "Update this Pi from $before_desc to $tag now?" "yes"

    # ---- 2. backup --------------------------------------------------------------------------
    step "Step 2 of 5: Backing up the database"
    run scripts/backup.sh \
        || fail "The backup did not work, so the update was not started." \
                "Is the app running? Check with: docker compose ps" \
                "Nothing was changed."
    if [ "$DRY_RUN" = true ]; then
        backup="$BACKUP_DIR/pre-update-$tag-<date>-<time>.dump"
    else
        # Take the new backup out of backup.sh's rotation by renaming it, e.g.
        # backups/pre-update-v1.2.0-20261217-213000.dump. backup.sh only ever deletes
        # "soarin-*.dump" files, so neither the nightly backups (even with a small KEEP) nor
        # rollback.sh's own safety backup can remove the one a rollback needs.
        # Old pre-update-*.dump files are deleted by hand once no longer needed (docs/UPDATING.md).
        newest="$(latest_backup)"
        backup="$BACKUP_DIR/pre-update-$tag-$(basename "$newest" .dump | sed 's/^soarin-//').dump"
        mv "$newest" "$backup"
    fi
    info "Backup: $backup"

    # ---- 3. switch code and build -----------------------------------------------------------
    step "Step 3 of 5: Building $tag (this can take 15 minutes on a Pi; the old version keeps running)"

    # Put the code back as it was before this script started (used if the build fails).
    restore_code() {
        if [ -n "$before_branch" ]; then
            git checkout --quiet "$before_branch"
        else
            git checkout --quiet --detach "$before_commit"
        fi
    }

    # --detach: the Pi now sits exactly on the release, not on a branch. That's intended: it only
    # ever moves with this script.
    run git checkout --quiet --detach "$tag"
    if ! run docker compose build app; then
        restore_code
        fail "Building $tag failed." \
             "The code was switched back and the old version ($before_desc) is still running." \
             "Nothing else was changed. Tell the team; they may ask for the output above."
    fi

    # From here on the running app will change, so remember how to undo it (scripts/rollback.sh).
    record_history update "$before_commit" "$before_desc" "$tag" "$backup"

    # ---- 4. restart -------------------------------------------------------------------------
    step "Step 4 of 5: Starting $tag"
    # "up -d" replaces the app container with one using the newly built image. Flyway applies any
    # database changes during start-up.
    run docker compose up -d \
        || fail "Docker could not start the new version." \
                "To go back to $before_desc, run: scripts/rollback.sh"

    # ---- 5. wait and report -----------------------------------------------------------------
    step "Step 5 of 5: Waiting for $tag to start"
    if [ "$DRY_RUN" = true ]; then
        info "[dry run] would wait until the app logs: Soarin Timesheet version $expected is ready"
        printf '\nDry run finished. Nothing was changed.\n'
        exit 0
    fi
    if ! wait_until_ready "$expected"; then
        fail "$tag did not start properly within $(timeout_text)." \
             "Your data is safe: the backup from before the update is $backup" \
             "To go back to $before_desc, run: scripts/rollback.sh" \
             "To see what went wrong: docker compose logs --tail 100 app" \
             "(read it before sending it to anyone - see docs/UPDATING.md)."
    fi

    printf '\nUpdate finished. Soarin Timesheet %s is running.\n' "v$(running_version)"
    printf 'Backup from before the update: %s\n' "$backup"
    printf 'Please sign in to the admin pages and check: the footer should say %s.\n' "$tag"
    printf 'If something is wrong, run: scripts/rollback.sh\n'
}

main "$@"
exit $?
