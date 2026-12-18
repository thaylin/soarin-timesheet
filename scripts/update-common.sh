# shellcheck shell=bash disable=SC2034
# (Line 1 is for shellcheck, applying to the whole file: some settings below, such as REMOTE, are
# only used by the scripts that load this file, so checked on its own it would call them unused.)
# =====================================================================================
# update-common.sh - shared helpers for scripts/update.sh and scripts/rollback.sh.
#
# Not run on its own: the two scripts load it with "source". Everything here assumes the
# current directory is the repository root (both scripts cd there first).
#
# Why a shared file? Both scripts need the same careful pieces - "stop with a clear message",
# dry-run support, reading the version out of pom.xml, and waiting until the app is really up -
# and having two copies would let them drift apart.
#
# Settings (optional environment variables):
#     BACKUP_DIR            where backups and the update history go (default: ./backups)
#     READY_TIMEOUT         seconds to wait for the app to start          (default: 600)
#     SOARIN_UPDATE_REMOTE  git remote to download releases from          (default: origin)
#
# PRIVACY: the Pi never contacts the internet except for the "git fetch" of the release the
# person asked for (GitHub). Nothing is sent anywhere.
# =====================================================================================

# The sentence the app logs once it has fully started (config/AppVersion.java, logReady()).
# %s is replaced by the version, e.g. "Soarin Timesheet version 1.2.0 is ready".
# If you change it here, change AppVersion.java too: AppVersionTest checks they match.
READY_MESSAGE='Soarin Timesheet version %s is ready'
# What Spring Boot itself logs when started. Used only when going back to a version from before
# the READY_MESSAGE existed (anything older than v1.0.0).
STARTED_MESSAGE='Started TimesheetApplication'

BACKUP_DIR="${BACKUP_DIR:-./backups}"
READY_TIMEOUT="${READY_TIMEOUT:-600}"
REMOTE="${SOARIN_UPDATE_REMOTE:-origin}"
MIGRATIONS_DIR="src/main/resources/db/migration"

# One line per update or rollback, tab-separated, so rollback.sh knows what to undo:
#   update    <when>  <commit before>  <description before>  <tag installed>  <backup file>
#   rollback  <when>  <commit before>  <description before>  <tag removed>    <backup file>
#   reset     <when>  <commit>         <description>         -                <data used>
# ("reset" lines come only from scripts/staging-rehearse.sh, on the staging Pi: it replaced all
# data. A "reset" as the last line means there's no update to undo.)
HISTORY_FILE="$BACKUP_DIR/update-history.tsv"

DRY_RUN=false
ASSUME_YES=false

# ---- printing --------------------------------------------------------------------------

# A step heading, e.g. "==> Step 1 of 5: Backing up the database".
step() { printf '\n==> %s\n' "$*"; }

# An indented detail line under a step.
info() { printf '    %s\n' "$*"; }

# Stop the script with a plain-language explanation. The first argument is the headline; each
# further argument becomes one line of "what to do now".
fail() {
    printf '\n!!! STOPPED: %s\n' "$1" >&2
    shift
    local line
    for line in "$@"; do
        printf '    %s\n' "$line" >&2
    done
    printf '\n' >&2
    exit 1
}

# Run a command that changes something - or, with --dry-run, only say what would be run.
run() {
    if [ "$DRY_RUN" = true ]; then
        printf '    [dry run] would run: %s\n' "$*"
    else
        "$@"
    fi
}

# Ask the person to type a word to continue (skipped with --yes and --dry-run).
confirm() {
    local question="$1" word="$2" answer
    if [ "$ASSUME_YES" = true ] || [ "$DRY_RUN" = true ]; then
        return 0
    fi
    printf '\n'
    read -r -p "$question Type '$word' to continue (anything else cancels): " answer
    if [ "$answer" != "$word" ]; then
        printf 'Cancelled. Nothing was changed.\n'
        exit 1
    fi
}

# ---- checks ----------------------------------------------------------------------------

# git, docker and "docker compose" must be installed.
require_tools() {
    command -v git >/dev/null 2>&1 || fail "git is not installed." "Install it with: sudo apt install git"
    command -v docker >/dev/null 2>&1 || fail "Docker is not installed." "See README.md -> Running it."
    docker compose version >/dev/null 2>&1 \
        || fail "'docker compose' does not work for this user." \
                "Try again with sudo, or add yourself to the docker group (README.md -> Running it)."
}

