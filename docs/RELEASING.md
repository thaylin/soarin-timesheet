# Making a release (checklist for the project owner)

A **release** is a numbered version (e.g. `v1.2.0`) that the **live Pi** may install. The
person who runs the live Pi installs it with `scripts/update.sh v1.2.0`
([docs/UPDATING.md](UPDATING.md)).

> **"Pi" in these docs** means whichever Linux computer runs the timesheet: a Raspberry Pi or
> any other Linux server with Docker. The steps are the same; the few that only apply to a
> Raspberry Pi say **Raspberry Pi only**. (The scripts' messages say "Pi" too, e.g. "This Pi
> is on: ...".)

**The rules:**

- **Staging follows `main`; the live Pi installs only releases.** Every merged pull request goes
  to the staging Pi. Nothing reaches the live Pi until it's in a release.
- **A release must have run on the staging Pi first**, as an *update* from the previous
  release's code **and data** (`scripts/staging-rehearse.sh`, section 4). The data is staging's
  own: the previous rehearsal's saved copy, or the demo profile's made-up students. **Never real
  student data off the live Pi**: you have no access to it, and backups must not be sent around.
- **One place for the number:** `<version>` in `pom.xml` (the one right after
  `<artifactId>soarin-timesheet</artifactId>`, **not** the Spring Boot one above it). The admin
  footer shows it, and `update.sh` refuses a tag whose `pom.xml` says something else.
- **Releases say `X.Y.Z`; everything between releases says `X.Y.Z-dev`.** The release commit
  has e.g. `1.2.0`. Right after tagging it, `main` moves on to the next number with `-dev`
  (e.g. `1.3.0-dev`, section 6). Builds from `main` (the staging Pi) then show
  **"v1.3.0-dev (development build, not a release)"** in the admin footer, on Settings and in the
  log, so nobody mistakes staging for a release. `update.sh` refuses a tag on a `-dev` commit.
- **Notes in two places:** a `## vX.Y.Z` entry in [`CHANGELOG.md`](../CHANGELOG.md) (so the
  notes are on the Pi itself, and `update.sh` prints them before updating) and the GitHub
  Release (so people who Watch → Releases get an email). Same text in both.

---

## 1. Pick the number

Look at what changed since the last release (`git log --oneline v1.1.0..origin/main`, using
the last release's tag):

| What changed | New number (from v1.1.0) |
|---|---|
| Only bug fixes | v1.1.**1** |
| New features; nothing to do after updating | v1.**2**.0 |
| Needs extra steps afterwards, removes data or features, or can't be undone without restoring | v**2**.0.0 |

## 2. Is there a database change?

```bash
git fetch origin --tags
git diff --stat v1.1.0 origin/main -- src/main/resources/db/migration
```

- **No output → "Database change: no".** `rollback.sh` just switches back; no data is lost.
- **Any output → "Database change: yes".** Going back means restoring the pre-update backup,
  so anything recorded after the update is lost. Say that in **bold** in the notes, and ask for
  the update to happen outside shop hours.

## 3. Prepare the release pull request

On a branch from the latest `main`:

- [ ] `pom.xml`: change our `<version>` from the `-dev` number to the release number, **without
      the `v`** and without `-dev` (e.g. `1.2.0-dev` → `1.2.0`). If the release turned out bigger
      or smaller than guessed (section 1), use the right number, e.g. `2.0.0`.
- [ ] `CHANGELOG.md`: add the new entry **above** the previous one, in the same shape:
      ```markdown
      ## v1.2.0 - 2027-01-15

      Short summary of the release in one sentence.

      **Database change:** no
      (or: **yes. Rolling back means restoring the pre-update backup**: anything recorded after
      the update is lost.)

      **Extra steps:** none (or: numbered steps to do after updating, e.g. "Sign in and fill in
      each student's years of service")

      ### New
      - ...
      ### Fixed
      - ...
      ```
      Keep the heading exactly `## vX.Y.Z - date`: `update.sh` finds the notes by it.
      Write for the person running the Pi, not for developers. No names, usernames or student
      IDs (it's a public repository).
- [ ] Open the PR, let CI pass, merge it.

## 4. Test it on staging (code AND data)

**Why the data matters:** staging follows `main`, so its database already has every newer
database change. The live Pi's database is exactly at the previous release. Just switching staging
back to the previous release's *code* would run old code on a newer database, and the new
release's database changes would never run as an *update*, which is the one thing most likely to go
wrong on the live Pi. So the rehearsal puts **both** the code and the data back to the previous
release, then updates the way the live Pi will. `scripts/staging-rehearse.sh` does all of that.

**Which data it starts from** (it prints which one it used):

1. `--data FILE`, if you give one (a backup **from the staging Pi**);
2. otherwise `backups/release-v1.1.0.dump`, which the previous rehearsal of v1.1.0 saved;
3. otherwise an empty database with the demo profile's 3 made-up students (e.g. for the first
   rehearsal, before any release dump exists). Want richer data next time? After a rehearsal,
   add made-up sign-ins and forms by hand, then save it as the release dump (see below).

**By hand, the same rehearsal is** (e.g. for v2.0.0 from the v1.0.0 snapshot):
`git checkout --detach v1.0.0 && docker compose up -d --build`, then
`scripts/restore.sh backups/release-v1.0.0.dump`, then
`SOARIN_UPDATE_REMOTE=. scripts/update.sh v2.0.0`. The script adds the safety copy of staging's
own data, the demo fallback, the first-release path and the saved dump for next time.

**Never put live data on staging.** The live Pi holds student records: you have no access to it,
and its backups must not be emailed, chatted or uploaded (UPDATING.md §8).

On the **staging Pi**, on `main` (its normal state; the script is only on `main`):

- [ ] Make the new release's tag as a **temporary tag that exists only on the staging Pi** (the
      real one comes in step 5, after testing):
      ```bash
      git checkout main && git pull
      git tag v1.2.0 origin/main                   # temporary, staging only - never pushed
      ```
- [ ] Rehearse the update from the previous release (here v1.1.0) to it:
      ```bash
      SOARIN_UPDATE_REMOTE=. scripts/staging-rehearse.sh v1.1.0 v1.2.0
      ```
      (`SOARIN_UPDATE_REMOTE=.` takes the release from this folder instead of downloading it from
      GitHub, where the tag doesn't exist yet.) It asks you to type `staging`, saves staging's
      current data as `backups/before-rehearsal-<date>-<time>.dump`, switches to v1.1.0, **replaces
      all data** with the starting data, starts v1.1.0, and then runs **v1.1.0's own**
      `scripts/update.sh v1.2.0`, exactly what the live Pi will run. Check the notes it prints,
      the backup, and that the footer says **v1.2.0** (without `-dev`).
- [ ] Click through what changed, and do the release's extra steps.
- [ ] **Try `scripts/rollback.sh`** and make sure the previous version comes back (and, for a
      database change, that the data from before the update is there). Then update again:
      `SOARIN_UPDATE_REMOTE=. scripts/update.sh v1.2.0`.
- [ ] The script saved the updated data as `backups/release-v1.2.0.dump`. **Keep it on the
      staging Pi and protect it**: the rehearsal of the *next* release starts from it.
      ```bash
      sudo chown root:root backups/release-v1.2.0.dump && sudo chmod 600 backups/release-v1.2.0.dump
      ```
      The script never overwrites an existing `release-*.dump`: if one is already there, it
      saves the new one next to it as `release-v1.2.0-<date>-<time>.dump`, and you decide which
      to keep. (To keep changes you made while clicking through: `scripts/backup.sh`, then copy
      the newest `backups/soarin-*.dump` to `backups/release-v1.2.0.dump` with `cp -p`.) A
      protected dump can only be read with `sudo`; the script tells you how when it needs one.
- [ ] Afterwards, delete the temporary tag and put staging back on `main`:
      `git tag -d v1.2.0 && git checkout main && git pull && docker compose up -d --build`.
      (Deleting it matters: the real tag from step 5 is a different git object, and git won't
      download a tag over an existing one with the same name.) Staging keeps the rehearsal data;
      for its own data back, `scripts/restore.sh backups/before-rehearsal-<date>-<time>.dump`.

## 5. Tag it and publish (the one step that makes it real)

**Do this on your own computer, not on a Pi.** Pushing a tag needs a GitHub account with push
rights to the repository. The Pis' copies have no GitHub credentials on purpose (they only
download), and must stay that way.

In your own clone, from the merged release commit on `main`:

```bash
git fetch origin
git tag -a v1.2.0 -m "v1.2.0" origin/main     # or the exact commit that was tested
git push origin v1.2.0
```

Then on GitHub: **Releases → Draft a new release** → choose tag `v1.2.0` → title `v1.2.0` →
paste the `CHANGELOG.md` entry → **Publish release**. Everyone watching releases gets an email.

**Never move or delete a tag once pushed.** If a release is wrong, make a new one (v1.2.1).
`update.sh` refuses a tag that changed under it, on purpose.

## 6. Right after tagging: move `main` to the next `-dev` number

So that `main` (and the staging Pi) never shows the release number it has already moved past,
open a small pull request **straight after tagging**:

- [ ] `pom.xml`: our `<version>` becomes the next number you expect, plus `-dev`. Usually the
      next minor version (after `1.2.0` → `1.3.0-dev`); if you already know the next release will
      be a major one (e.g. destructive database changes), use that (`2.0.0-dev`). It's only a
      guess: the release pull request (section 3) sets the real number.
- [ ] Nothing else: no CHANGELOG entry (that's written when releasing).
- [ ] Merge it. Staging's footer then says e.g. "v1.3.0-dev (development build, not a release)".

`-dev` numbers are never tagged. If someone tags a `-dev` commit by mistake, `update.sh` refuses
it ("That is a development version, not a release").

## 7. Tell the person who runs the live Pi

- [ ] If the notes have **extra steps** or **Database change: yes**, message them too. Don't
      rely on the GitHub email alone.
- [ ] Suggest a time outside shop hours.
- [ ] Afterwards, ask them for the version the admin footer shows, and whether the checks in
      UPDATING.md §5 passed.

---

## The first release (v1.0.0)

The pull request for GitHub issue #51 already set `pom.xml` to `1.0.0` and wrote the
`## v1.0.0` entry in `CHANGELOG.md`. To release it:

1. Make sure the other pull requests meant for v1.0.0 are merged, and **update the v1.0.0
   entry** to mention them (`git log --oneline origin/main` since that PR). Replace
   "not released yet" in its heading with the date.
2. Test on staging (section 4). There's no previous release yet, so rehearse from the **commit**
   the live Pi runs (the `git log -1 --oneline` line its owner sends you, e.g. `c2a7de6`):
   ```bash
   git tag v1.0.0 origin/main                  # temporary, as in section 4
   SOARIN_UPDATE_REMOTE=. scripts/staging-rehearse.sh c2a7de6 v1.0.0
   ```
   There's no release dump yet, so it starts from an empty database with demo students, built by
   that old commit's own database changes. That commit has no `update.sh`, so the script follows
   UPDATING.md §3 ("The very first update") exactly: switch to v1.0.0 by hand, then run
   `scripts/update.sh v1.0.0`. Keep the `backups/release-v1.0.0.dump` it saves for v1.1.0's
   rehearsal.
3. Tag and publish `v1.0.0` from your own computer (section 5).
4. Move `main` to the next `-dev` number (section 6), e.g. `2.0.0-dev` if the next release has
   the seasons changes with their destructive database changes.
5. Ask the person who runs the live Pi to follow **UPDATING.md §3, "The very first update"**,
   and to send you the `git log -1 --oneline` line first.

## Later: ready-built images

Today every Pi builds the app itself (10-15 minutes). If that gets painful, CI could publish
ready-built images for each tag, so updating and rolling back take about a minute. That's a
bigger change (a package registry, and a different `docker-compose.yml`) and isn't done yet.
