# Soarin Timesheet

A shop time log for the Soarin student robotics/shop team. Students scan their school ID
badge at a kiosk to sign in and out; the app records when they were in the shop.

It runs entirely on a Raspberry Pi (or any Linux server with Docker) on the shop's local
network. There are **no cloud services, no internet exposure and no external sign-in**.

> **"Pi" in these docs** means whichever Linux computer runs the timesheet: a Raspberry Pi or
> any other Linux server with Docker. The steps are the same; the few that only apply to a
> Raspberry Pi say **Raspberry Pi only**. (The scripts' messages say "Pi" too, e.g. "This Pi
> is on: ...".)

- **Stack:** Java 21, Spring Boot 3.5, PostgreSQL 16, Flyway migrations, Docker Compose
- **Runs on:** Raspberry Pi 4/5 with a 64-bit OS (ARM64) and any x86-64 machine
- **Feature list / roadmap:** [`key-features.md`](key-features.md)
- **Setting up the real shop Pi?** Follow the tick-box [`docs/GO-LIVE.md`](docs/GO-LIVE.md) checklist.
- **Updating a Pi or going back a version?** [`docs/UPDATING.md`](docs/UPDATING.md) (`scripts/update.sh v1.2.0`).
  What changed in each version: [`CHANGELOG.md`](CHANGELOG.md). Making a release: [`docs/RELEASING.md`](docs/RELEASING.md).
- **New to the code?** Read [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) next.

---

## Contents

1. [What works today](#what-works-today)
2. [Running it](#running-it)
3. [HTTPS for the admin area](#https-for-the-admin-area) - encrypting passwords and student data on the network
4. [Signing in by name](#signing-in-by-name) - for anyone without their badge
5. [Setting up the kiosk computer](#setting-up-the-kiosk-computer)
6. [The admin area](#the-admin-area) - first-time setup, students, mentors, groups & season, forms, timesheets, reports, team name/logo/colours, accounts
7. [Backups and restore](#backups-and-restore)
8. [Keeping the Pi's clock right](#keeping-the-pis-clock-right)
9. [Privacy and FERPA](#privacy-and-ferpa)
10. [Configuration reference](#configuration-reference)
11. [Development](#development)
12. [Troubleshooting](#troubleshooting)

---

## What works today

**The kiosk** (public, at `/`) and **the admin area** (password protected, at `/admin`).

| Feature | How it behaves |
|---|---|
| **HTTPS** | The admin area is encrypted (`https://<pi-address>/admin`) once set up with one script; admin pages are never served over plain HTTP after that. The kiosk keeps working unchanged. See [HTTPS for the admin area](#https-for-the-admin-area). |
| **Admin area** | Each adult has their own login - **admin** (full access) or **mentor** (read-only). Add, edit, search, deactivate and reactivate students; import a roster from a CSV file; manage accounts and passwords. See [The admin area](#the-admin-area). |
| **Timesheet review & corrections** | Fix or confirm midnight auto sign-outs, see who's in the shop, view any student's hours by day, add missed entries, edit or delete entries. Every change records a reason, the admin and the before/after times. See [Timesheets](#timesheets). |
| **Reports & CSV export** | Team time, daily attendance, team roster and individual time for any date range, each downloadable as a CSV for Excel / Google Sheets. See [Reports](#reports). |
| **Seasons & required hours** | A list of seasons (Off-season / Competition) with required shop hours by years of service ("year 1: 20 h; year 2 and up: 40 h"); years of service is frozen per season. Groups (e.g. Build, Programming) describe the team. **Required shop time** report shows met / on track / behind / years of service not set. Optional kiosk line showing a student's season progress (off by default). See [Groups and the season](#groups-and-the-season). |
| **Competition qualification** | Admin-only report: who did the off-season hours to take part in the competition season (Qualified / Not qualified / In progress / New member: needs a decision), with recorded "may compete" decisions. See [Competition qualification](#competition-qualification). |
| **Forms tracking** | Kinds of form (Shop Safety Quiz, Consent and Release, Photo Release...) and a grid of every student × every form with checkboxes for quick entry, filters, and CSV export. See [Forms](#forms). |
| **Mentor time** | Mentors scan their own badge at the kiosk; their hours appear in **Reports → Mentor time**, kept separate from every student list and report. See [Mentors](#mentors-who-scan-in). |
| **Kiosk notices** | Leave a short message for one student or mentor ("Please see Mr. Lee before starting"); the kiosk shows it when they sign in. Optional *show once* and *show until* date. See [Kiosk notices](#kiosk-notices). |
| **Team name, logo and colours** | **Admin → Settings → Team and banner**: the team name (always shown in capitals, e.g. "SOARIN"), FIRST team number, a small logo and the banner colours. Used in the kiosk heading, the admin top bar and browser tab titles, so the app can be handed to another team. See [Team name, logo and colours](#team-name-logo-and-colours). |
| **Profile pictures** | Admins can add a photo to a student or mentor (edit page → Profile picture). Shown only to admins - in the lists, on the edit page and on the timesheet - to help put faces to names. Shrunk to 400 px with phone location data removed. Never on the kiosk or to mentor logins. See [Profile pictures](#profile-pictures). |
| **Scan to sign in/out** | Scan a badge (or type the ID and press Enter). The first scan signs you in, the next scan signs you out, and so on. |
| **No badge? Type your name** | Type your first and last name ("Ada Lovelace") and press Enter. Works only for an exact, unique match, with no suggestions; shows just "Signed IN/OUT" and "Ada L."; marked **by name** on the timesheet. Admins can switch it off. See [Signing in by name](#signing-in-by-name). |
| **Big, clear confirmation** | The screen turns green (signed in), blue (signed out), amber (repeat scan) or red (problem) and shows the first name + last initial and today's hours (plus, if an admin turned it on, their season progress, and on sign-in any notice an admin left for them). It resets for the next person after 5 seconds. |
| **Repeat-scan protection** | A second scan of the same badge within 60 seconds is ignored and shows "already signed in/out", so a double beep can't sign you straight back out. The result screen counts down when the next scan will count ("Your next scan counts in 45 seconds."). |
| **Unknown IDs** | Clear "ID not recognized" message. Nothing is recorded. |
| **Auto sign-out at midnight** | Anyone still signed in at midnight is signed out automatically at exactly midnight, and that entry is flagged `needs_review` so an admin can fix the real time later. |
| **Shop day = midnight to midnight, New York time** | All "today" calculations use America/New_York and handle EST/EDT changes. Timestamps are stored as exact UTC instants. |

Everything in [`key-features.md`](key-features.md) is now built, including the optional
profile pictures.

---

## Running it

> **Setting up the real shop Pi? Start here: [`docs/GO-LIVE.md`](docs/GO-LIVE.md).** It's a
> tick-box checklist with every step in order. This section is the short version.

Everything below is typed in a terminal **on the Pi** (keyboard and screen, or `ssh` from
another computer).

**1. Install Docker** with the Compose plugin. On Raspberry Pi OS (64-bit), and also on Debian
or Ubuntu servers:

```bash
curl -fsSL https://get.docker.com | sh
sudo usermod -aG docker $USER    # then log out and back in
```

**2. Download the app (clone this repository).** The Pi needs its own copy of the code from
GitHub: nothing else installs it. We keep it in `/opt/soarin-timesheet` (the staging Pi uses
the same place):

```bash
sudo apt install -y git                                   # if git isn't installed yet
sudo mkdir -p /opt/soarin-timesheet
sudo chown "$USER":"$USER" /opt/soarin-timesheet          # so your normal user owns the folder
git clone https://github.com/thaylin/soarin-timesheet.git /opt/soarin-timesheet
cd /opt/soarin-timesheet                                  # every command from here on runs in this folder
```

On the **live Pi**, switch to the newest release (the number at the top of
[`CHANGELOG.md`](CHANGELOG.md), e.g. `v1.0.0`) with `git checkout --detach v1.0.0`; later
updates use `scripts/update.sh` ([`docs/UPDATING.md`](docs/UPDATING.md)). A test Pi can stay on
`main`.

**3. Create the settings file `.env`** from the example that came with the code:

```bash
cp .env.example .env
nano .env                         # set POSTGRES_PASSWORD to something long and random
chmod 600 .env                    # only your user can read it
```

> **About `.env`:** it is **not downloaded from anywhere**. You make it on the Pi by copying
> `.env.example` (which is in the folder you just cloned) and filling in your own values. It
> holds **secrets**, above all the database password, so it is **never committed to GitHub and
> never sent by email or chat**. Keep a copy **together with your backups**: restoring a backup
> on a new Pi needs the same `.env` (see [Moving to a new Pi](#moving-to-a-new-pi)).
> If that copy is on a USB drive: **This drive now holds the database password (and backups hold student records): keep it locked away, don't leave it in the Pi, and wipe it when no longer needed.**

**4. Start it:**

```bash
docker compose up -d --build      # first build takes 10-15 minutes on a Pi
```

Open **http://&lt;pi-address&gt;:8080/** in a browser. That's the kiosk.

Then, straight away:

1. **Turn on HTTPS** so passwords are encrypted: `scripts/setup-https.sh` (see
   [HTTPS for the admin area](#https-for-the-admin-area)).
2. **Open https://&lt;pi-address&gt;/admin and create the first admin account** (see
   [First-time setup](#first-time-setup)). Until you do, anyone on the network could.

Useful commands:

```bash
docker compose ps                 # is everything running?
docker compose logs -f app        # watch the app's log
docker compose restart app        # restart just the app
docker compose down               # stop everything (data is kept)
scripts/update.sh v1.2.0          # update to a released version (docs/UPDATING.md)
scripts/rollback.sh               # undo the last update
```

**Versions and updates:** each release has a number like `v1.2.0` and notes in
[`CHANGELOG.md`](CHANGELOG.md). The live Pi installs only releases, with `scripts/update.sh`
([`docs/UPDATING.md`](docs/UPDATING.md)), which backs up, rebuilds, waits until the app is up and
stops with a clear message if anything fails. A test ("staging") Pi can follow the newest code
instead: `git checkout main && git pull && docker compose up -d --build`. The running version is
shown at the bottom of every admin page and under Settings (never on the kiosk). The Pi never
checks the internet for updates by itself.

Data lives in the Docker volume `pgdata`, so it survives restarts, rebuilds and
`docker compose down`. **`docker compose down -v` deletes the volume and all data - don't.**

All three containers (`db` = PostgreSQL, `app` = this app, `proxy` = Caddy for HTTPS) have
`restart: unless-stopped`, so they come back automatically after the Pi reboots.

### Pi with only 1 GB of RAM

If the server Pi has 1 GB of RAM (especially with its desktop in use), cap Java's memory:

```bash
cp docker-compose.override.example.yml docker-compose.override.yml
docker compose up -d
```

`docker-compose.override.yml` is merged automatically by docker compose and is git-ignored,
so it's per-machine and survives `git pull`. The example file explains each setting. Delete it
and run `docker compose up -d` to undo. Not needed on a 4 GB+ Pi.

### Trying it with fake students

Set `SPRING_PROFILES_ACTIVE=demo` in `.env` and run `docker compose up -d`. If the roster is
empty, three fake students are added with IDs `DEMO-1001`, `DEMO-1002` and `DEMO-1003`.
Don't use the demo profile on the real kiosk.

---

## HTTPS for the admin area

Without HTTPS, admin passwords and student data cross the shop network as plain text that
anyone on the same network could capture. With it, they're encrypted.

**How it works.** A small web server, [Caddy](https://caddyserver.com/), runs in front of the app
(the `proxy` container, configured in [`proxy/Caddyfile`](proxy/Caddyfile)). The shop has no
public domain name, so instead of a normal certificate Caddy runs its own little *certificate
authority* on the Pi. Each device admins use installs that authority's certificate **once**, and
from then on the browser trusts the site (padlock, no warnings).

| Address | What it is |
|---|---|
| `https://<pi-address>/admin` | the admin area, encrypted |
| `http://<pi-address>:8080/` | the kiosk - **unchanged**, so the kiosk computer needs nothing new |
| `http://<pi-address>:8080/admin`, `http://<pi-address>/...` | redirect to the HTTPS address |
| `http://<pi-address>/soarin-https.crt` | download the certificate to install on admin devices |

### Turning it on

1. Give the Pi a **fixed address** - in the router's settings, a "DHCP reservation" for the Pi.
   The certificate is made for one address; if the address changes, browsers will complain until
   you run the script again.
2. On the Pi, in the app folder:

   ```bash
   scripts/setup-https.sh                 # uses the Pi's current IP address
   scripts/setup-https.sh 192.168.1.50    # ...or say which address/name people use
   ```

   It saves the address as `HTTPS_ADDRESS` in `.env`, restarts the proxy, checks HTTPS works,
   and prints the certificate's **fingerprint** and the next steps. Run it again any time
   (e.g. after an address change). `scripts/setup-https.sh --off` switches back to plain HTTP.
3. Install the certificate on every computer, phone or tablet that admins and mentors use
   (below). The kiosk computer doesn't need it.

Until step 2 is done, everything works exactly as it did before HTTPS existed (admin area on
`http://<pi-address>:8080/admin`), so updating a Pi can't lock anyone out.

### Installing the certificate on a device

On the device, open **http://&lt;pi-address&gt;/soarin-https.crt** to download it. If you want
to be sure it really came from your Pi, compare its SHA-256 fingerprint with the one the setup
script printed (on the Pi: `openssl x509 -in soarin-https.crt -noout -fingerprint -sha256`).
It appears as **"Caddy Local Authority"**.

- **Windows (Chrome, Edge):** double-click the file → **Install Certificate** → *Current User* →
  *Place all certificates in the following store* → **Browse** → **Trusted Root Certification
  Authorities** → Next → Finish → **Yes** to the security warning. Close **every** browser window
  and reopen it.
  **Don't** pick *Automatically select the certificate store* (what right-click → Install
  suggests): Windows then files it under *Intermediate* authorities, which browsers ignore for
  this. Or do it in one PowerShell command (Windows still asks you to confirm):
  `Import-Certificate -FilePath "$env:USERPROFILE\Downloads\soarin-https.crt" -CertStoreLocation Cert:\CurrentUser\Root`
- **Mac (Safari, Chrome):** double-click the file (it opens Keychain Access) → find *Caddy Local
  Authority* in the **login** keychain → double-click it → **Trust** → *When using this
  certificate:* **Always Trust** → close the window and enter your Mac password.
- **iPhone / iPad:** open the link in **Safari** → **Allow** → open **Settings** → *Profile
  Downloaded* → **Install**. Then **Settings → General → About → Certificate Trust Settings** and
  switch on *Caddy Local Authority*. (Both steps are needed.)
- **Android:** **Settings** → search for **"CA certificate"** (usually *Security → More security
  settings → Encryption & credentials → Install a certificate → CA certificate*) → **Install
  anyway** → choose the downloaded file. The menu names vary by phone maker.
- **Raspberry Pi (Chromium)** - the server Pi itself, or a Pi used as an admin computer or kiosk.
  Easiest: in the app folder, as the **normal desktop user (not with sudo)**:
  `scripts/trust-https-on-this-pi.sh` on the server Pi, or
  `scripts/trust-https-on-this-pi.sh <server-pi-address>` on another Pi (copy the `scripts` folder
  over, or `git clone` the app there). It prints the fingerprint to compare, adds the certificate to
  Chromium's list and the system list, and `--remove` undoes it. By hand, the same steps:

  ```bash
  # 1. Get the certificate. On the server Pi it's already in the app folder (setup-https.sh saved it).
  curl -fsS -o soarin-https.crt http://<server-pi-address>/soarin-https.crt
  openssl x509 -in soarin-https.crt -noout -fingerprint -sha256   # compare with setup-https.sh's output

  # 2. Chromium - as the normal desktop user, NOT with sudo. Chromium on Linux uses its own
  #    per-user certificate list in ~/.pki/nssdb, not the system one.
  sudo apt install -y libnss3-tools
  mkdir -p ~/.pki/nssdb
  certutil -d sql:$HOME/.pki/nssdb -A -t "C,," -n "Soarin HTTPS" -i soarin-https.crt
  certutil -d sql:$HOME/.pki/nssdb -L | grep "Soarin HTTPS"      # check it's there

  # 3. Command-line tools (curl, scripts) - the system-wide list.
  sudo cp soarin-https.crt /usr/local/share/ca-certificates/soarin-https.crt
  sudo update-ca-certificates
  ```

  Then close **all** Chromium windows and reopen it. (Point-and-click alternative for step 2:
  Chromium → **Settings → Privacy and security → Security → Manage certificates → Authorities →
  Import** → pick the file → tick *Trust this certificate for identifying websites*.) Firefox, if
  installed, keeps its own list - see the Firefox entry below.
  **On the server Pi itself**, test with its network address (`https://192.168.x.x/admin`), not
  `localhost`: the certificate is made for the address in `HTTPS_ADDRESS`.
  **A kiosk-only Pi doesn't need this** - the kiosk stays on plain `http://<pi>:8080/`. It's only
  needed if someone opens the admin area in that Pi's browser (or the kiosk is moved to HTTPS). The
  kiosk launcher (`setup-kiosk-autostart.sh`) uses its own Chromium profile folder, but Chromium
  still reads trusted certificates from `~/.pki/nssdb`, so doing this as the kiosk's desktop user
  covers the kiosk browser too.
  **To remove it later:** `scripts/trust-https-on-this-pi.sh --remove`, or by hand
  `certutil -d sql:$HOME/.pki/nssdb -D -n "Soarin HTTPS"` and
  `sudo rm /usr/local/share/ca-certificates/soarin-https.crt && sudo update-ca-certificates --fresh`.
- **Chromebook:** **Settings → Privacy and security → Security → Manage certificates →
  Authorities → Import** → choose the file → tick *Trust this certificate for identifying
  websites* → OK.
- **Firefox (any computer):** Firefox may keep its own list: **Settings → Privacy & Security →
  Certificates → View Certificates → Authorities → Import** → tick *Trust this CA to identify
  websites*.

Then open `https://<pi-address>/admin` - there should be a padlock and no warning. **No `:8080`**
in an `https://` address: port 8080 is the plain-HTTP kiosk port, and `https://<pi-address>:8080`
fails with a "protocol error" (`ERR_SSL_PROTOCOL_ERROR`). Old `http://<pi-address>:8080/admin`
bookmarks are fine - they redirect to the right address by themselves.

Only install a certificate you got from your own Pi: a trusted certificate authority can vouch
for *any* website on that device. Caddy's authority only ever signs certificates for this Pi, and
its private key never leaves the Pi (it's in the Docker volume `caddy_data`). To remove trust
later, delete *Caddy Local Authority* from the same place you installed it.

### Good to know

- **Keep the `caddy_data` volume.** It holds the certificate authority. If it's deleted (e.g.
  `docker compose down -v`, or setting up a new Pi), Caddy makes a new one and every device has to
  install the new certificate. Certificates renew automatically; nothing to do yearly.
- **Moving to a new Pi:** run `scripts/setup-https.sh` there and re-install the certificate on
  admin devices (or copy the `caddy_data` volume across to avoid that).
- **Why is the kiosk still plain HTTP?** So kiosk computers keep working without installing
  anything, and because the kiosk exchanges very little (a badge number, and back a first name +
  last initial). It can be moved to HTTPS later by installing the certificate on the kiosk
  computer and pointing it at `https://<pi-address>/`.
- Ports **80** and **443** on the Pi are now used by the proxy. If something else on the Pi
  already uses them, `docker compose up` reports "port is already allocated".

---

## Signing in by name

Forgot your badge? At the kiosk, type your **first and last name** exactly as the team has it
(e.g. `Ada Lovelace`) and press Enter. Capitals and extra spaces don't matter.

It's built so the kiosk never shows who else is on the team (see
[Privacy and FERPA](#privacy-and-ferpa)):

- **No suggestions, no lists, no partial matches.** It works only if exactly one active person
  has that full name. If there's nobody - or two people with the same name - it just says
  "Name not recognized - please scan your badge or type your ID", the same either way. (Two
  people with the same name need to use their badge or ID.)
- **It shows only "Signed IN / OUT" and "Ada L."** - not today's hours, season progress or their
  kiosk notice, because whoever is typing might not be Ada. (A "show once" notice waits for her
  next badge scan.)
- **Admins can see it:** the timesheet marks these sign-ins and sign-outs **by name**, and so does
  **Timesheets → Signed in right now**. If friends start signing each other in, that's where it
  shows up.
- **On by default.** Turn it off (or back on) in **Admin → Settings → Sign in by typing a full
  name**. When it's off, typing a name says "Signing in by name is turned off".
- A single word (just "Ada") is treated as an ID, so it won't match a name.

---

## Setting up the kiosk computer

The kiosk is usually a separate computer (e.g. a second Raspberry Pi with a monitor and a
barcode scanner) that just shows the kiosk page from the server Pi. It can also be the server
Pi itself.

1. **Barcode scanner:** use a USB scanner in its default "keyboard" (HID) mode, configured to
   send **Enter** after each scan (most do by default). The page keeps the input box focused,
   so scans always land in the right place.
2. **Open the kiosk full-screen automatically at login.** On the kiosk computer, logged in as
   its normal desktop user (not root), run
   [`scripts/setup-kiosk-autostart.sh`](scripts/setup-kiosk-autostart.sh) with the server's
   address. No copy of the repository there? Download just the script:
   ```bash
   curl -fsSL https://raw.githubusercontent.com/thaylin/soarin-timesheet/main/scripts/setup-kiosk-autostart.sh -o setup-kiosk.sh
   bash setup-kiosk.sh --no-blank http://<server-pi-address>:8080/
   ```
   Then log out and back in (or reboot). What it does:
   - Adds a standard login item (`~/.config/autostart/soarin-kiosk.desktop`) that works on
     Raspberry Pi OS's Wayland (labwc) and X11 desktops. Don't use `~/.config/labwc/autostart`
     yourself - creating it makes labwc skip the system one, so the taskbar disappears.
   - At login, waits up to 3 minutes for the server to answer (handy after a power cut), then
     opens Chromium in kiosk mode, **incognito**, with its own private profile. Nothing typed
     at the kiosk (student IDs) is remembered.
   - `--no-blank` also turns off screen blanking (asks for the sudo password once).
   - **Alt+F4** closes the kiosk until the next login, if you need the desktop.
   - **Undo:** `bash setup-kiosk.sh --remove`.
3. Test: scan a badge, check the name and colour, scan again after a minute to sign out.

---

## The admin area

Open **https://&lt;pi-address&gt;/admin** (or, before [HTTPS](#https-for-the-admin-area) is set up,
http://&lt;pi-address&gt;:8080/admin) from any computer on the shop network. There's
deliberately no link to it from the kiosk screen.

**Kiosk** in the top bar is the way back: it asks you to tick "Sign me out of the admin area and
open the kiosk", then signs you out and shows the kiosk - so a shop computer is never left signed
in. Opening the kiosk page any other way while signed in (typing its address, a bookmark, the Back
button) signs you out too. (One exception: once HTTPS is on, a visit to the plain
`http://<pi-address>:8080/` kiosk address can't see your admin sign-in, so it can't end it - use
the Kiosk link, or sign out first.)

### First-time setup

The very first time anyone opens `/admin`, a **one-time setup screen** asks them to create the
first admin account (username, display name, password of at least 12 characters). As soon as
that account exists the setup screen is gone for good, and everyone else must sign in.

> **Do this right after installing.** Until the first account exists, whoever opens `/admin`
> first gets to create it.

Forgot the only admin password and nobody else can reset it? See
[Troubleshooting](#troubleshooting).

### Students

**Students** in the top bar lists the roster (active students by default). From there you can:

- **Search** by first name, last name, full name or student ID; switch between Active,
  Inactive and All. The list's **Groups** column shows which groups each student is in. Tick
  **Years of service not set** to list only the students whose years of service still needs
  filling in (a reminder above the list says how many active students that is).
- **Add student** - student ID (as printed on the badge), first and last name, **years of
  service** (starts at 1) and an optional **grade level**. IDs are stored upper-case and must be
  unique. The cursor starts in the ID box, so you can just **scan the badge** with a barcode
  scanner (it jumps to First name by itself).
- **Adding a lot at once** (e.g. the start of a season): click **Save and add another**. You come
  straight back to an empty form - cursor in the ID box - with a "✔ Added ..." message, and the
  years of service, grade level and groups are kept. Then it's just: scan, type the name, press
  Enter, repeat.
  **Save and finish** when you're done. (For a whole roster from a spreadsheet, the CSV import
  below is quicker.)
- **Edit** - fix names, or change the student ID when a badge is replaced. Their time history
  stays attached.
- **Deactivate / Reactivate** (on the edit page) - a deactivated badge shows "ID not recognized"
  at the kiosk. History is kept; nobody is ever deleted.

#### Years of service and grade level

- **Years of service** is how many seasons a student has been on the team, *counting the
  current one*: **1 = their first season**. Allowed values are 1-12, or **Not set**. Admins set it;
  the app never works it out by itself. (Required hours will be based on it.)
- **Grade level** is Freshman, Sophomore, Junior or Senior, or blank. It's optional.
- **Once a year, press Students → Advance years of service.** It adds 1 to every *active
  student's* years of service. Mentors, inactive students and anyone "Not set" are left alone, and
  grade levels are never changed. The page shows when it was last pressed and by whom, warns you
  if that was in the last 6 months, and has an **Undo last advance** button that subtracts 1 from
  exactly the students that press changed.
  **Press it before adding the new season's members**, or the newcomers go from 1 to 2 as well.
- **Grade levels** are updated by hand on each student's Edit page, or in bulk: download the
  roster CSV (Reports → Roster), change the `grade_level` column in a spreadsheet, and import it
  again (below).
- **Updating from before v2.0.0:** graduation year no longer exists. The update guessed each
  student's grade level once from their graduation year (for 2026-27: class of 2027 = Senior,
  2028 = Junior, 2029 = Sophomore, 2030 = Freshman; anything else blank) and left every existing
  student's years of service **Not set**. Fill them in afterwards (tick *Years of service not set*
  on the Students list, or use the CSV import).

### Importing a roster from CSV

**Students → Import CSV** accepts a file like this (download an example from that page):

```csv
student_number,first_name,last_name,years_of_service,grade_level
123456,Ada,Lovelace,3,Senior
A-778,Grace,Hopper,1,
```

- Save from Excel/Google Sheets as CSV. Header names are case-insensitive and column order
  doesn't matter; `years_of_service` (1-12) and `grade_level` (Freshman, Sophomore, Junior,
  Senior) are optional. It's the same layout as the **Roster** report's CSV, so you can download
  the roster, edit it and import it back.
- A new student with an empty `years_of_service` starts at 1.
- An existing student ID updates that student's name, and their years of service / grade level
  **where the cell has a value** (an empty cell keeps what's saved), and reactivates them.
  Students not in the file are left alone.
- Files with the old `graduation_year` column are refused with a message saying so.
- **All or nothing:** if any row has a problem, nothing is imported and you get a list of
  problems by line number.
- The file is a student record - delete your copy afterwards.

`scripts/import-students.sh roster.csv` does the same from the Pi's command line (same rules,
but the five columns must be in exactly the order shown above).

### Timesheets

**Timesheets** in the top bar shows:

- **Needs review** - students who were still signed in at midnight and were signed out
  automatically, so the real time they left is unknown. **Fix** opens the entry so you can
  set the real sign-out time; **Confirm** accepts it as recorded (with an optional note).
- **Signed in right now** - who's in the shop. **by name** means they typed their name at the
  kiosk instead of scanning (see [Signing in by name](#signing-in-by-name)).

Each student also has a **Timesheet** page (from the Students list or their edit page):

- Entries grouped by day, newest first, with day totals and a total for the chosen date range
  (default: the last 14 days; up to 92 days). An entry that crosses midnight is split between
  the two days, the same way the kiosk counts "today's hours".
- **Add missed entry** - for a visit they didn't scan for (forgot their badge).
- **Edit** - change sign-in / sign-out times. Today's open entry can be left without a
  sign-out (they're still here).
- **Delete** - only for entries recorded by mistake (e.g. someone scanned the wrong badge).
- **by name** next to a time = that sign-in or sign-out was done by typing their name at the
  kiosk, not with the badge. Worth a look if you suspect someone is signing in a friend.
- **Change history** - every admin change to this student's time.

Rules, so the hours stay trustworthy:

- Times are entered in New York time. Sign-out must be after sign-in, nothing can be in the
  future, one entry can't be longer than 24 hours, and a student's entries can't overlap.
- **Every change needs a short reason** (e.g. "Forgot to scan out - left at 8 pm per Coach S.").
  The reason, your username, the time, and the before/after times are kept permanently -
  even if the entry is later deleted.

### Reports

**Reports** in the top bar. Every report covers a date range - pick dates, or use a quick range
(this week, last 7 days, this month, last month, last 30 days; up to a year) - and has a
**Download CSV** button.

| Report | What it shows |
|---|---|
| **Team time** | Every active student (including those with no time) plus any inactive student with time in the range: hours, days attended, visits, last sign-in; team total, how many came, average per student who came. Warns if any entries in the range still need review. |
| **Daily attendance** | Each day in the range (newest first): how many students came, total hours, and who came. |
| **Team roster** | Active, inactive or all students. The CSV has the same columns as **Import CSV**, so you can edit it in a spreadsheet and import it again. |
| **Mentor time** | Like team time, for mentors who scan in: hours, days, visits, last sign-in, totals. Students are never included (and mentors never appear in the student reports). |
| **Required shop time** | Every active student's groups, required hours, hours done this season, hours remaining, and status (see [Groups and the season](#groups-and-the-season)). Covers one season (the active one, or pick another) rather than a chosen range. |
| **Competition qualification** | **Admins only.** For a Competition season: whether each active student did the off-season hours to take part, and "may compete" decisions. See [Competition qualification](#competition-qualification). Covers a season rather than a chosen range. |
| **Individual time** | On a student's **Timesheet** page: **Download CSV** exports their entries for the range shown. |

- Hours are counted exactly like the kiosk and timesheets: a late session crossing midnight is
  split between the days, only time inside the range counts, and someone still signed in counts
  up to now.
- CSV hours are decimal (`3.50` = 3 h 30 min) so spreadsheets can add them up; dates and times are
  New York time.
- **Sorting:** click any column heading to sort by it; click it again to reverse. Daily attendance
  opens with the newest day first; the other reports open sorted by name. **Download CSV** saves
  the rows in the order you're looking at. The sort is part of the page address (e.g.
  `?sort=hours&dir=desc`), so a sorted report can be bookmarked. No JavaScript is involved: each
  heading is a link that reloads the report.
- **Names link to timesheets:** click a student's or mentor's name in any report to open their
  **Timesheet** for the same dates (for one day in Daily attendance; the roster opens the default
  last two weeks). Timesheets show at most 92 days, so a longer report opens its last 92 days.
  Mentor logins can follow these links too - the timesheet page is read-only for them.
- **The files contain student records.** Store them securely and delete copies you don't need.

### Groups and the season

Required shop hours depend on **the season** and each student's **years of service** (see
[Years of service and grade level](#years-of-service-and-grade-level)). Groups only describe the team.

1. **Settings → Seasons** (admins): add each season - a **name** (e.g. "2026 Off-season"), a
   **type** (*Off-season* or *Competition*), and **start and end dates** (at most a year). Seasons
   **can't overlap**; gaps (e.g. the summer) are fine. The season that includes today is the
   **active** one.
2. On the season's page, enter its **required hours** as "from year N and up" rows, e.g.
   **1 → 20** and **2 → 40** means first-season students need 20 h and everyone else 40 h
   (decimals like 7.5 are fine). A season with no rows has no requirement.
   **Copy hours from the last season of the same type** fills them in from last year's season;
   then just change what's different.
3. **Years of service is frozen per season.** When a season starts (or when a student is added
   during it), each student's years of service is recorded for that season. Pressing **Advance
   years of service** later doesn't change an earlier season's numbers or results. A season's
   **Years of service** page shows the recorded numbers and lets you correct them (e.g. for a past
   season you entered after the fact, which uses today's numbers until corrected).
4. **Groups**: add groups such as *Build*, *Programming*, *Business*, and tick the groups each
   student is in on their edit page. A student can be in several. Groups have **no hours**: a
   student's hours are **all** of their shop time in the season, whatever groups they're in.
   The CSV import leaves groups alone.
5. **Group mentors (optional):** on a mentor's edit page (**Mentors** → Edit), tick **Group mentor
   for** the groups they help with. They're shown on the Groups list ("Mentors: ...") and on the
   group's Members page, on a separate line. Their time **never counts** toward anything: they
   aren't members, have no required hours, aren't in the Required shop time report, and their
   kiosk hours stay in **Reports → Mentor time**.

The **Required shop time** report (under Reports) shows the **active** season (or pick any other
season from the list at the top) with each active student's years of service for that season,
and their status:

| Status | Meaning |
|---|---|
| **Met** | Done at least their required hours. |
| **On track** | Done at least their share so far - e.g. half way through the season, at least half their hours. |
| **Behind** | Less than their share so far. |
| **Season not started** | Today is before the season start. |
| **Years of service not set** | Their years of service is *Not set*, so their requirement can't be worked out. Fill it in. |
| **No requirement** | The season has no hours for their years of service (or no hours at all). |

When no season is active (a gap between seasons), the report says so and lets you pick one.

**Season progress on the kiosk (optional, off by default).** In **Settings → Kiosk** you can turn
on a line under the confirmation, e.g. *"2026 Off-season: 34h 00m of 40h 00m – 6h 00m to go"*
(or *"requirement met! 🎉"*). It only appears while a season is active and only for students with a
requirement in it. Anyone standing near the kiosk can see it, so decide with your team before turning it on.

Mentors can view Groups, group members and the Required shop time report, but not change
anything, open Seasons, or download the CSV.

**Updating from before v2.0.0:** the single season from Settings became the first entry in the
Seasons list, with type **Not set**, and groups lost their hours. After updating, open
**Settings → Seasons**, give that season a type and enter its hours.

### Competition qualification

**Reports → Competition qualification** (**admins only** - mentor logins can't open it, and it
never appears on the kiosk) answers: *did each student do the off-season hours needed to take part
in the competition season?*

- Pick a **Competition** season at the top (by default the active one, else the next one to
  start, else the most recent). It is checked against the **most recent Off-season that ends
  before it starts** - so the only setup is giving your seasons the right **type** in
  **Settings → Seasons**. Seasons of type *Not set* are ignored.
- Each student's requirement is the off-season's hours for their years of service **in that
  off-season** (frozen - see [Groups and the season](#groups-and-the-season)), so pressing
  **Advance years of service** afterwards doesn't change the result.

| Result | Colour | Meaning |
|---|---|---|
| **Qualified** | green | Did the off-season hours (or the off-season had no hours for their year). |
| **In progress** | amber | Hasn't done them yet, but the off-season isn't over. |
| **Not qualified** | red | The off-season is over and they didn't do the hours. |
| **New member: needs a decision** | grey | Added to the roster **after** the off-season ended, so never had the chance. Decide (below). |
| **Years of service not set** | grey | Can't be worked out - fill in their years of service. |
| **No off-season to check** | grey | No Off-season ends before this competition season. |

Every result is written out as words, not just a colour, so the page also works printed in black
and white.

**"May compete" decisions.** In the **Decision** column you can record, for **any** student, one of:
*May compete: joined during competition season*, *May compete: admin decision*, or *Not eligible:
admin decision* (there's no free-text box on purpose - see Privacy). A decision replaces the result
(green or red) and shows who decided and when, next to what the hours alone said. Choose
*No decision* and **Save** to remove it. Decisions belong to one competition season.

**Download CSV** gives the same table (admins only; each download is logged with who downloaded
which season, never the results).

### Forms

Track the forms each student has turned in.

1. **Forms → Manage forms** (admins): add each kind of form, e.g. *Shop Safety Quiz*,
   *Consent and Release*, *Photo Release*. Optional description (shown when you hover the column)
   and order (lowest first).
2. **Forms** shows a grid - every active student down the side, every form across the top - with a
   checkbox in each cell. Tick what's been turned in and press **Save**.
   - Filter by group, search by name or student ID, or tick **Missing a form** to see only who
     still owes something. The bottom row counts how many have turned in each form.
   - Hover a ticked box to see who recorded it and when.
   - **Only the boxes you changed are saved**, so two admins updating different students at the
     same time don't undo each other.
   - **Download CSV** exports the current view ("yes" per form, plus how many are missing).
3. Each student's edit page lists their forms (✔ turned in / ✘ not yet).

Retiring a form: **Archive** hides it from the grid but keeps every record (you can **Restore** it).
A form can only be **deleted** if nobody has it recorded. Mentors can view the grid but not change
it or download the CSV. Form status is never shown on the kiosk.

### Mentors who scan in

**Mentors** (top bar) lists the mentors whose shop time is recorded. Admins can **Add mentor**
(badge ID, first and last name), edit, and deactivate/reactivate - just like students. Badge IDs
must be different from every student's ID.

- Mentors scan at the kiosk exactly like students (first name + last initial and today's hours;
  never the season-progress line).
- Their hours appear in **Reports → Mentor time** and on their own **Timesheet** page, where the
  midnight auto sign-out review, corrections and CSV download work the same as for students.
- They're kept out of the students list, required hours, the forms grid, team time,
  daily attendance and the roster. They *can* be ticked into groups as **group mentors** (see
  [Groups and the season](#groups-and-the-season)) - that only lists them on the group. The CSV roster import refuses a mentor's badge ID.
- A mentor's **badge** (here) is separate from a mentor **login** (Accounts → role Mentor). One
  person can have both, either, or neither.

### Kiosk notices

A short message for one person, shown on the kiosk when they **sign in** - for example "Please
see Mr. Lee before starting" or "Bring your safety glasses tomorrow". Students and mentors can
both have one.

- **Add or change:** the person's **Edit** page → **Kiosk notice** → type the message (up to 200
  characters) → **Add notice**. Each person has at most one notice; saving again replaces it.
- **Show once, then remove it automatically** - for one-off messages ("Welcome back!"). Leave it
  unticked to show it at every sign-in until you remove it.
- **Show until** (optional) - the last day it's shown. After that it disappears by itself.
- **Remove:** Edit page → **Remove notice**.
- On the kiosk it appears in a white box under the "Signed IN" message, and the screen stays up
  for 12 seconds instead of 5 so there's time to read it. It isn't shown when signing out, or on
  a repeat scan.
- The **Students** and **Mentors** lists show **📌 notice** next to anyone who has one (admins only).
- Admins set and remove notices; mentor logins can't see or change them.

**Anyone standing near the kiosk can read a notice.** Use it for reminders only - never grades,
health, family or discipline matters. (The edit page says this right next to the box.)

### Profile pictures

Optional photos to help admins put faces to names. **Admins only**: mentor logins never see them
and the kiosk can't reach them.

- **Add or replace:** open the student's (or mentor's) **Edit** page → **Profile picture** →
  choose a file → **Upload photo**. JPEG or PNG, up to 5 MB. iPhone "HEIC" photos need converting
  to JPEG first (on the iPhone: Settings → Camera → Formats → *Most Compatible*, or just email the
  photo to yourself, which usually converts it).
- **What's stored:** a small copy, at most 400 px on its longest side (about 20-40 KB). Hidden
  data such as the phone's GPS location, camera model and date taken is **removed** (portrait
  phone photos are turned the right way up first). The original
  file is not kept.
- **Where it shows:** a small round picture in the **Students** and **Mentors** lists, a larger
  one on the edit page, and next to the name at the top of their **Timesheet**.
- **Remove:** edit page → **Remove photo** (e.g. if a parent asks).
- **Deactivating** a student or mentor (they've left the team) **deletes their photo
  automatically**. Reactivating them doesn't bring it back - upload a new one if needed.
- Photos live in the database (table `student_photo`), so they're included in the nightly
  backups and come back with a restore.

### Team name, logo and colours

**Admin → Settings → Team and banner** (admins only). Everything here is shown on the kiosk and to
anyone who opens the admin login page, so keep it to public team information.

- **Team name and FIRST team number** - two separate fields. The banner is built from them:
  **"SOARIN · Team 1234"**, or just **"SOARIN"** with no number. The name is always shown in
  capitals (type "Soarin" or "SOARIN", it looks the same). It appears in the kiosk heading, the
  admin top bar and browser tab titles ("Students · SOARIN Admin").
- **Logo** - JPEG or PNG up to 5 MB, ideally square. It's shrunk to 80×80 px (shown at 40×40 next to
  the name, sharp on high-resolution screens), hidden metadata is removed, and a **transparent PNG
  background stays transparent** so it looks right on the dark kiosk and the coloured top bar.
  **Remove logo** goes back to just the name/number. The logo is public (the kiosk shows it).
- **Banner colours** - banner background, banner text, and the accent colour for buttons and
  links. Pick from the suggested team colours or any other colour; only plain colour codes are
  accepted (never free-form CSS), and combinations that would be hard to read are refused with an
  explanation (WCAG contrast of at least 4.5:1 for the banner text and for white text on the
  accent). **Reset to the original colours** undoes it. The kiosk's green / blue / amber / red
  result colours never change - students rely on them.

Changes show on the next admin page load; a kiosk that's already open picks them up within a
minute (no need to touch it). They're stored in the database (`shop_settings`, `team_logo`), so
backups include them.

Things that keep the name "Soarin" regardless: the certificate file `soarin-https.crt`, the
Docker/database names and this documentation - renaming those would break existing Pis and
scripts for no visible benefit.

### Accounts: admins and mentors

**Accounts** (admins only) lists everyone who can sign in. Each account has a role:

| | Admin | Mentor (read-only) |
|---|:-:|:-:|
| Dashboard, student list, student timesheets and change history | ✅ | ✅ |
| Timesheets: review queue and who's signed in | ✅ | ✅ (can't fix/confirm) |
| Report pages (team time, daily attendance, roster) | ✅ | ✅ |
| Change own password | ✅ | ✅ |
| Add / edit / deactivate / import students | ✅ | ❌ |
| Fix, confirm, add or delete time entries | ✅ | ❌ |
| Download CSV files | ✅ | ❌ |
| Manage accounts | ✅ | ❌ |

Mentors don't see the buttons they can't use, and the server refuses those pages and actions
even if a mentor types the address directly.

- **Add account** - pick **Mentor** (the default) or **Admin**, choose a temporary password, tell
  it to them in person, and ask them to change it (**Change password** in the top bar).
- **Make admin / Make mentor** - switch someone's role. They're signed out on their next click
  and sign in again with the new role. You can't change your own role or turn the last active
  admin into a mentor.
- **Set password** - for someone who forgot theirs, or whose account may have been misused.
  Anywhere they're already signed in is signed out on their next click (they sign in again with
  the new password). Changing your **own** password does the same to your *other* sessions, but
  keeps you signed in where you changed it.
- **Deactivate** - they're signed out on their next click and can't sign in again. You can't
  deactivate yourself or the last active admin. This is the normal way to remove someone.
- **Delete** - only appears for an account that's **already deactivated** (a deliberate two-step),
  and asks you to confirm. It can't be undone. History stays readable: timesheet changes and form
  records keep showing the username. The username is **retired** - it can't be used for a new
  account, so old history can't be mistaken for someone else's - and it's listed under
  **Deleted accounts** on the Accounts page. You can't delete yourself or the last active admin.

Security behaviour worth knowing:

- Passwords are stored only as BCrypt hashes. Use a passphrase - length beats symbols.
- **5 wrong passwords in a row lock that username for 5 minutes.** (Wrong passwords more than 15
  minutes apart don't add up.)
- An admin page left alone for **5 minutes** (no mouse, keyboard, scrolling or touch) signs you out
  and goes back to the kiosk. A **"Still there?"** banner appears 30 seconds before - move the mouse,
  press a key or click **Stay signed in** to carry on. Typing in a long form counts as activity.
  Change the time with `SOARIN_ADMINIDLETIMEOUT` in `.env` (e.g. `SOARIN_ADMINIDLETIMEOUT=10m`, then
  `docker compose up -d`).
- Everyone has their own account - please don't share logins.

---

## Backups and restore

Backups use PostgreSQL's own `pg_dump`, run inside the database container.

### Make a backup

```bash
scripts/backup.sh
```

This writes `backups/soarin-YYYYMMDD-HHMMSS.dump`, checks it can be read back, and keeps the
newest 30 (change with `KEEP=60 scripts/backup.sh`, or the folder with `BACKUP_DIR=/mnt/usb`).

### Back up automatically every night

Run `crontab -e` on the Pi and add (adjust the path to where the repository is):

```cron
# 2:30 AM every night. Log goes to backups/backup.log.
30 2 * * * cd /opt/soarin-timesheet && scripts/backup.sh >> backups/backup.log 2>&1
```

**Copy backups off the Pi regularly** - a disk (on a Raspberry Pi, usually an SD card) can fail
and take the backups with it.
A USB drive kept by a mentor works well, for example:

```bash
rsync -a backups/ /media/pi/SOARIN-BACKUP/soarin/
cp .env /media/pi/SOARIN-BACKUP/soarin/env-copy      # the database password; needed to restore on a new Pi
```

**This drive now holds the database password (and backups hold student records): keep it locked away, don't leave it in the Pi, and wipe it when no longer needed.**

### Restore a backup

```bash
scripts/backup.sh                                     # optional: save the current state first
scripts/restore.sh backups/soarin-20261115-023000.dump
```

The restore asks you to type `restore` to confirm, stops the app, replaces **all** data with
the backup in a single transaction (if it fails, nothing changes), and starts the app again.
It then waits until the app has started and the kiosk page answers (about a minute; until then
the kiosk and admin pages show an error) before printing **Restore complete.** If the app
doesn't start, it stops with a message pointing at `docker compose logs --tail 100 app`.

### Moving to a new Pi

1. On the old Pi: `scripts/backup.sh`, then copy the newest `.dump` file **and your `.env`**
   (it holds the database password, and isn't in GitHub, so this is the only copy).
   **This drive now holds the database password (and backups hold student records): keep it
   locked away, don't leave it in the Pi, and wipe it when no longer needed.**
2. On the new Pi: clone the repository, put `.env` in place, run `docker compose up -d --build`.
3. `scripts/restore.sh --yes path/to/the.dump`.
4. `scripts/setup-https.sh`, and re-install the new certificate on admin devices (see
   [HTTPS - good to know](#good-to-know)).

### Testing your backups

A backup you've never restored is just a hope. Once a term, restore the latest backup on a
spare computer (steps above) and check that recent sign-ins are there.

---

## Keeping the Pi's clock right

**This matters more than it sounds.** Every sign-in time comes from the Pi's clock. A
Raspberry Pi has **no battery-backed clock**: after a power cut it guesses the time until it
can reach a time server. If the shop network has no internet access, it may never correct
itself, and every timestamp will be wrong. (An ordinary Linux server has a battery-backed
clock, so it keeps roughly the right time, but it should still sync with a time server, the
first point below.)

Do at least one of:

- **Let the Pi reach a time server.** Raspberry Pi OS syncs automatically (`systemd-timesyncd`)
  if outbound NTP (UDP port 123) is allowed. Many school routers also act as a time server -
  set it in `/etc/systemd/timesyncd.conf` (`NTP=<router-ip>`).
- **Raspberry Pi only: add a real-time clock.** The Raspberry Pi 5 has an RTC connector (needs
  a small battery); older Pis can use a cheap RTC HAT (e.g. DS3231).

Check the clock with `timedatectl` - it should say `System clock synchronized: yes`.
The time zone of the Pi itself doesn't matter: the app always uses America/New_York.

---

## Privacy and FERPA

Shop attendance tied to a student is part of the student's **education record** under FERPA
(the US Family Educational Rights and Privacy Act). These are the decisions this app makes to
protect it. **Please keep them when adding features.**

| Decision | Why |
|---|---|
| **Local network only.** No cloud services, analytics, CDNs, fonts or external scripts. The database port isn't published at all; only the app container can reach it. | Data never leaves the Pi. |
| **The kiosk shows the minimum:** first name + last initial, signed in/out, and today's hours. Never the full name, the student ID or anyone else's data. | The kiosk screen is visible to everyone in the shop. |
| **The kiosk can't list or look up students.** Its only API is `POST /api/kiosk/scan`. There's no endpoint to browse the roster or query a student. You only learn the first name + initial of a badge you physically hold. | An unauthenticated kiosk must not become a roster lookup tool. |
| **The kiosk can't be used to guess IDs or names.** After 15 unrecognized scans from one computer within 2 minutes, every scan from it is refused for 2 minutes (valid badges too, so the refusal gives nothing away). Kiosk requests over 2 KB are refused. | Otherwise a script could try every possible ID and rebuild the roster (first names + last initials) in a few hours. |
| **Name entry reveals as little as possible.** Exact full name only - no autocomplete, suggestions or partial matches. "Nobody by that name" and "several people by that name" get the identical answer. A name sign-in shows only the outcome and first name + last initial (no hours, season progress or notice). Every name sign-in/out creates a time entry marked **by name** that admins can see, so "testing" names at the kiosk isn't silent. Admins can switch it off. Typed names are never logged or put in URLs. | Anyone who knows a classmate's name could otherwise learn whether they're on the team and how long they've been in the shop, or sign them in. FERPA covers disclosure to other students too. |
| **No personal information in URLs.** The ID is sent in the POST body. | URLs end up in browser history and logs. |
| **No names or IDs in application logs.** Logs only mention internal entry numbers and counts. `Student.toString()` deliberately prints only the internal id. SQL logging is off, and bad requests aren't echoed or logged. | Logs get copied around when debugging. |
| **The ID is cleared from the screen immediately** after Enter, and the page tells the browser not to autocomplete it. API responses are marked `Cache-Control: no-store`. Run the kiosk browser in incognito mode. | Next person in line shouldn't see the previous ID. |
| **Strict browser security headers** (Content-Security-Policy, no framing, no referrer). Kiosk API accepts JSON only. | Blocks cross-site scripting and stops other web pages from submitting fake scans. |
| **Minimal roster fields:** student number, first/last name, years of service, grade level, active flag. Years of service and grade level (which replaced graduation year in v2.0.0) are education-record data like graduation year was: they're shown only in the admin area and admin-only CSV downloads, never on the kiosk. The "Advance years of service" button and its Undo are logged with who pressed them and how many students changed - never names or IDs. | Less data = less to protect. Ask "do we really need it?" before adding a field. |
| **Deactivate, don't delete.** Inactive students can't sign in; their history is kept. | Records may need to be produced or corrected later. |
| **Backups are created owner-readable only** (`umask 077`) and are git-ignored, as are CSV imports. | Backups are full copies of the records. |
| **Roster access only after sign-in.** Every page under `/admin` requires an admin or mentor login; everything not explicitly public is denied by default. Per-person accounts, BCrypt-hashed passwords, lock-out after 5 failed attempts, 5-minute idle sign-out back to the kiosk, deactivation and role changes take effect immediately. | Only authorised adults see full names and student IDs. |
| **Least privilege for mentors.** Mentors can look but not change, and can't download CSV exports; new accounts default to Mentor. | Fewer people able to alter records or carry copies of them out. |
| **Form records stay in the admin area.** Which forms a student has (or hasn't) turned in is visible only to signed-in admins and mentors, never on the kiosk; each tick records who made it. | Consent and release status is part of the student's record. |
| **Kiosk notices are reminders, written by admins, shown only to that person at sign-in.** The edit page warns that bystanders can read them and that they're never for grades, health, family or discipline. Shown only on a real sign-in (not sign-out, repeat scans or unknown IDs); never in logs (only internal ids); admin role only; who set each one is recorded. | The kiosk screen is public, so whatever is written there is effectively announced to the room. |
| **Profile pictures are admin-only and minimal.** Optional; only admins can view, upload or remove them (mentor logins get "403", the kiosk can't reach them). Stored as a small 400 px JPEG with all hidden metadata (GPS location, camera, date) stripped; the original upload is never saved. Image URLs use internal ids and are sent with `Cache-Control: no-store`. Who uploaded each photo is recorded. Deleted automatically when the person is deactivated; remove it sooner if a parent asks. | A photo is personally identifiable; phone photos can also reveal where a student lives. |
| **Competition qualification is admins only.** The report, its CSV and the "may compete" decisions can't be opened by mentor logins and never appear on the kiosk. Decisions use a fixed list of reasons - no free-text box where someone might type health, family or discipline details. Each decision records who made it and when. Logs say who downloaded or changed what (internal ids only), never results. | Whether a student may compete is a judgement about them; fewer people seeing it, and no free text, means less to leak. |
| **Season progress on the kiosk is opt-in.** Off until an admin turns it on in Settings; even then it shows only that student's own season hours, only while a season is active, only if they have a requirement in it. It never says "years of service not set". The years of service frozen per season are student records, kept in the admin area only. | It's one more number visible to bystanders, so the team decides whether to show it. |
| **Admin URLs use internal ids** (`/admin/students/42/edit`), never names or student IDs. Admin searches are typed only by signed-in admins. | Keeps identifiers out of browser history on shared computers. |
| **Admin actions are logged with who did them** (admin username + internal record id - never student names or IDs). | Accountability without spreading student data into logs. |
| **Timesheet changes are audited in the database** (`time_entry_audit`): before/after times, required reason, admin, timestamp. Audit rows are never edited or deleted by the app, and survive deletion of the entry. | Education records must be accurate, and every change accountable. |
| **CSV exports are admin-only, never cached, and logged** (which admin downloaded which report for which dates - no student data in the log). File names contain dates or internal ids, never student names. Cells that look like spreadsheet formulas are neutralized. | Exports are copies of education records; a crafted name must not run as a formula when the file is opened. |
| **CSRF protection** on every admin form; session cookie is HttpOnly and SameSite=Strict. | Stops other web pages from acting on a signed-in admin's behalf. |
| **Admin area over HTTPS** (once `scripts/setup-https.sh` has been run): admin pages are only served encrypted, plain-HTTP admin addresses redirect, the app container isn't reachable directly, and the session cookie is marked Secure. The kiosk stays plain HTTP on port 8080 (it sends only a badge number and gets back a first name + last initial). | Passwords and full student records can't be read off the shop network. |

Still to do (tracked as follow-up work):

- A retention policy: how long to keep records of students who have left, and a way to export
  a student's records if a parent/eligible student asks to inspect them.
- Optionally move the kiosk to HTTPS too (see [HTTPS - good to know](#good-to-know)).

---

## Configuration reference

Set these in `.env` (used by `docker-compose.yml`):

| Variable | Default | Meaning |
|---|---|---|
| `POSTGRES_PASSWORD` | *(required)* | Database password. Make it long and random. |
| `POSTGRES_DB` / `POSTGRES_USER` | `soarin` | Database name / user. |
| `APP_PORT` | `8080` | Port the kiosk is served on (plain HTTP). |
| `HTTPS_ADDRESS` | *(empty)* | The Pi's address for HTTPS, e.g. `192.168.1.50`. Empty = HTTPS off. Set with `scripts/setup-https.sh`. |
| `SPRING_PROFILES_ACTIVE` | *(empty)* | `demo` adds fake students to an empty roster. |
| `CI_HTTP_PORT` / `CI_HTTPS_PORT` | `80` / `443` | **CI only, don't set them on the live server or staging.** Optional. GitHub's automatic tests use them to put the proxy's ports 80 and 443 on free ports, because some test machines already use 443 ([.github/ci-pick-ports.sh](.github/ci-pick-ports.sh)). |

App settings live in [`src/main/resources/application.yml`](src/main/resources/application.yml)
and can be overridden with environment variables (add them under `app: environment:` in
`docker-compose.yml`):

| Setting (env variable) | Default | Meaning |
|---|---|---|
| `soarin.zone` (`SOARIN_ZONE`) | `America/New_York` | Time zone that defines the shop day. |
| `soarin.duplicate-window` (`SOARIN_DUPLICATEWINDOW`) | `60s` | Repeat scans within this time are ignored. |
| `soarin.admin-idle-timeout` (`SOARIN_ADMINIDLETIMEOUT`) | `5m` | An admin page with no activity for this long signs out and opens the kiosk (minimum `1m`). Already passed through by `docker-compose.yml` - just set it in `.env`. |
| `soarin.auto-close.cron` (`SOARIN_AUTOCLOSE_CRON`) | `5 0 * * * *` | When the auto sign-out job runs (every hour at :00:05; the midnight run does the real work). |

---

## Development

### Requirements

- **JDK 21** (e.g. [Eclipse Temurin](https://adoptium.net/))
- **Maven 3.9+**
- **Docker** running - the tests start a real PostgreSQL in a container using
  [Testcontainers](https://testcontainers.com/)

### Common tasks

```bash
mvn verify                         # compile and run all tests
mvn test -Dtest=KioskServiceTest   # run one test class
mvn spring-boot:run                # run the app against a local PostgreSQL on localhost:5432
docker compose up -d --build       # or just run the whole thing in Docker
```

### Continuous integration

Every push runs [`.github/workflows/ci.yml`](.github/workflows/ci.yml): the full test suite,
a Docker image build for both `linux/amd64` and `linux/arm64` (the Raspberry Pi) to prove
the image still builds for the Pi, `shellcheck` on every script in `scripts/`, and an end-to-end
test of `scripts/update.sh` / `scripts/rollback.sh`: it makes throwaway releases (local tags only,
never pushed), updates across a database change, rolls back, and checks the data each time. It
also runs `scripts/staging-rehearse.sh` (previous release's code and data, then update) both with
a saved release dump and from demo data.

**Dependabot** ([`.github/dependabot.yml`](.github/dependabot.yml)) opens a pull request each
week when a library, Docker image or GitHub Action we use has a newer version - that's how
security fixes arrive. Let CI run and merge it like any other PR; it reaches the live Pi with the
next release ([`docs/RELEASING.md`](docs/RELEASING.md)).
It never proposes **major** version jumps for PostgreSQL, Spring Boot, Caddy or Java: those need
a planned upgrade (a new PostgreSQL major version can't even open the old database files without a
dump and restore). See the comments in that file.

### Project layout

```
.
├── docker-compose.yml          app + PostgreSQL, persistent volume
├── Dockerfile                  multi-stage, multi-arch image build
├── pom.xml                     Maven build: dependencies and versions
├── scripts/                    backup.sh, restore.sh, import-students.sh, setup-https.sh,
│                               setup-kiosk-autostart.sh (run on the kiosk computer),
│                               trust-https-on-this-pi.sh (trust the HTTPS certificate on a Pi),
│                               update.sh / rollback.sh (+ update-common.sh, their shared helpers),
│                               staging-rehearse.sh (staging Pi only: rehearse a release update)
├── CHANGELOG.md                what changed in each release (also printed by update.sh)
├── docker-compose.override.example.yml   per-machine settings example (low-memory Pi)
├── proxy/Caddyfile             HTTPS proxy rules (Caddy)
├── docs/ARCHITECTURE.md        how the code fits together; how to add features
├── docs/UPDATING.md            updating / rolling back a Pi (for whoever runs the live Pi)
├── docs/RELEASING.md           making a release (version number, notes, tag)
└── src/
    ├── main/java/org/soarin/timesheet/
    │   ├── TimesheetApplication.java   entry point
    │   ├── config/     settings, clock, scheduling, SecurityConfig (who may see what)
    │   ├── time/       ShopCalendar: New York shop-day maths (DST-safe)
    │   ├── student/    Student entity, repository, roster service, CSV import
    │   ├── timelog/    TimeEntry entity + repository, midnight auto sign-out
    │   ├── kiosk/      kiosk API + sign-in/out rules
    │   ├── groups/     student groups (names only; hours are per season)
    │   ├── forms/      kinds of form and which students have turned them in
    │   ├── season/     seasons, hours by years of service, frozen years, required shop time, kiosk season progress
    │   ├── qualification/  competition qualification report and "may compete" decisions (admins only)
    │   ├── photos/     profile pictures: resize, strip metadata, store (admin-only)
    │   ├── branding/   team name/number, logo, banner colours; public theme.css, logo, kiosk info
    │   ├── notices/    kiosk notices: a message shown to one person when they sign in
    │   ├── account/    admin accounts, passwords, sign-in lock-out
    │   ├── admin/      admin web pages (controllers)
    │   └── demo/       fake data for the "demo" profile
    ├── main/resources/
    │   ├── application.yml             configuration
    │   ├── db/migration/               Flyway SQL migrations (database schema)
    │   ├── templates/                  admin page HTML (Thymeleaf) + error page
    │   └── static/                     kiosk page (index.html, kiosk.js, kiosk-banner.js, kiosk.css),
    │                                   admin/admin.css
    └── test/java/...                   tests (same package layout)
```

---

## Troubleshooting

| Problem | What to check |
|---|---|
| Where do I get `.env`? | You don't download it: you **make** it. In the app's folder (`cd /opt/soarin-timesheet`, the folder you cloned from GitHub) run `cp .env.example .env`, then `nano .env` and set `POSTGRES_PASSWORD`. If there's no `.env.example` there, you're not in the cloned folder, or haven't cloned it yet: see [Running it](#running-it) step 2. Moving to a new Pi? Copy the old Pi's `.env` instead, because the backup needs the same password. |
| `docker compose up` says `Set POSTGRES_PASSWORD in .env` | You haven't created `.env` - `cp .env.example .env` and edit it. |
| Browser says "This site can't provide a secure connection" / `ERR_SSL_PROTOCOL_ERROR` | The address has `https://` **and** `:8080`. Use `https://<pi-address>/admin` (no port). Port 8080 is plain HTTP for the kiosk. |
| Browser says "Your connection is not private" / "Not secure" on the admin area | The certificate isn't installed on that device - see [Installing the certificate](#installing-the-certificate-on-a-device). On Windows, check it went into **Trusted Root** (not *Intermediate*) Certification Authorities, and restart the browser. If it *was* installed, the Pi's address probably changed: run `scripts/setup-https.sh` again (and give the Pi a fixed address). |
| `docker compose up` says "port is already allocated" for 80 or 443 | Something else on the Pi uses that port (another web server). Stop it, or ask for help changing the ports in `docker-compose.yml`. |
| Kiosk says "Too many unrecognized scans. Please wait two minutes" | 15 unrecognized IDs or names were tried from that computer within 2 minutes, so it's paused for 2 minutes (this stops anyone using the kiosk to guess IDs). Wait, then carry on. If it keeps happening with real badges, check the scanner is reading correctly and the students are on the roster. `docker compose logs app` shows when it happened. |
| I got signed out of the admin area | Opening the kiosk page (or the top bar's **Kiosk** link) signs you out on purpose, so shop computers aren't left signed in. So does leaving an admin page alone for 5 minutes (it opens the kiosk; a "Still there?" banner warns you 30 seconds before), a password change, or an admin deactivating your account or changing its role. |
| Login page says "Your password was changed" | An admin set a new password for the account (or you changed it on another computer). Sign in with the new password. |
| "This page expired. Please sign in again." or "This page expired. Reload it and try again." | The page had been open since before its session ended (the Pi restarted, you signed out in another tab, the browser reopened an old tab), so its hidden security token no longer counts. Nothing was saved. Sign in again, or reload the page and redo the change. |
| Kiosk page shows "Cannot reach the server" | `docker compose ps` - is `app` running? `docker compose logs app` for errors. |
| App keeps restarting, log mentions Flyway "checksum mismatch" | Someone edited an already-applied migration file. Undo that edit and put the change in a new `V<n>__...sql` file instead. |
| App log says "Schema-validation: missing column" | An entity was changed without a matching migration. Add the migration. |
| Every scan says "ID not recognized" | Is the student added and active (**Admin → Students**, try the "All" filter)? Does the scanner send extra characters? Try typing the ID by hand. |
| A second scan right after signing in says "already signed in" | That's the 60-second repeat-scan protection. The screen shows how many seconds are left ("Your next scan counts in..."); scan again after that to sign out. |
| Times are off by hours or days | The Pi's clock is wrong - see [Keeping the Pi's clock right](#keeping-the-pis-clock-right). |
| Someone forgot to sign out | Midnight auto sign-out closes the entry at midnight and flags it for review. Go to **Admin → Timesheets** and **Fix** (set the real time) or **Confirm** it. |
| Someone forgot their badge | **Admin → Students → Timesheet → Add missed entry** (with a reason). |
| A correction says the times "overlap another entry" | The student already has an entry covering part of that time - edit or delete that one first (it's on the same Timesheet page). |
| Admin sign-in says "Too many failed attempts" | Wait 5 minutes. (Restarting the app also clears it: `docker compose restart app`.) |
| Forgot your admin password | Ask another admin to use **Accounts → Set password**. |
| Locked out completely (the only admin forgot their password) | On the Pi: `docker compose exec db psql -U soarin -d soarin -c "DELETE FROM admin_account;"` - this removes **all** admin accounts (students and time data are untouched), and the next visit to `/admin` shows the first-time setup screen again. Do setup immediately. |