# Refuse to run if someone edited the app's files on the Pi (git would refuse to switch versions,
# or the edits would be lost). Files git doesn't track, such as .env and backups/, are fine.
require_unchanged_files() {
    if ! git diff --quiet HEAD --; then
        fail "Some of the app's files were changed by hand on this Pi:" \
             "$(git status --short --untracked-files=no | head -20)" \
             "The update can't continue without losing those changes. Ask the team what they are" \
             "(docs/UPDATING.md -> 'If something goes wrong')."
    fi
}

# ---- downloading a release ---------------------------------------------------------------

# Download ONE release tag from $REMOTE (GitHub, or "." for a staging-only tag). Returns non-zero
# if that failed, with git's own message in FETCH_ERROR for the caller to explain.
# git's message ("fatal: couldn't find remote ref refs/tags/v9.9.9") is captured instead of shown,
# because it would appear just above our plain-language "STOPPED" message and confuse people.
# No "+" in the refspec: if a tag of the same name already exists here but points somewhere else,
# git refuses, instead of silently installing different code.
FETCH_ERROR=""
fetch_tag() {
    local tag="$1"
    if FETCH_ERROR="$(git fetch --quiet --no-tags "$REMOTE" "refs/tags/$tag:refs/tags/$tag" 2>&1)"; then
        return 0
    fi
    return 1
}

# Stop with the right explanation after fetch_tag failed: "no such version" (git's
# "couldn't find remote ref") or "couldn't download" (no internet, GitHub down, a clashing tag...),
# with git's first line of explanation for the second case, so the team can tell what happened.
fail_fetch() {
    local tag="$1"
    case "$FETCH_ERROR" in
        *"couldn't find remote ref"*)
            fail "There is no version $tag." \
                 "Check the number on the GitHub Releases page or in CHANGELOG.md (spelled like v1.2.0)." \
                 "Nothing was changed." ;;
        *)
            fail "Could not download version $tag." \
                 "- Check this Pi is connected to the internet." \
                 "- git said: $(printf '%s\n' "$FETCH_ERROR" | head -n 1)" \
                 "Nothing was changed." ;;
    esac
}

# ---- versions --------------------------------------------------------------------------

# The app's version in pom.xml at a git commit or tag, e.g. "1.2.0".
# pom.xml has two <version> lines near the top: Spring Boot's (inside <parent>) and ours, which
# comes after <artifactId>soarin-timesheet</artifactId>. This prints the first one after that.
pom_version_at() {
    git show "$1:pom.xml" 2>/dev/null | awk '
        /<artifactId>soarin-timesheet<\/artifactId>/ { found = 1; next }
        found && /<version>/ { sub(/.*<version>/, ""); sub(/<\/version>.*/, ""); print; exit }'
}

# A short name for a commit: its release tag if it has one (v1.2.0), otherwise e.g. "c2a7de6".
describe_commit() {
    git describe --tags --exact-match "$1" 2>/dev/null || git rev-parse --short "$1"
}

# Prints the database migration files that differ between two commits (empty = no database change).
# Flyway migrations are the only way this app changes its database structure, so if none were
# added or changed, the database from one version works with the other.
migration_changes() {
    git diff --name-only "$1" "$2" -- "$MIGRATIONS_DIR"
}

# The release notes for one version from CHANGELOG.md at that version: from its "## v1.2.0"
# heading up to the next "## " heading.
release_notes() {
    local tag="$1"
    git show "$tag:CHANGELOG.md" 2>/dev/null | awk -v tag="$tag" '
        $0 ~ "^## " && found { exit }
        $1 == "##" && $2 == tag { found = 1 }
        found { print }'
}

# READY_TIMEOUT for people: "10 minutes", or "45 seconds" when it's under two minutes.
timeout_text() {
    if [ "$READY_TIMEOUT" -ge 120 ]; then
        printf '%s minutes' "$((READY_TIMEOUT / 60))"
    else
        printf '%s seconds' "$READY_TIMEOUT"
    fi
}

# ---- docker ----------------------------------------------------------------------------

# The newest backup file made by scripts/backup.sh.
latest_backup() {
    # ls -t sorts newest first. Backup names contain only letters, digits and dashes.
    # shellcheck disable=SC2012
    ls -1t "$BACKUP_DIR"/soarin-*.dump 2>/dev/null | head -n 1
}

