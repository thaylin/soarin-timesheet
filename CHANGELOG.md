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

## v2.0.0 - not released yet

Years of service replaces graduation year, seasons get a list of their own with hours by years
of service, and a competition qualification report for admins.

**Database change:** yes. **Rolling back means restoring the pre-update backup**: anything
recorded after the update is lost. Take the backup before updating (`scripts/update.sh` does it
for you) and keep it: it is also the only copy of the students' graduation years.

**Extra steps** (after updating, signed in as an admin):
1. **Students:** tick **Years of service not set** to list everyone without a number, and fill
   in each active student's **years of service** (Edit page, or download the roster CSV, fill
   the `years_of_service` column and import it again). Check the **grade levels** that were
   filled in from graduation years (2027 = Senior ... 2030 = Freshman).
2. Saved roster CSV files and `scripts/import-students.sh` use the new columns
   `years_of_service,grade_level`; files with `graduation_year` are refused.
3. **Settings → Seasons:** the old season is now the first entry in the list, with type
   *Not set*. Give it a type (Off-season or Competition), enter its **required hours by years
   of service**, and add your other seasons. Groups no longer have hours: note the old group
   hours down before updating if you want to re-enter them as season hours.
4. **Reports → Competition qualification:** record a decision for each *New member* row.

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

## v1.0.0 - not released yet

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
