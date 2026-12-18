# Go-live checklist

Everything to do - in order - to put Soarin Timesheet into real use on the shop's server Pi.
Tick each box as you go (on GitHub you can't tick them, so print this page or copy it into a
note). Each step links to the README section with the details.

> **"Pi" in these docs** means whichever Linux computer runs the timesheet: a Raspberry Pi or
> any other Linux server with Docker. The steps are the same; the few that only apply to a
> Raspberry Pi say **Raspberry Pi only**. (The scripts' messages say "Pi" too, e.g. "This Pi
> is on: ...".)

**Time needed:** about 2 hours the first time, plus installing the certificate on each admin
device (2 minutes each).

**Already running an older version on the Pi?** Do [Updating an existing install](#updating-an-existing-install)
first, then carry on from [5. HTTPS](#5-https-encrypt-the-admin-area) and tick whatever is
already done.

---

## 0. What you need

- [ ] **Server:** Raspberry Pi 4 or 5 with a **64-bit** OS (Raspberry Pi OS 64-bit), **or any
      64-bit Linux server** (x86-64 or ARM64) that can run Docker. 2 GB+ RAM is comfortable;
      1 GB works with the memory cap in step 3.
- [ ] **Raspberry Pi only - storage:** a good SD card (A1/A2 rated) or, better, a USB SSD.
      Everything lives on it. (Another server: its normal disk is fine.)
- [ ] **Router access** (to give the Pi a fixed address), or someone from IT who can do it.
- [ ] **Kiosk computer:** anything with a browser and a screen - often a second Pi. It can be
      the server Pi itself.
- [ ] **USB barcode scanner** in keyboard mode that sends **Enter** after each scan (most do).
- [ ] **A USB drive** for off-Pi backup copies.
- [ ] The roster: student IDs, first and last names, and each student's **years of service** on
      the team (1 = first season; grade level optional). A spreadsheet you can save as CSV is easiest.

## 1. Prepare the server Pi

- [ ] **Raspberry Pi only:** install **Raspberry Pi OS (64-bit)** and boot it. (Another server:
      any up-to-date 64-bit Linux, e.g. Debian or Ubuntu Server.)
- [ ] Set a **strong password** for the Pi user (or use SSH keys) - the Pi holds student records.
      If SSH is on, don't leave the default password.
- [ ] Update it: `sudo apt update && sudo apt full-upgrade -y`, then reboot.
- [ ] **Fixed address:** in the router, add a *DHCP reservation* so the Pi always gets the same IP
      (e.g. `192.168.1.50`). Write it down: ______________________
- [ ] **Clock:** run `timedatectl` and check `System clock synchronized: yes`. If it says no, see
      [Keeping the Pi's clock right](../README.md#keeping-the-pis-clock-right) - every sign-in time
      comes from this clock.
- [ ] Put the Pi somewhere **physically secure** (a locked cabinet or office), on the **staff / shop
      network, not guest Wi-Fi**.

## 2. Install Docker and the app

- [ ] Install Docker ([Running it](../README.md#running-it)):
      ```bash
      curl -fsSL https://get.docker.com | sh
      sudo usermod -aG docker $USER      # then log out and back in
      ```
- [ ] **Download the app (clone the repository).** The Pi needs its own copy of the code from
      GitHub. Make a folder your normal user owns, then clone into it:
      ```bash
      sudo apt install -y git                              # if git isn't installed yet
      sudo mkdir -p /opt/soarin-timesheet
      sudo chown "$USER":"$USER" /opt/soarin-timesheet
      git clone https://github.com/thaylin/soarin-timesheet.git /opt/soarin-timesheet
      ```
- [ ] **Go into that folder.** Every later command in this checklist runs from here:
      ```bash
      cd /opt/soarin-timesheet
      ls .env.example                                      # should print ".env.example"
      ```
- [ ] **Switch to the newest release.** The live Pi only runs releases; the number is at the top
      of [`CHANGELOG.md`](../CHANGELOG.md) and on GitHub's Releases page, e.g. `v1.0.0`:
      ```bash
      git checkout --detach v1.0.0                         # the newest release
      ```
- [ ] On GitHub, click **Watch → Custom → Releases** on the repository, so you get an email
      for each new release ([docs/UPDATING.md](UPDATING.md#1-how-releases-work)).
- [ ] **Create `.env`** (the settings file) with a **long random database password**. It is not
      downloaded: you make it from `.env.example`, which came with the code. It holds secrets, so
      never commit, email or share it:
      ```bash
      cp .env.example .env
      sed -i "s/^POSTGRES_PASSWORD=.*/POSTGRES_PASSWORD=$(openssl rand -hex 24)/" .env
      chmod 600 .env
      ```
- [ ] **Keep a copy of `.env` with your backups** (e.g. on the backup USB drive, step 9).
      Restoring a backup on a new Pi needs this same file.
      **This drive now holds the database password (and backups hold student records): keep it
      locked away, don't leave it in the Pi, and wipe it when no longer needed.**
- [ ] Make sure `.env` has **no** `SPRING_PROFILES_ACTIVE=demo` (that adds fake students).

## 3. Low-memory Pi only (1 GB RAM)

- [ ] `cp docker-compose.override.example.yml docker-compose.override.yml`
      ([details](../README.md#pi-with-only-1-gb-of-ram)). Skip on 2 GB+.

## 4. Start it

- [ ] `docker compose up -d --build` (the first build takes 10-15 minutes on a Pi).
- [ ] `docker compose ps` lists **db**, **app** and **proxy** as running.
- [ ] On another computer, `http://<pi-address>:8080/` shows the kiosk page ("Ready").

## 5. HTTPS: encrypt the admin area

Do this **before** creating any accounts, so even the first password travels encrypted.
Details: [HTTPS for the admin area](../README.md#https-for-the-admin-area).

- [ ] On the Pi: `scripts/setup-https.sh` - it should end with **"HTTPS is ON and working."**
- [ ] Write down the **fingerprint** it prints (first and last few characters are enough):
      ______________________
- [ ] On **your** computer, install the certificate from `http://<pi-address>/soarin-https.crt`
      ([steps per device](../README.md#installing-the-certificate-on-a-device)). On Windows choose
      **Trusted Root Certification Authorities** - not "automatically select".
- [ ] Restart the browser, open **`https://<pi-address>/admin`** (no `:8080`!) - padlock, no warning.
- [ ] Using the admin area **on a Raspberry Pi** (the server Pi itself, or a Pi as an admin
      computer)? Chromium there needs the certificate too: run
      `scripts/trust-https-on-this-pi.sh` as the normal desktop user, not with sudo
      ([Raspberry Pi steps](../README.md#installing-the-certificate-on-a-device)). On the server Pi,
      test with its network address, not `localhost`. A kiosk-only Pi doesn't need it.

## 6. Accounts

- [ ] At `https://<pi-address>/admin`, create the **first admin account** straight away (whoever
      opens it first gets to create it). Password: 12+ characters, kept somewhere safe.
- [ ] **Accounts → Add account** for every other adult - **one account per person**, never shared.
      Coaches/teachers who manage things: **Admin**. Others who only need to look: **Mentor**
      (read-only, can't download exports).
- [ ] Make sure **at least two people** have Admin accounts (so a forgotten password isn't a lock-out).
- [ ] Each of them installs the certificate on the devices they'll use (step 5).

## 7. Set up the season and roster

- [ ] **Groups → Add group** for each group (e.g. Build, Programming). Groups have no hours.
- [ ] **Settings → Team and banner:** team name, FIRST team number, and optionally the logo and
      banner colours ([details](../README.md#team-name-logo-and-colours)). Check the kiosk shows them.
- [ ] **Settings → Seasons:** add the current season (and the next, if you know it): name, type
      (Off-season or Competition), dates and **required hours by years of service**
      ([Groups and the season](../README.md#groups-and-the-season)).
- [ ] **Settings:** decide the two kiosk switches -
  - [ ] *Show season progress on the kiosk* (off by default; anyone nearby can see it).
  - [ ] *Sign in by typing a full name* (on by default; turn off if badges are always available -
        see [Signing in by name](../README.md#signing-in-by-name)).
- [ ] **Students:** add the roster - **Import CSV** for a spreadsheet
      ([format](../README.md#importing-a-roster-from-csv)), or **Add student → Save and add another**
      to scan badges one after another.
- [ ] Tick each student's **groups** (on their Edit page, or Groups → Members).
- [ ] **Mentors → Add mentor** for adults who'll scan in at the kiosk (if you track mentor time).
- [ ] **Forms → Manage forms** - add the forms you track (Safety Quiz, Consent and Release, ...).

## 8. The kiosk computer

Details: [Setting up the kiosk computer](../README.md#setting-up-the-kiosk-computer).

- [ ] Plug in the barcode scanner; scanning into a text editor should type the ID and a new line.
- [ ] On the kiosk computer, logged in as its normal desktop user:
      ```bash
      curl -fsSL https://raw.githubusercontent.com/thaylin/soarin-timesheet/main/scripts/setup-kiosk-autostart.sh -o setup-kiosk.sh
      bash setup-kiosk.sh --no-blank http://<pi-address>:8080/
      ```
- [ ] Reboot it: the kiosk opens full-screen by itself. (The kiosk needs **no** certificate.)

## 9. Backups

Details: [Backups and restore](../README.md#backups-and-restore).

- [ ] Run `scripts/backup.sh` once by hand - it should say **"Backup OK"**.
- [ ] Nightly backups: `crontab -e` and add (use your real folder path):
      ```cron
      30 2 * * * cd /opt/soarin-timesheet && scripts/backup.sh >> backups/backup.log 2>&1
      ```
      (The user must be in the `docker` group - step 2 - or put it in `sudo crontab -e` instead.)
- [ ] Next morning: `tail backups/backup.log` shows last night's "Backup OK".
- [ ] Decide who copies backups **off the Pi** to the USB drive, and how often (weekly is good):
      `rsync -a backups/ /media/<user>/<USB-NAME>/soarin/` (plus `cp .env` there, as above).
      **This drive now holds the database password (and backups hold student records): keep it
      locked away, don't leave it in the Pi, and wipe it when no longer needed.**
- [ ] **Test a restore** once (on a spare computer if possible -
      [Testing your backups](../README.md#testing-your-backups)).

## 10. Dry run before the first real session

- [ ] Scan a badge → **green "Signed IN"**, first name + last initial, today's hours.
- [ ] Scan again straight away → **amber "Already signed in"** (the 60-second rule).
- [ ] After a minute, scan → **blue "Signed OUT"**.
- [ ] Scan a badge that isn't on the roster → **red "Not recognized"**.
- [ ] Type a student's full name (if name entry is on) → "Signed IN", and their timesheet shows **by name**.
- [ ] **Timesheets** shows the test entries; **Reports → Team time → Download CSV** opens in Excel.
- [ ] The next day: anyone left signed in was signed out at midnight and appears under
      **Timesheets → Needs review**.
- [ ] Delete the test entries (student's **Timesheet → Delete**, with a reason).

## 11. Security and privacy check

- [ ] **No port forwarding** to the Pi on the router - the app is for the shop network only.
- [ ] Admins sign in only at `https://...` (plain `http://...:8080/admin` redirects there anyway).
- [ ] Nobody shares accounts; when an adult leaves, **Accounts → Deactivate** their account.
- [ ] When a student leaves: **Deactivate** them. Their history is kept and their profile picture
      is deleted automatically.
- [ ] Ask the school's **privacy / FERPA contact** to read
      [Privacy and FERPA](../README.md#privacy-and-ferpa) and agree to it - especially the two kiosk
      switches, kiosk notices, profile pictures, and how long to keep records of students who leave.
- [ ] Put a monthly reminder to update the Pi: `sudo apt update && sudo apt full-upgrade -y`.

## Sign-off

| Item | Done by | Date |
|---|---|---|
| Pi set up, fixed address, clock OK | | |
| App running, HTTPS on | | |
| Admin accounts created (2+ admins) | | |
| Season, groups, roster, forms entered | | |
| Kiosk computer working | | |
| Nightly backups running, restore tested | | |
| Dry run passed | | |
| Privacy contact has reviewed | | |

---

## Updating an existing install

Follow **[docs/UPDATING.md](UPDATING.md)**. In short, outside shop hours:

- [ ] Read the release notes (GitHub Releases page or [`CHANGELOG.md`](../CHANGELOG.md)),
      especially *Database change* and *Extra steps*.
- [ ] `cd /opt/soarin-timesheet` (or wherever it was cloned, e.g. `~/soarin-timesheet` on older installs)
- [ ] **First time only** (the Pi was installed before releases existed): send the owner the
      output of `git log -1 --oneline`, then follow
      [UPDATING.md §3](UPDATING.md#3-the-very-first-update-only-once).
- [ ] Otherwise: `scripts/update.sh v1.2.0` (the release's number). It backs up the database,
      builds the new version (10-15 minutes, the old one keeps running), starts it and checks it.
- [ ] The admin footer shows the new version; the kiosk page shows **Ready**.
- [ ] Something wrong? `scripts/rollback.sh` goes back. If the release changed the database, that
      restores the backup taken just before the update.

Never send backup files (`.dump`) or CSV downloads by email or chat; read
`docker compose logs --tail 100 app` before sending it to anyone
([UPDATING.md §8](UPDATING.md#8-privacy-what-you-may-and-may-not-send)).
