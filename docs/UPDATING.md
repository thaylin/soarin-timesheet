# Updating the Pi (and going back)

This page is for whoever looks after the shop's **live** Pi (the server that runs the
timesheet). You don't need to know any programming: every step is a command to copy and paste,
and the scripts check everything and stop with a plain message if something isn't right.

> **"Pi" in these docs** means whichever Linux computer runs the timesheet: a Raspberry Pi or
> any other Linux server with Docker. The steps are the same; the few that only apply to a
> Raspberry Pi say **Raspberry Pi only**. (The scripts' messages say "Pi" too, e.g. "This Pi
> is on: ...".)

**Short version:**

```bash
cd /opt/soarin-timesheet
scripts/update.sh v1.2.0      # update to version v1.2.0 (use the number from the release)
scripts/rollback.sh           # if something is wrong afterwards: go back
```

**If an update stops with an error, run `scripts/rollback.sh`. Never "try again" with
`update.sh`.** See [section 4](#4-updating).

---

## Contents

1. [How releases work](#1-how-releases-work)
2. [Before you start](#2-before-you-start)
3. [The very first update (only once)](#3-the-very-first-update-only-once)
4. [Updating](#4-updating)
5. [Checking it worked](#5-checking-it-worked)
6. [Going back (rollback)](#6-going-back-rollback)
7. [If something goes wrong](#7-if-something-goes-wrong)
8. [Privacy: what you may and may not send](#8-privacy-what-you-may-and-may-not-send)
9. [Doing it by hand (without the scripts)](#9-doing-it-by-hand-without-the-scripts)

---

## 1. How releases work

- Each version has a number like **v1.2.0**. The live Pi only ever installs these numbered
  releases. Each one has already run on the team's test Pi ("staging") first.
- **Every release has notes** saying what changed, whether there's a **database change**, and
  whether there are **extra steps**. They're on the repository's **Releases** page on GitHub and
  in the file `CHANGELOG.md` on the Pi (`less CHANGELOG.md`; press `q` to quit).
- **Getting told about new releases:** on the repository's GitHub page click
  **Watch → Custom → Releases → Apply**. You'll get an email with the notes for each release.
  For anything with extra steps, the owner will also message you.
- **What the numbers mean:** the last number going up (v1.2.**1**) means bug fixes; the middle
  one (v1.**3**.0) means new features; the first one (v**2**.0.0) means **read the notes
  carefully**, because there are extra steps or something is removed.
- The Pi **never checks the internet for updates by itself**. It only downloads something
  when you run `scripts/update.sh`.

## 2. Before you start

- [ ] **Pick a time outside shop hours.** The kiosk is down for about a minute at the end,
      and if you need to go back across a database change, anything recorded after the update
      is lost (see [section 6](#6-going-back-rollback)).
- [ ] **Allow up to 30 minutes.** Building the new version takes 10-15 minutes on a Pi. The old
      version keeps working while it builds.
- [ ] **Read the release notes**, especially *Database change* and *Extra steps*.
- [ ] Open a terminal on the Pi (keyboard and screen, or `ssh` from another computer), then go
      to the app's folder:
      ```bash
      cd /opt/soarin-timesheet
      ```
      New installs live in `/opt/soarin-timesheet` ([GO-LIVE step 2](GO-LIVE.md)). A Pi set up
      before that may have it in `~/soarin-timesheet` (`cd ~/soarin-timesheet`), or somewhere
      else: it's the folder with `docker-compose.yml` **and your `.env`** in it. Use that folder
      for every command on this page. Don't clone a second copy: the `.env` and `backups/` are
      in the existing one.
- [ ] **Which version is running now?** Sign in to the admin pages: the version is at the
      bottom of every page, and under **Settings → About this install**. Or on the Pi:
      `git describe --tags --always`.

**Want to see what would happen first?** Add `--dry-run`. It shows the release notes and every
step but changes nothing:

```bash
scripts/update.sh --dry-run v1.2.0
```

## 3. The very first update (only once)

The first time, the Pi still has the old code, which doesn't include `update.sh` yet. So this
once, you switch the code to the release by hand, and the script does the rest.

**Only for a Pi that was installed before releases existed.** A Pi set up from scratch with
[GO-LIVE.md](GO-LIVE.md) (clone into `/opt/soarin-timesheet`, create `.env`, check out a
release) already has `update.sh`: skip this section and use [section 4](#4-updating) from its
first update on. This section never creates or changes `.env`: the existing one keeps working.

1. Send the owner the output of this command, so they know exactly what the Pi ran before:
   ```bash
   git log -1 --oneline
   ```
   (It's one line like `c2a7de6 Merge pull request #52 ...`. It has no student information in it.)
2. Run these, replacing `v1.0.0` with the release the owner told you to install:
   ```bash
   git fetch origin tag v1.0.0 --no-tags
   git checkout --detach v1.0.0
   scripts/update.sh v1.0.0
   ```
   - If `git checkout` says *"Your local changes ... would be overwritten"*, **stop** and send
     the owner that message. Someone changed files on the Pi by hand, and they need to look first.
   - `update.sh` notices the code is already switched, takes the backup, builds, and starts the
     new version, exactly like a normal update. It also remembers what the Pi ran before, so
     `scripts/rollback.sh` can go back to it.
3. Carry on with [5. Checking it worked](#5-checking-it-worked).

From now on, every update is just [section 4](#4-updating).

## 4. Updating

```bash
cd /opt/soarin-timesheet
scripts/update.sh v1.2.0
```

What you'll see, step by step:

1. **Checking and downloading.** It checks the Pi is ready, downloads that one release from
   GitHub and **shows its release notes**, including whether the database changes. Then it asks
   you to type `yes`. Anything else cancels, and nothing has been changed yet.
2. **Backing up the database.** A fresh backup goes into `backups/`, named like
   `pre-update-v1.2.0-20261217-213000.dump`, and its name is printed. That backup is what you'd
   go back to. The nightly backup clean-up never deletes `pre-update-...` files; once a release
   has been running fine for a few weeks you can delete its old one (`rm backups/pre-update-v1.1.0-*`).
3. **Building** (10-15 minutes). The old version keeps working meanwhile. If the build fails,
   the script puts the code back and stops: nothing has changed.
4. **Starting** the new version. If the database changes, that happens here, automatically.
5. **Waiting** until the app says it's ready and the kiosk page answers. Then it prints:
   ```
   Update finished. Soarin Timesheet v1.2.0 is running.
   ```

If it says **STOPPED**, read the lines under it: they say what happened and what to do. See
also [section 7](#7-if-something-goes-wrong).

> ### ⚠️ If the update stops after building (the new version didn't start)
> **Run `scripts/rollback.sh`. Do NOT run `scripts/update.sh` again.**
>
> By then the new version may already have changed the database. `rollback.sh` puts back the
> backup taken **before** the update. Running `update.sh` again can't help, and the script
> refuses to anyway, so it doesn't overwrite that backup with an already-changed one. Then tell
> the owner what the message said.

## 5. Checking it worked

- [ ] On the kiosk computer, the kiosk page shows **Ready** (refresh it if it was open).
      Scan a badge and scan it again to sign back out (or delete that entry afterwards).
- [ ] Sign in to the admin pages. The **version at the bottom** is the one you installed, e.g.
      **v1.2.0**. If it ever says **"-dev ... (development build, not a release)"**, the Pi is
      not on a release: tell the owner (the live Pi should only run releases).
- [ ] Open a couple of pages you use (Students, a report). They look normal.
- [ ] Do any **extra steps** from the release notes.

All good? You're done. You don't need to do anything with the backup: the nightly backups keep
going as usual.

## 6. Going back (rollback)

If something isn't right after an update, go back to the version you had before:

```bash
cd /opt/soarin-timesheet
scripts/rollback.sh
```

It reads which version the last update came from and does one of two things:

- **The update did NOT change the database:** it rebuilds the previous version and starts it.
  **No data is lost.** You type `yes` to confirm.
- **The update DID change the database:** the previous version can't read the updated database,
  so going back means **restoring the backup taken just before the update**.
  **Anything recorded since the update (sign-ins, sign-outs, edits, new students) will no
  longer show in the app.** Because of that, it asks you to type `restore` to confirm. It also
  saves a copy of the data as it is right now first, so nothing is gone for good: the owner
  can help get it back.

Like updating, it takes 10-15 minutes to build, and ends with:

```
Rollback finished. This Pi is back on v1.1.0.
```

Then do the checks in [section 5](#5-checking-it-worked), and tell the owner what went wrong
with the update.

`--dry-run` works here too: `scripts/rollback.sh --dry-run`.

`rollback.sh` undoes **only the last update, once**. To go back further, see
[section 9](#9-doing-it-by-hand-without-the-scripts) or ask the owner.

## 7. If something goes wrong

| What you see | What it means / what to do |
|---|---|
| `STOPPED: Could not download version v1.2.0` | Check the number is typed exactly as in the release (with the `v`), and that the Pi is online. Nothing was changed. |
| `STOPPED: Some of the app's files were changed by hand on this Pi` | Someone edited the app's files on the Pi. Send the owner the list it shows (file names only). Nothing was changed. |
| `STOPPED: v1.1.0 is older than what this Pi has` | You asked for an older version. To undo the last update use `scripts/rollback.sh`. |
| `STOPPED: The backup did not work` | The app probably isn't running. Run `docker compose ps`; if things are stopped, `docker compose up -d`, wait a minute, then try again. |
| `STOPPED: Building v1.2.0 failed` | Nothing was changed; the old version is still running. Tell the owner. |
| `STOPPED: v1.2.0 did not start properly` | **Run `scripts/rollback.sh`** to go back, then tell the owner. **Don't run `update.sh` again.** |
| `STOPPED: v1.2.0 was already installed on this Pi, but the app isn't reporting it as running` | You ran `update.sh` again after it stopped. That's refused on purpose: a second backup would already contain the updated database. Use `scripts/rollback.sh` to go back, or follow the "try starting it again" lines it prints. |
| `docker: permission denied` | Run it again with `sudo` in front, e.g. `sudo scripts/update.sh v1.2.0`, or add yourself to the `docker` group (see the README). |
| Anything else | Don't run more commands. Send the owner the last 20 lines of what the script printed. |

To see the app's own log (useful to the owner):

```bash
docker compose logs --tail 100 app
```

## 8. Privacy: what you may and may not send

The app holds student records, which are protected by law (FERPA). When you ask for help:

- **Never send backup files (`.dump`) or CSV downloads** by email, chat, text or cloud storage.
  They're complete copies of student records. If the owner needs one, they'll collect it in
  person on a USB drive. **This drive now holds the database password (and backups hold student records): keep it locked away, don't leave it in the Pi, and wipe it when no longer needed.**
- **Never send the `.env` file.** It contains the database password.
- **You may send:** the messages the scripts print, the `git log -1 --oneline` line, and the
  output of `docker compose logs --tail 100 app`. The app is built to keep names and student
  IDs out of its log, but **read through the log before sending it**. If you see a name or an
  ID number in it, remove that line first and mention it to the owner.

## 9. Doing it by hand (without the scripts)

The scripts only run these commands, plus a lot of checking. If a script can't be used, these
are the steps it takes. Always work in the app's folder (`cd /opt/soarin-timesheet`, or `~/soarin-timesheet` on older
installs).

**Update by hand** to `v1.2.0`:

```bash
scripts/backup.sh                          # 1. backup; note the file name it prints
git fetch origin tag v1.2.0 --no-tags      # 2. download that release
git checkout --detach v1.2.0               # 3. switch the code to it
docker compose up -d --build               # 4. build (10-15 min) and restart
docker compose logs -f app                 # 5. wait for "Soarin Timesheet version 1.2.0 is ready",
                                           #    then press Ctrl+C
```

**Go back by hand** to an earlier version, e.g. `v1.1.0`:

```bash
git checkout --detach v1.1.0               # 1. switch the code back
docker compose build app                   # 2. build the old version (10-15 min)
# 3a. If the update you're undoing had NO database change:
docker compose up -d
# 3b. If it DID change the database: restore the backup taken just before that update
#     (anything recorded since is lost). It asks you to type "restore", and finishes with
#     "Restore complete." once the app is running again (about a minute).
scripts/restore.sh backups/soarin-20261217-213000.dump
```

The backup taken just before an update with `scripts/update.sh` is
`backups/pre-update-<version>-<date>-<time>.dump`. `backups/update-history.tsv` also lists it
(one line per update: date, previous version, new version, backup file). For updates done by
hand, use the backup you made in step 1 (`ls -lt backups/` lists them newest first).

The staging (test) Pi is different: it follows the newest code rather than releases, using
`git checkout main && git pull && docker compose up -d --build`. **Don't do that on the live
Pi.**