# The version the running app reported in its log ("ready" line), or nothing.
running_version() {
    local logs
    logs="$(docker compose logs --no-log-prefix app 2>/dev/null || true)"
    printf '%s\n' "$logs" | sed -n 's/.*Soarin Timesheet version \([^ ]*\) is ready.*/\1/p' | tail -n 1
}

# Wait until the app has started. With a version (e.g. "1.2.0"), waits for that version's
# READY_MESSAGE; with "" waits for Spring Boot's own STARTED_MESSAGE, which every version logs
# (used for versions before v1.0.0, and by restore.sh, which doesn't know the built version).
# Then checks the kiosk page answers through the proxy, if curl is installed.
# Returns non-zero if the app hasn't started within READY_TIMEOUT seconds.
#
# Optional second argument: only look at log lines written AFTER this time (e.g.
# "2026-12-18T17:00:00Z", from: date -u +%Y-%m-%dT%H:%M:%SZ). Why: "docker compose up -d" only
# makes a NEW app container when the image or settings changed. When they didn't (restore.sh
# restoring into the same version), it restarts the SAME container, whose log still holds the
# "Started ..." line from its previous start - without this, the wait would end at once while the
# app is still starting (and the kiosk shows an error).
wait_until_ready() {
    local version="$1" since="${2:-}" wanted waited=0 logs
    local log_cmd=(docker compose logs --no-log-prefix)
    if [ -n "$since" ]; then
        log_cmd+=(--since "$since")
    fi
    if [ -n "$version" ]; then
        # The message is a printf pattern on purpose (%s = version).
        # shellcheck disable=SC2059
        wanted="$(printf "$READY_MESSAGE" "$version")"
    else
        wanted="$STARTED_MESSAGE"
    fi
    info "Waiting for the app to say: \"$wanted\" (up to $(timeout_text)) ..."
    while :; do
        # Read the logs into a variable first: piping straight into "grep -q" can make
        # "docker compose logs" fail when grep stops reading early.
        logs="$("${log_cmd[@]}" app 2>/dev/null || true)"
        if printf '%s\n' "$logs" | grep -qF -- "$wanted"; then
            break
        fi
        if [ "$waited" -ge "$READY_TIMEOUT" ]; then
            return 1
        fi
        sleep 5
        waited=$((waited + 5))
        if [ $((waited % 60)) -eq 0 ]; then
            info "... still starting ($((waited / 60)) min)"
        fi
    done
    info "The app has started."

    # Is the kiosk page reachable through the proxy (Caddy), like a browser would see it?
    if command -v curl >/dev/null 2>&1; then
        local port tries=0
        # "docker compose port proxy 8080" prints e.g. "0.0.0.0:8080"; keep the part after ":".
        port="$(docker compose port proxy 8080 2>/dev/null | head -n 1 | sed 's/.*://')"
        port="${port:-8080}"
        until curl -fsS -o /dev/null --max-time 10 "http://localhost:$port/"; do
            tries=$((tries + 1))
            if [ "$tries" -ge 12 ]; then
                return 1
            fi
            sleep 5
        done
        info "The kiosk page answers on port $port."
    fi
}

# SQL that removes every table, view and sequence in the app's schema ("public"). Run just before
# a restore, inside the same transaction (see restore_backup).
# Why it's needed: "pg_restore --clean" only drops the objects that are IN the backup. When going
# back across a database change, the newer version's extra tables are not in the older backup, so
# they would be left behind (and could block dropping the others). Wiping first makes the result
# exactly the backup. CASCADE also removes indexes, constraints and the sequences tables own.
# The <<'SQL' ... SQL "here-document" keeps the text exactly as written (no $ expansion by bash).
WIPE_SCHEMA_SQL="$(cat <<'SQL'
DO $$
DECLARE r record;
BEGIN
  -- 1. Tables, views and materialized views. CASCADE also removes their indexes, constraints
  --    and the sequences their id columns own.
  FOR r IN SELECT c.relname, c.relkind
             FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p', 'v', 'm')
  LOOP
    EXECUTE format('DROP %s IF EXISTS public.%I CASCADE',
                   CASE r.relkind WHEN 'v' THEN 'VIEW'
                                  WHEN 'm' THEN 'MATERIALIZED VIEW'
                                  ELSE 'TABLE' END,
                   r.relname);
  END LOOP;
  -- 2. Then any sequences that are left (ones no table owned). This is a separate query on
  --    purpose: a sequence that belongs to an "id" column can't be dropped on its own
  --    ("column id of table student requires it"), but by now step 1 has removed those.
  FOR r IN SELECT c.relname
             FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = 'public' AND c.relkind = 'S'
  LOOP
    EXECUTE format('DROP SEQUENCE IF EXISTS public.%I CASCADE', r.relname);
  END LOOP;
