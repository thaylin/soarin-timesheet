# Changelog

What changed in each released version of Soarin Timesheet, newest first.

- **How to update a Pi:** [docs/UPDATING.md](docs/UPDATING.md) (one command: `scripts/update.sh v1.2.0`).
- **How to make a release:** [docs/RELEASING.md](docs/RELEASING.md).
- **Which version is running?** Sign in to the admin pages: it's at the bottom of every page and
  under Settings → About this install.

Version numbers are `vMAJOR.MINOR.PATCH` ([Semantic Versioning](https://semver.org)):

| Part that goes up | Means |
|---|---|
| PATCH (v1.0.**1**) | Bug fixes only. |
| MINOR (v1.**1**.0) | New features. Nothing to do after updating. |
| MAJOR (v**2**.0.0) | Something needs extra steps or deletes data, so read the notes first. |

Every entry says **Database change: yes/no**. With **yes**, going back to the previous version
(`scripts/rollback.sh`) means **restoring the backup taken just before the update**: anything
recorded after the update (sign-ins, edits) no longer shows in the app.

`scripts/update.sh` prints a release's entry from this file (from its `## vX.Y.Z` heading to the
next `## ` heading) before it changes anything, so keep that heading format.

<!-- New entries go here, above the previous one. Copy the shape of the entry below. -->

## v2.2.0 - not released yet

<!-- RELEASING: the release pull request writes the summary, the date and the "Database change"
     / "Extra steps" lines (docs/RELEASING.md section 3). Changes so far: -->

### Internal (no change on the Pi)
- The automatic tests no longer fail at random with "port 443 already in use": some of GitHub's
  test machines already use port 443 themselves, so the tests now run the proxy on free ports.
  Real servers still use ports 80, 443 and 8080 exactly as before; the new `CI_HTTP_PORT` /
  `CI_HTTPS_PORT` settings are for the tests only.

## v2.1.1 - 2026-12-18

A small fix: restoring a backup now waits until the app is running again before it says it's
done, and the guides make clear that "Pi" means any Linux server running the timesheet.

**Database change:** no. Going back with `scripts/rollback.sh` just switches back to v2.1.0;
no data is lost.

**Extra steps:** none

### Fixed
- `scripts/restore.sh` now waits until the app is running again and the kiosk page answers
  (about a minute) before it prints **Restore complete.** Before, it finished about a minute
  early, while the kiosk and admin pages still showed an error. If the app doesn't start, it
  stops with a message saying where to look. (#76)

### Changed
- The guides (README, GO-LIVE, UPDATING, RELEASING) now say at the top that **"Pi" means
  whichever Linux computer runs the timesheet**: a Raspberry Pi or any other Linux server with
  Docker; the steps are the same. The few Raspberry Pi-only steps (installing Raspberry Pi OS,
  SD card storage, adding a real-time clock) are marked **Raspberry Pi only**. The scripts'
  messages still say "Pi".

## v2.1.0 - 2026-12-18

Small fixes from testing v2.0.0 on the staging Pi: plainer admin pages, clearer wording, quieter
restore output and a clear message when a sign-in page has expired.

**Database change:** no. Going back with `scripts/rollback.sh` just switches back to v2.0.0;
no data is lost.

**Extra steps:** none

### Fixed
- Admin pages no longer use emoji, which the Pi's browser can show as boxes: the Students and
  Mentors lists show a plain **Notice** badge, the Timesheets overview says "Nothing to
  review.", and a student's Edit page lists forms as **Done:** / **Not done:**. (#63)
- A group with a group mentor but no students now says "No students in this group yet." on
  its Members page, instead of "Nobody is in this group yet." under the mentor's name. (#64)
- **Advance years of service** says "1 active student" (not "1 active students") when the
  count is 1, everywhere on the page. (#67)
- `scripts/rollback.sh`, `scripts/restore.sh` and the staging rehearsal no longer print raw
  database messages (`NOTICE: drop cascades to ...`, `setval`) while restoring a backup. Real
  errors are still shown and still stop the script. (#69)
- Submitting a sign-in page that was left open too long now goes back to the sign-in page with
  "This page expired. Please sign in again." instead of "You don't have access to this page
  (Error 403)". Other forms left open too long say "This page expired. Reload it and try
  again." (#70)

### Internal (no change on the Pi)
- The automatic tests download less from the internet, so they fail less often for reasons
  that have nothing to do with the app. (#66)

## v2.0.0 - 2026-12-18

Students get years of service and grade level instead of graduation year, seasons become a list
with required hours by years of service, and admins get a competition qualification report.

**Database change:** yes. **Rolling back means restoring the pre-update backup**: anything
recorded after the update is lost. `scripts/update.sh` takes that backup for you; keep it, because
it is also the only remaining copy of the students' graduation years and the groups' required
hours.

**Before updating:** this update removes the **required hours of each group**. If you want to
use them again as season hours, write them down first (admin pages → **Groups**). If you are
reading this at the "Type 'yes' to continue" prompt and haven't written the group hours down
yet, **type anything else**: it cancels and nothing changes. Write them down, then run
`scripts/update.sh v2.0.0` again.

**Extra steps** (after updating, signed in as an **admin**; ask the owner if you're not one):
1. **Years of service:** on **Students**, tick **Years of service not set** to list everyone
   without a number, and fill in each active student's years of service (1 = in their first
   season), on their Edit page or by downloading the roster CSV, filling the `years_of_service`
   column and importing it again. **Don't press "Advance years of service" now**: type this
   season's numbers directly; Advance is for the start of the next season.
   **Use a roster CSV downloaded after the update** (Reports → Roster → CSV): it has the new
   columns `years_of_service,grade_level`. An older file with a `graduation_year` column is
   **refused as a whole** (Students → Import CSV says "Graduation year is no longer used..." and
   saves nothing; `scripts/import-students.sh` stops with a "missing data for column" error and
   imports nothing), so no data is changed, but nothing is imported either.
2. **Grade levels:** on the same list, check the grade levels the update filled in from the old
   graduation years (class of 2027 = Senior ... class of 2030 = Freshman; others are left
   blank) and correct any that are wrong.
3. **Seasons:** **Settings → Seasons and required hours.** The season you had before is now the
   first one in the list, with type *Not set* and no hours. Edit it: choose **Off-season** or
   **Competition**, and enter its **required hours by years of service** (e.g. from the group
   hours you wrote down). Then add your other seasons (**copy from last season of the same
   type** saves typing).
4. **That first season's years of service:** in the same list, open **Years of service** for the
   season you had before, and check the numbers once step 1 is done. Each student's number is
   recorded per season, so pressing Advance next year doesn't change this season's results. If the
   season is still running, the numbers fill in by themselves as you do step 1. If it has
   **already ended**, nothing was recorded for it: it follows each student's *current* number,
   so after next season's Advance its numbers would be one higher. Change any number that's
   wrong on that page then (only numbers you change are saved), or ask the owner.
5. **Competition qualification:** **Reports → Competition qualification.** Record a decision
   (*may compete* or *not eligible*, with a reason from the list) for every row that says
   *New member: needs a decision*.

### New in this version
- **Years of service and grade level** replace graduation year (#47). Years of service is
  1-12 (new students start at 1, existing ones start as *Not set*); grade level is optional
  (Freshman, Sophomore, Junior, Senior). Shown on the student pages, the roster and team time
  reports and their CSVs, and sortable. A **Years of service not set** filter and reminder on
  the Students list.
- **Advance years of service** (Students → Advance years of service): adds 1 for every active
  student at the start of a new season, with a confirmation, "last advanced on ... by ...", a
  warning if it was pressed in the last 6 months, and **Undo** for exactly the students it
  changed. Two presses at once can't add two years.
- **Seasons list** (Settings → Seasons, #48): each season has a name, a type (Off-season or
  Competition), dates (at most a year, no overlaps) and **required hours by years of service**
  ("year 1: 20 h; year 2 and up: 40 h"), with one-click **copy from last season of the same
  type**. Each student's years of service is recorded per season, so pressing Advance later
  doesn't change earlier seasons' results; admins can correct the recorded numbers.
- **Required shop time** report: the active season by default, any other season from a list,
  a years-of-service column, and a separate "Years of service not set" status. The optional
  kiosk season-progress line uses the active season.
- Groups no longer have required hours (names only).
- **Competition qualification** (Reports, **admins only**, #49): whether each student did the
  off-season hours needed for the following competition season: *Qualified*, *Not qualified*,
  *In progress* or *New member: needs a decision*, always written out, not just coloured.
  Admins can record "may compete" or "not eligible" for any student from a fixed list of
  reasons; who decided and when is shown. Mentor logins can't open it and it never appears on
  the kiosk.

### Updating and the version number
- `scripts/update.sh --help` and `scripts/rollback.sh --help` show short instructions, and
  mistyping a version now says plainly "There is no version ..." instead of a git error.
- A test Pi running a build that isn't a release shows **"(development build, not a release)"**
  after the version in the admin footer and on Settings. The live Pi should always show a plain
  version like **v2.0.0**.

## v1.0.0 - 2026-12-17

The first numbered release: everything the app does today, plus a safe way to update and roll back.

**Database change:** yes, compared with a Pi installed before releases existed. If you go back,
**rolling back means restoring the pre-update backup** (`scripts/rollback.sh` does that for you).
<!-- RELEASING: this is "yes" because v1.0.0 is compared with whatever the live Pi ran before:
     at least V12 (team branding) is new since then, and possibly more. For later releases, work it out with the
     command in docs/RELEASING.md step 2. -->

**Extra steps:** none. This is the first update done with `scripts/update.sh`. Before it, send
the owner the output of `git log -1 --oneline` (run in the soarin-timesheet folder), so they
know what the Pi was running.

### New in this version
- **Version numbers and release notes.** The running version is shown at the bottom of every
  admin page and under Settings → About this install (not on the kiosk). This file lists what
  changed in each version.
- **`scripts/update.sh` and `scripts/rollback.sh`.** One command to update to a release:
  it backs up, downloads that version, rebuilds, waits until the app is running, and prints the
  version. One command to undo the last update, restoring the pre-update backup when the
  database changed. Step-by-step guide: [docs/UPDATING.md](docs/UPDATING.md).
- `scripts/restore.sh` now removes the app's tables before loading the backup (so restoring a
  backup from an older version leaves no newer tables behind), still in one transaction, and
  starts the app from the version currently built.

- **Team name, FIRST team number, logo and banner colours** (Admin → Settings → Team and banner),
  shown on the kiosk heading, the admin top bar and browser tab titles. Colours with too little
  contrast are refused.
- `scripts/trust-https-on-this-pi.sh` and README steps to trust the HTTPS certificate in
  Chromium on a Raspberry Pi.

- **Admin lists:** a groups column on the student list, mentors shown per group, and deleting
  admin/mentor accounts (#53; database change).
- **Reports:** names link to that person's timesheet, sortable columns, newest day first (#54).
- **Kiosk and admin idle time:** the kiosk shows when the next scan is accepted and no longer
  uses emoji; an admin page left alone for 5 minutes signs out and returns to the kiosk (#55).

### Everything the app already did (summary)
- **Kiosk:** sign in/out by scanning a badge or typing a student ID (or, if turned on, a full
  name); a short message for each scan; optional per-student notice; optional season-progress
  line; automatic sign-out at midnight; duplicate-scan protection.
- **Admin area** (password-protected, HTTPS): students (add, edit, deactivate, CSV import,
  "save and add another"), mentors and their shop time, groups with required hours, one season,
  forms checklist grid, timesheet corrections with a change history, profile pictures (admin
  only), kiosk notices, admin and read-only mentor accounts, a Kiosk link that signs you out.
- **Reports:** daily, team, roster, mentors and required shop time, with CSV downloads.
- **Running it:** Docker Compose on a Raspberry Pi, nightly backups (`scripts/backup.sh`),
  restore (`scripts/restore.sh`), HTTPS setup (`scripts/setup-https.sh`), kiosk autostart.