END $$;
SQL
)"

# Keeps psql quiet while it restores a backup or wipes the schema (GitHub issue #69). Without it,
# the person running rollback.sh/restore.sh sees dozens of lines like "NOTICE: drop cascades to
# ..." and "DETAIL: ..." from the wipe, which look like errors at the worst possible moment.
# - PGOPTIONS is read by psql and passed to the database server for this one connection.
#   "client_min_messages=warning" makes the server send only warnings and errors, not NOTICEs.
#   (pg_dump's own SQL already sets this, but only from its first line on - the wipe runs before.)
# - The psql calls also use "-o /dev/null", which throws away query RESULTS such as the
#   "setval" rows a restore prints for every id counter.
# Real errors still appear: they go to stderr (not affected by -o) and are always at least
# "warning" level, and ON_ERROR_STOP=1 still stops at the first one.
# Passed into the database container with "docker compose exec -e".
QUIET_PSQL_ENV="PGOPTIONS=-c client_min_messages=warning"

# Replace the whole database with a backup file, then start the app version currently built.
# Used by scripts/restore.sh, and by rollback.sh AFTER it has switched the code to the previous
# version. That's safe because this file was loaded into memory before the switch - rollback.sh
# must not run the previous version's restore.sh (before v1.0.0 it restarted the old app
# container, which would have updated the restored database straight back to the new version).
restore_backup() {
    local file="$1"
    if [ "$DRY_RUN" = true ]; then
        info "[dry run] would stop the app, replace the database with $file, and start the app"
        return 0
    fi
    # The steps are joined with "&&" so the first failure stops the rest and is returned to the
    # caller. (Callers use "restore_backup ... || fail", and in that position bash ignores
    # "set -e" inside the function, so a failure would otherwise be skipped over silently.)
    #
    # Inside the database container ("< $file" sends the backup in on standard input):
    #   1. pg_restore turns the backup into plain SQL in a temporary folder. If the backup file
    #      is damaged, it fails HERE and nothing has been touched yet.
    #   2. psql runs "wipe the schema" + that SQL as ONE transaction (--single-transaction,
    #      stop at the first error). If anything fails, the database is left exactly as it was.
    #      It runs quietly (QUIET_PSQL_ENV and "-o /dev/null", explained above this function): only
    #      real errors are printed.
    #   3. The temporary folder (a full copy of the data) is deleted, whatever happened.
    # Single quotes: $POSTGRES_USER, $POSTGRES_DB, $d and $SOARIN_WIPE_SQL are expanded inside the
    # container, not here.
    # The final "up -d" makes a new app container from the image currently built, and brings the
    # database and proxy in line with this version's docker-compose.yml.
    # shellcheck disable=SC2016
    docker compose up -d --wait db \
        && docker compose stop app \
        && docker compose exec -T -e "$QUIET_PSQL_ENV" -e SOARIN_WIPE_SQL="$WIPE_SCHEMA_SQL" db sh -c '
            set -e
            d="$(mktemp -d)"
            trap "rm -rf \"$d\"" EXIT
            printf "%s\n" "$SOARIN_WIPE_SQL" > "$d/wipe.sql"
            pg_restore --clean --if-exists --no-owner -f "$d/restore.sql"
            psql -X -q -o /dev/null -v ON_ERROR_STOP=1 --single-transaction -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
                -f "$d/wipe.sql" -f "$d/restore.sql"' \
            < "$file" \
        && docker compose up -d
}

# ---- history ---------------------------------------------------------------------------

# Add one line to the update history (not in a dry run).
record_history() {
    if [ "$DRY_RUN" = true ]; then
        return 0
    fi
    mkdir -p "$BACKUP_DIR"
    # Tabs between fields; "date -Iseconds" is e.g. 2026-12-17T20:15:00-05:00.
    printf '%s\t%s\t%s\t%s\t%s\t%s\n' "$1" "$(date -Iseconds)" "$2" "$3" "$4" "$5" >> "$HISTORY_FILE"
}
