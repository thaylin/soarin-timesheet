# Architecture and maintainer guide

This document explains how the Soarin Timesheet code fits together, why it's built the way it
is, and how to add the planned features. It's written for team members who know some Java
but may be new to Spring Boot, JPA or Docker.

If you only read one section, read [The rules that keep this app correct](#the-rules-that-keep-this-app-correct).

---

## 1. The big picture

```
 ┌──────────────────────┐  HTTP :8080 (LAN)  ┌───────────────┐        ┌─────────────────────────┐  JDBC  ┌──────────────┐
 │ Kiosk browser        │  POST /api/kiosk/  │ Caddy proxy   │  HTTP  │ Spring Boot app (Java)  │ ─────▶ │ PostgreSQL   │
 │ index.html/kiosk.js  │ ─────────────────▶ │ container     │ ─────▶ │  container "app"        │        │ container    │
 │ + USB barcode scanner│ ◀── JSON result ── │ "proxy"       │        │  port 8080 (not         │        │ "db"         │
 └──────────────────────┘                    │ proxy/        │        │  published - only the   │        │ volume pgdata│
 ┌──────────────────────┐  HTTPS :443 (LAN)  │ Caddyfile     │        │  proxy can reach it)    │        └──────────────┘
 │ Admin's browser      │  GET/POST /admin/  │               │        │  Spring Security checks │
 │ (any LAN computer)   │ ─────────────────▶ │ volume        │        │  the login, Thymeleaf   │
 │                      │ ◀── HTML pages ─── │ caddy_data    │        │  renders the pages      │
 └──────────────────────┘                    └───────────────┘        └─────────────────────────┘
```

- **Kiosk page** - plain HTML/CSS/JavaScript in `src/main/resources/static/`. No framework,
  nothing to build. The barcode scanner "types" into the page like a keyboard. Public.
- **Admin area** - server-rendered HTML pages (Thymeleaf templates in
  `src/main/resources/templates/admin/`) behind a password login. No JavaScript at all.
- **Spring Boot app** - one Java program that serves both, handles scans, checks admin
  sign-ins, and runs the midnight auto sign-out job.
- **PostgreSQL** - stores students, time entries and admin accounts. Its schema is defined by SQL files in
  `src/main/resources/db/migration/`, applied automatically by Flyway at startup.
- **Caddy proxy** - provides HTTPS with its own local certificate authority, keeps the kiosk on
  plain HTTP port 8080, and redirects admin pages to HTTPS once `HTTPS_ADDRESS` is set
  (`scripts/setup-https.sh`). Every rule is explained in `proxy/Caddyfile`.
- **Docker Compose** - runs the three containers together on the Pi (`docker-compose.yml`).

### What happens when a student scans

1. The scanner types `123456⏎` into the focused input box.
2. `kiosk.js` catches the form submit, clears the box and sends
   `POST /api/kiosk/scan {"studentId":"123456"}`.
3. `KioskController.scan()` receives it and calls `KioskService.scan("123456")`.
4. `KioskService` (in one database transaction):
   1. normalises the ID (trim, upper-case) and rejects anything that doesn't look like an ID;
   2. looks up the active student, **locking** their row so a double scan waits its turn;
   3. auto-closes any entry left open from a previous day;
   4. ignores the scan if the student's last scan was < 60 s ago;
   5. closes their open entry (sign-out) **or** creates a new one (sign-in);
   6. adds up today's time.
5. The controller turns the result into JSON with a friendly message.
6. `kiosk.js` shows it in big coloured text and resets after 5 seconds. While it's showing, a
   small line counts down `nextScanInSeconds` ("Your next scan counts in 45 seconds.") - the time
   left in the repeat-scan window, measured from the last scan that was recorded. The kiosk page
   uses no emoji: the Pi's Chromium has no colour-emoji font and draws them as black boxes
   (`KioskPageTextTest` enforces this).

---

## 2. Code tour

All Java code is under `src/main/java/org/soarin/timesheet/`. Every class has Javadoc
explaining what it does and why - read the code alongside this guide.

| Package | Classes | Responsibility |
|---|---|---|
| *(root)* | `TimesheetApplication` | `main()` - starts Spring Boot. |
| `config` | `ShopProperties`, `TimeConfig`, `SchedulingConfig`, `SecurityConfig` | Settings, the shared `Clock`, turning on scheduled jobs, **who may see which URL**, password hashing, browser security headers. |
| `time` | `ShopCalendar` | Converts instants ↔ New York shop days. **All** day/midnight maths goes through here. |
| `student` | `Student`, `StudentRepository`, `StudentDetails`, `StudentService`, `StudentImportService` | The roster, and the rules for adding/editing/importing students. |
| `account` | `AdminAccount`, `AccountService`, `AccountUserDetailsService`, `LoginAttemptService`, `LoginThrottleFilter`, `ActiveAccountFilter`, `PasswordPolicy` | Admin accounts, passwords, first-run setup, sign-in lock-out. |
| `admin` | `AdminLoginController`, `AdminSetupController`, `AdminHomeController`, `StudentAdminController`, `MentorAdminController`, `GroupAdminController`, `FormAdminController`, `TimesheetAdminController`, `PhotoAdminController`, `NoticeAdminController`, `ReportAdminController`, `SettingsAdminController`, `SeasonAdminController`, `YearsOfServiceAdminController`, `QualificationAdminController`, `AccountAdminController` | The admin web pages (thin controllers; rules live in the other packages). |
| `reports` | `ReportRange`, `ReportService`, `ReportCsv`, `CsvExport`, `SortColumns`, `ReportSort` | Team time, daily attendance, roster and individual reports; safe CSV export; sortable columns. |
| `groups` | `StudentGroup`, `StudentGroupRepository`, `GroupService` | Groups (names only since V15 - no hours). |
| `season` | `Season`, `HourRule`, `SeasonStudentYears`, `SeasonService`, `SeasonYearsService`, `SeasonYearsScheduler`, `ShopSettings`, `RequirementCsv` | The seasons list, hours by years of service, years of service frozen per season, kiosk switches, Required shop time report, kiosk season progress. |
| `qualification` | `QualificationService`, `CompeteDecision`, `CompeteDecisionRepository`, `CompeteReason`, `QualificationCsv` | Competition qualification (admins only): pairs a Competition season with the latest Off-season ending before it, Qualified / Not qualified / In progress / New member results, and recorded "may compete" decisions. |
| `forms` | `FormType`, `FormTypeRepository`, `FormRecordRepository`, `FormService` | Kinds of form and which students have turned them in; the forms grid. |
| `notices` | `StudentNotice`, `StudentNoticeRepository`, `NoticeService`, `NoticeException` | Kiosk notices: one short message per person, shown on the kiosk when they sign in. |
| `photos` | `StudentPhoto`, `StudentPhotoRepository`, `PhotoService`, `SafeImageDecoder`, `ExifOrientation`, `PhotoException` | Profile pictures (admin-only): checks, shrinks and strips uploaded photos, stores them. `SafeImageDecoder` (safe, memory-friendly JPEG/PNG decoding) is shared with the team logo. |
| `branding` | `BrandingService`, `BrandingController`, `Branding`, `BannerColours`, `TeamLogo`, `TeamLogoRepository`, `TeamLogoProcessing`, `BrandingException` | Team name (shown in capitals), FIRST team number, logo and banner colours; the public `/branding/theme.css`, `/branding/logo.png` and `/branding/info` (kiosk banner). |

> `student` also holds **mentors who scan in** (`PersonKind.MENTOR`, migration V7) - see
> "Mentor time" in section 7 before writing anything that lists or counts students.
| `timelog` | `TimeEntry`, `CloseReason`, `TimeEntryRepository`, `AutoCloseService`, `AutoCloseScheduler`, `TimesheetService`, `TimesheetCorrectionService`, `TimeEntryAudit` | The time log, the midnight auto sign-out, timesheet views, and audited admin corrections. |
| `kiosk` | `KioskController`, `KioskService`, `ScanResult`, `ScanOutcome` | The public kiosk: HTTP endpoint and sign-in/out rules. |
| `demo` | `DemoDataSeeder` | Fake students for the `demo` profile. |

Code is grouped **by feature** (student, timelog, kiosk) rather than by layer (all controllers
in one folder, all services in another). When you add a feature, add a package for it.

### The layers inside a feature

```
Controller   (HTTP in/out, JSON)          e.g. KioskController
   │ calls
Service      (business rules, @Transactional)   e.g. KioskService, AutoCloseService
   │ calls
Repository   (database queries)           e.g. StudentRepository, TimeEntryRepository
   │ loads/saves
Entity       (a Java object = a table row)      e.g. Student, TimeEntry
```

- **Controllers** stay thin: translate HTTP to a service call and back. No business rules.
- **Services** hold the rules and define transactions.
- **Repositories** are interfaces; Spring Data writes the implementation.
- **Entities** protect their own consistency (e.g. `TimeEntry.closeByScan` refuses to close
  twice or close before the sign-in time).

---

## 3. Data model

```
student                                   time_entry
───────────────────────────────           ─────────────────────────────────────────
id               bigint PK                id             bigint PK
student_number   varchar(32) UNIQUE  ◀──┐ student_id     bigint FK → student.id
first_name       varchar(100)           └ signed_in_at   timestamptz  NOT NULL
last_name        varchar(100)             signed_out_at  timestamptz  NULL = still signed in
years_of_service integer NULL = Not set  close_reason   SCAN | AUTO_MIDNIGHT | MANUAL | NULL
  (1-12, V14)
grade_level      FRESHMAN..SENIOR | NULL
active           boolean                  needs_review   boolean
kind             STUDENT | MENTOR (V7)    signed_in_by_name, signed_out_by_name  boolean (V10)
version          integer (V3, optimistic lock)
created_at/updated_at timestamptz         version        integer (optimistic lock)
                                          created_at/updated_at timestamptz
```

- One **time entry** = one stretch of time in the shop. Sign-in creates it ("open",
  `signed_out_at` is NULL), sign-out fills in `signed_out_at`.
- This is a **time log**, not a login system. Students don't have accounts or sessions.
- The database **guarantees** a student never has two open entries
  (`uq_time_entry_one_open_per_student`, a partial unique index), and that sign-out is never
  before sign-in (`CHECK` constraints). Even buggy code can't store impossible data.
- Students are never deleted (`ON DELETE RESTRICT`); set `active = false` instead.
- `years_of_service` and `grade_level` replaced `graduation_year` in V14 (issue #47). Each press
  of "Advance years of service" is a row in `years_of_service_advance`, and the students it
  changed are in `years_of_service_advance_student`, so **Undo** can subtract 1 from exactly
  those students (`YearsOfServiceService`).

```
admin_account   (V2 - adults who can sign in to /admin; students never have accounts)
───────────────────────────────────────────────
id              bigint PK
username        varchar(50) UNIQUE, lower-case
display_name    varchar(100)
password_hash   varchar(255)   "{bcrypt}$2a$..." - never the password itself
role            ADMIN | MENTOR (read-only)  - V2's comment calls MENTOR "reserved"; it's in use now
active          boolean        deactivated = can't sign in
version         integer        optimistic lock (V3) - stale saves fail instead of overwriting
last_login_at, created_at, updated_at  timestamptz
```

```
time_entry_audit   (V4 - permanent history of admin changes to time entries; write-once)
───────────────────────────────────────────────
id                 bigint PK
time_entry_id      bigint        NOT a foreign key - history survives deleting the entry
student_id         bigint FK → student.id
action             ADDED | EDITED | DELETED | CONFIRMED
old_signed_in_at, old_signed_out_at   timestamptz   before the change (NULL for ADDED)
new_signed_in_at, new_signed_out_at   timestamptz   after the change (NULL for DELETED)
reason             varchar(500)  required, typed by the admin
admin_username     varchar(50)   who made the change
created_at         timestamptz
```

The full, commented schema is in
[`V1__init.sql`](../src/main/resources/db/migration/V1__init.sql),
[`V2__admin_accounts.sql`](../src/main/resources/db/migration/V2__admin_accounts.sql),
[`V3__optimistic_locking.sql`](../src/main/resources/db/migration/V3__optimistic_locking.sql),
[`V4__time_entry_audit.sql`](../src/main/resources/db/migration/V4__time_entry_audit.sql) and
[`V5__groups_and_season.sql`](../src/main/resources/db/migration/V5__groups_and_season.sql),
[`V6__forms.sql`](../src/main/resources/db/migration/V6__forms.sql),
[`V7__mentor_time.sql`](../src/main/resources/db/migration/V7__mentor_time.sql),
[`V8__profile_photos.sql`](../src/main/resources/db/migration/V8__profile_photos.sql),
[`V9__kiosk_notices.sql`](../src/main/resources/db/migration/V9__kiosk_notices.sql),
[`V10__kiosk_name_entry.sql`](../src/main/resources/db/migration/V10__kiosk_name_entry.sql)
(name-entry switch `shop_settings.kiosk_name_entry` and the "by name" marks on `time_entry`) and
[`V11__remove_photos_of_inactive_people.sql`](../src/main/resources/db/migration/V11__remove_photos_of_inactive_people.sql) and
[`V12__team_branding.sql`](../src/main/resources/db/migration/V12__team_branding.sql)
(team name/number and banner colours on `shop_settings`, and the `team_logo` table).

```
form_type (V6)                          student_form (V6) - a row = "turned in"
──────────────────────────────          ─────────────────────────────────────────
id           bigint PK                  student_id    FK → student   (RESTRICT)
name         varchar(80) unique (ci)    form_type_id  FK → form_type (RESTRICT)
description  varchar(300)               recorded_by   varchar(50)  admin username
sort_order   integer                    recorded_at   timestamptz
active       boolean (archived = false) PK (student_id, form_type_id)
version, created_at, updated_at
```

```
student_group (V5)                 student_group_member (V5)       shop_settings (V5 - exactly one row, id 1)
──────────────────────────         ─────────────────────────       ─────────────────────────────────────────
id                bigint PK        student_id  FK → student        kiosk_shows_season_progress  boolean (default false)
name              varchar(60)      group_id    FK → student_group  kiosk_name_entry             boolean (V10)
  (unique, ignoring case)            (ON DELETE CASCADE)           version                      integer
version, created_at, updated_at    PK (student_id, group_id)       (season_* columns moved to `season` in V15)
(required_minutes dropped in V15)
```

```
season (V15)                              season_requirement (V15)          season_student_years (V15)
────────────────────────────────          ───────────────────────────       ───────────────────────────────────
id           bigint PK                    season_id  FK → season (CASCADE) id                bigint PK
name         varchar(60)                  from_year  1-12  "and up"        season_id         FK → season (CASCADE)
season_type  NOT_SET|OFF_SEASON|          required_minutes  0-60000        student_id        FK → student
             COMPETITION                  PK (season_id, from_year)        years_of_service  1-12 | NULL = Not set
start_date, end_date  date                                                 frozen_at         timestamptz
  (≤ 366 days; EXCLUDE: no overlaps)                                       corrected_by      admin username | NULL
version, created_at, updated_at                                            UNIQUE (season_id, student_id)
```

```
student_photo (V8 - at most one per student or mentor; admin-only)
───────────────────────────────────────────────
student_id    bigint PK, FK → student.id (ON DELETE CASCADE)
content       bytea         the small JPEG itself (≤ 400 px, metadata stripped, ~20-40 KB)
content_type  varchar(30)   always image/jpeg today
width, height integer       of the stored JPEG
uploaded_by   varchar(50)   admin username
uploaded_at   timestamptz
```

```
student_notice (V9 - at most one per student or mentor; shown on the kiosk at sign-in)
───────────────────────────────────────────────
student_id   bigint PK, FK → student.id (ON DELETE CASCADE)
message      varchar(200)  not blank (CHECK)
show_once    boolean       deleted right after it has been shown
show_until   date NULL     last shop day to show it; NULL = until removed
set_by       varchar(50)   admin username
set_at       timestamptz
version      integer       optimistic lock (see "Kiosk notices" below)
```

```
team_logo (V12 - at most one row, id 1; PUBLIC - the kiosk shows it)
───────────────────────────────────────────────
id            smallint PK, CHECK (id = 1)
content       bytea         a small PNG (fits 80x80, transparency kept, metadata stripped)
width, height integer       of the stored PNG
uploaded_by   varchar(50)   admin username
uploaded_at   timestamptz   also the logo URL's ?v=... (new upload = new URL)

shop_settings, added by V12: team_name varchar(30) (shown in capitals), team_number integer NULL
(1-99999), banner_background / banner_text / accent_colour varchar(7) - "#rrggbb" only (CHECK)
```

```
compete_decision (V16 - admin "may compete" decisions; admins only)
───────────────────────────────────────────────
id           bigint PK
season_id    FK → season (CASCADE)   a Competition season
student_id   FK → student (CASCADE)
may_compete  boolean
reason       JOINED_DURING_COMPETITION | ADMIN_DECISION   (fixed list, no free text)
decided_by   admin username
decided_at   timestamptz
version      integer   optimistic lock
UNIQUE (season_id, student_id)
```

A student can be in several groups (`Student.groups`, `@ManyToMany`). Since V15 groups carry no
hours: a student's requirement is the `season_requirement` row with the highest `from_year` not
above their years of service **for that season** (`season_student_years`, else their current number).

---

## 4. The rules that keep this app correct

### Time

1. **Store instants.** Timestamps are `java.time.Instant` in Java and `timestamptz` in
   PostgreSQL - an exact moment, no time-zone ambiguity.
2. **Never call `Instant.now()` / `LocalDate.now()` in app code.** Inject `java.time.Clock`
   and call `clock.instant()`. Tests swap in a fake clock (`MutableClock`) to simulate
   midnight, DST changes, etc.
3. **Use `ShopCalendar` for anything about days.** "Today", "midnight", "hours on date X" -
   always via `ShopCalendar`. Don't do `instant.atZone(...)` yourself, and never assume a day
   is 24 hours: in New York it's 23 hours in March and 25 in November.
4. Day ranges are **half-open**: a day is `[midnight, next midnight)`. An entry auto-closed at
   exactly midnight belongs entirely to the previous day.

### Privacy (FERPA)

5. The kiosk shows only `Student.kioskDisplayName()` (first name + last initial), the
   outcome, and today's hours.
6. The kiosk API (`/api/kiosk/**`) never gets endpoints that list, search or return student
   records. Admin features go behind a login under `/admin`. **Name entry** is the one place
   the kiosk accepts a name: exact full name, exactly one active match, no suggestions, the same
   `UNKNOWN_NAME` answer for "none" and "several", and a reply with only the outcome and
   display name (`KioskService.scanByName`). Never add autocomplete or "did you mean".
7. Never log student names or IDs. Log internal ids (`entry 42`) and counts. Don't add
   `toString()` methods that print personal data.
8. No personal data in URLs - use POST bodies.

See the [Privacy and FERPA section of the README](../README.md#privacy-and-ferpa) for the full list.

### Database

9. **Never edit a migration that has been released.** Add a new `V<next>__description.sql`.
10. Entities and migrations must match - Hibernate checks at startup
    (`ddl-auto: validate`) and refuses to start otherwise.

### Security (admin area)

11. **Deny by default.** `SecurityConfig` ends with `anyRequest().denyAll()`. A new URL is
    unreachable until you add a rule. Put admin pages under `/admin/...` and they're protected
    automatically.
12. **Rules live in services, not controllers.** "Can't deactivate the last admin", "student
    IDs must be unique", password length... are enforced in `AccountService` / `StudentService`,
    so a new page or import can't skip them.
13. **Never handle plain passwords** beyond passing them to `AccountService`. Never log them,
    never put them back into a page (`AccountForm.clearPasswords()`).
14. **Every change-making request is a POST with a CSRF token** - use `th:action` on forms and
    Thymeleaf adds the token. Never change data in a GET handler. (This also matters for
    mentors: they may make some GET requests, never POSTs.)
15. **Two roles.** ADMIN can do everything; MENTOR may only GET the pages listed in
    `SecurityConfig.MENTOR_READABLE_PAGES`. New pages are admin-only unless you add them there.
16. **HTTPS is the proxy's job.** The app itself only speaks plain HTTP inside Docker; Caddy
    (`proxy/Caddyfile`) does HTTPS and adds `X-Forwarded-Proto: https`.
    `server.forward-headers-strategy: native` makes Tomcat trust that header from private
    addresses, so `request.isSecure()` is true, redirects stay on https:// and the session cookie
    is `Secure`. Keep URLs relative (`@{/admin/...}`) - never hard-code `http://`. Admin pages
    must stay under `/admin`: that's the path the proxy refuses to serve over plain HTTP.
    There's deliberately no HSTS header (it would break the plain-HTTP kiosk port).
17. **The public kiosk API is defended against abuse.** `KioskThrottle` pauses a computer after
    15 unrecognized scans in 2 minutes (only UNKNOWN_ID/UNKNOWN_NAME count; during the pause all
    its scans are refused so the answer can't reveal valid IDs). `KioskRequestSizeFilter` refuses
    bodies over 2 KB. If you add another public endpoint, give it the same treatment.
18. **Sign-in protections can't be switched off by flooding.** `LoginAttemptService` never drops
    an active lock-out or a recent count to save memory; when full of recent entries it fails
    closed. `ActiveAccountFilter` re-checks every admin request: deactivated, role changed, or
    password changed since this session signed in (a SHA-256 fingerprint of the stored hash in
    the session) → signed out. `KioskVisitSignOutFilter` also ends the session when the kiosk page
    (`/` or `/index.html`) is opened while signed in, and the top bar's **Kiosk** link
    (`/admin/kiosk`, a confirm page) signs out with `to=kiosk`, which the logout handler in
    `SecurityConfig` turns into a redirect to `/` (only that fixed target - no open redirect).
    **Idle sign-out** (`AdminIdleTimeout`, `static/admin/admin-idle.js`): an admin page with no
    activity for `soarin.admin-idle-timeout` (5 min) shows a 30-second "Still there?" banner, then
    opens `/`, which `KioskVisitSignOutFilter` turns into a sign-out. Activity pings
    `GET /admin/keep-alive` at most once a minute so long form-filling doesn't time out on the
    server; all admin tabs share one idle clock through `localStorage`. The server's own session
    timeout is the idle timeout + 2 minutes, as a backstop for closed browsers.
19. **Containers run with least privilege** (`docker-compose.yml`): `no-new-privileges` on all
    three, and the app drops every Linux capability. The proxy also caps request bodies at 8 MB.

---

## 4b. How the admin area works

### Signing in

1. Someone opens `/admin`. Spring Security sees they aren't signed in and redirects to
   `/admin/login` (`AdminLoginController` shows `templates/admin/login.html`).
   - If there are **no accounts at all**, the login page redirects to `/admin/setup` instead
     (`AdminSetupController`), the one-time "create the first admin" screen.
2. The login form POSTs to `/admin/login`. That URL has no controller of ours:
   - `LoginThrottleFilter` first refuses it if the username is locked out (5 recent failures).
   - Spring Security calls `AccountUserDetailsService.loadUserByUsername`, then checks the typed
     password against the stored BCrypt hash.
   - Success or failure is published as an event; `LoginEvents` updates the lock-out counter and
     `last_login_at`, and logs it.
3. On success the browser gets a session cookie and is sent to `/admin`.
4. On every later admin request, `ActiveAccountFilter` re-checks the account is still active
   and still has the role the session was signed in with, then the URL rules in
   `SecurityConfig` decide whether that role (ADMIN or MENTOR) may see the page.

### A typical admin page (Post/Redirect/Get)

```
GET  /admin/students/new      → controller puts an empty StudentDetails in the Model
                              → templates/admin/students/form.html renders the form
POST /admin/students          → Spring binds the form fields into StudentDetails,
                                @Valid runs its validation annotations
       ├─ errors?             → re-render the form with messages next to fields
       └─ OK                  → StudentService.create(...) (rules + save + log)
                              → redirect:/admin/students with a one-off "flash" message
GET  /admin/students          → list page shows the message once
```

Redirecting after a successful POST means pressing refresh can't submit the form twice.

---

## 5. Spring Boot in five minutes

Spring Boot does a lot "by magic". Here's what the annotations you'll see actually mean:

| Annotation | Meaning |
|---|---|
| `@SpringBootApplication` | Start here; scan this package and below for components. |
| `@Component`, `@Service`, `@RestController`, `@Configuration` | "Spring, create one instance of this class at startup." These instances are called **beans**. |
| Constructor parameters | **Dependency injection**: Spring passes in the beans a class needs. We never write `new KioskService(...)` ourselves. |
| `@Bean` (in a `@Configuration`) | "Call this method once and make the result a bean" - used for objects we don't own, like `Clock`. |
| `@Transactional` | Everything in this method is one database transaction: all saved or none. Changes to loaded entities are saved automatically at the end. Only works on `public` methods called from **another** bean. |
| `@Entity`, `@Table`, `@Column`, `@Id` | JPA: map this class to a table and fields to columns. |
| `@ManyToOne` | A relationship: many time entries belong to one student. |
| `@Version` | Optimistic locking: Hibernate detects if someone else changed the row since we loaded it. |
| `@Lock(PESSIMISTIC_WRITE)` | Adds `FOR UPDATE` to a query: lock the rows until our transaction ends. |
| `@Query` | Hand-written query in JPQL (uses class/field names, not table/column names). |
| `@Scheduled(cron = ...)` | Run this method on a timer. |
| `@ConfigurationProperties` | Bind settings from `application.yml` to a Java object. |
| `@ConditionalOnProperty`, `@Profile` | Only create this bean when a setting/profile is on. |
| `@PostMapping`, `@RequestBody` | Handle `POST` requests; turn the JSON body into a Java object. |
| `@ExceptionHandler` | Turn a specific exception into a specific HTTP response. |
| `@Controller` (vs `@RestController`) | Methods return a **template name** to render as HTML (e.g. `"admin/students/list"`), or `"redirect:/somewhere"`. |
| `Model` / `model.addAttribute("x", value)` | Hands values to the template, where they're `${x}`. |
| `@ModelAttribute("student") StudentDetails form` | Fill this object from the submitted form fields (matching names), and expose it to the template as `student`. |
| `@Valid` + `BindingResult` | Run the validation annotations (`@NotBlank`, `@Size`, `@Pattern`...) and collect the problems instead of failing. |
| `RedirectAttributes.addFlashAttribute` | A message that survives one redirect, then disappears. |
| `@PathVariable` / `@RequestParam` | Take a value from the URL path (`/students/{id}`) or the query string/form (`?q=...`). |
| `SecurityFilterChain` bean | Spring Security's configuration: URL rules, login page, logout, headers, extra filters. |
| `UserDetailsService` | How Spring Security looks up an account by username at sign-in. |
| `PasswordEncoder` | Hashes passwords and checks a typed password against a stored hash. |
| `@EventListener` | Run this method whenever an event of the parameter's type is published (e.g. a failed sign-in). |

Good references: the [Spring Boot reference guide](https://docs.spring.io/spring-boot/reference/),
[Spring Data JPA](https://docs.spring.io/spring-data/jpa/reference/),
[Spring Security](https://docs.spring.io/spring-security/reference/),
[Thymeleaf + Spring](https://www.thymeleaf.org/doc/tutorials/3.1/thymeleafspring.html), and
[Flyway](https://documentation.red-gate.com/fd). `templates/admin/fragments.html` has a
cheat-sheet of the Thymeleaf attributes used in this project.

---

## 6. Testing

```bash
mvn verify      # needs Docker running (Testcontainers starts PostgreSQL)
```

| Test class | Kind | What it covers |
|---|---|---|
| `time/ShopCalendarTest` | Unit (fast, no Spring) | Day boundaries in EST/EDT, 23- and 25-hour DST days, splitting time across midnight. |
| `student/StudentTest` | Unit | Display name (first + last initial), ID normalisation, `toString` leaks nothing. |
| `kiosk/KioskServiceTest` | Integration (real DB) | Toggle, today's hours, 60 s duplicate suppression, unknown/inactive/junk IDs, New York vs UTC day, stale entries, DST. |
| `timelog/AutoCloseServiceTest` | Integration | Midnight auto-close, idempotency, Pi-off-for-days catch-up, all four DST midnights. |
| `kiosk/KioskControllerTest` | Integration (HTTP) | JSON shape, privacy (no full name/ID in responses, no read endpoints), JSON-only, security headers, `nextScanInSeconds` countdown (60 → 45 → ... and rounding up). |
| `kiosk/KioskPageTextTest` | Unit (no Spring) | No emoji in `index.html`, `kiosk.js`, `kiosk.css` or the server's kiosk messages (issue #41). |
| `account/PasswordPolicyTest` | Unit | Minimum/maximum length, password ≠ username. |
| `account/LoginAttemptServiceTest` | Unit | Lock after 5 failures, unlock after 5 minutes, success resets, unknown usernames lock too, old failures forgotten, a flood of made-up usernames can't wipe a lock-out or a recent count, fails closed while flooded. |
| `kiosk/KioskAbuseTest` | Integration (HTTP) | 15 unrecognized scans pause that computer (even valid badges refused, nothing recorded), other computers unaffected, resumes after the pause; typed names count; real scans never count; window resets; oversized requests → 413. |
| `admin/KioskLinkTest` | Integration (HTTP, real login sessions) | Kiosk link for admins and mentors; confirm page with a required checkbox; confirming signs out and redirects to `/`; normal sign-out still goes to the login page and other `to` values are ignored; opening `/` while signed in signs out (kiosk still loads); kiosk files don't; confirm page needs sign-in. |
| `admin/PasswordChangeSessionTest` | Integration (HTTP, real login sessions) | An admin's reset signs out the person's sessions; changing your own password keeps this session but ends your others; unchanged sessions carry on. |
| `account/AccountServiceTest` | Integration | First-run setup only once, hashing, unique lower-case usernames, password changes/resets, can't deactivate yourself or the last admin. |
| `config/ProxyHeadersTest` | Integration (real Tomcat) | Behind the proxy (`X-Forwarded-Proto: https`): redirects stay on https://, session cookie Secure, no HSTS; without the header nothing changes. |
| CI job `https` | End-to-end (docker compose) | Caddyfile valid with HTTPS on/off; starts the whole stack, runs `scripts/setup-https.sh`, checks kiosk still on HTTP, admin redirects to HTTPS, HTTPS works with the saved certificate, Secure cookie, certificate download, and `--off`. |
| `admin/AdminIdleSignOutTest` | Integration (HTTP, real login sessions) | Every admin page (and the login page) loads `admin-idle.js` with the 5-minute / 30-second settings; script is public; keep-alive works for admins and mentors and redirects when signed out; opening `/` ends the session; server session timeout = idle + 2 min; configurable with a 1-minute minimum. |
| `admin/AdminSecurityTest` | Integration (HTTP) | Kiosk public / admin protected / deny-by-default, setup flow, CSRF, sign-in, lock-out, deactivation signs out, **every admin page renders**. |
| `groups/GroupServiceTest` | Integration | Create/edit/list, unique names ignoring case, hours and name validation, active member counts, delete keeps students. |
| `season/SeasonServiceTest` | Integration | Season validation, no overlaps, active season, hours rules validation/summary, copy from last season of the same type, requirement by years of service (not groups), YEARS_NOT_SET vs NO_REQUIREMENT, MET / ON_TRACK / BEHIND at an even pace, season clipping, before/after the season, inactive left out, kiosk progress on/off/hidden cases. |
| `season/SeasonYearsServiceTest` | Integration | Years of service frozen per season: Advance later doesn't change it, newcomers frozen when added, "Not set" filled in later, inactive seasons use today's number, admin corrections. |
| `season/SeasonMigrationTest` | Integration (Flyway) | V15 on old data: the old season becomes a "Not set" entry, group hours dropped; the database refuses overlapping seasons. |
| `admin/SeasonAdminTest` | Integration (HTTP) | Seasons pages: add + hours, bad hours keep what was typed, overlap message, carried-over season must get a type, correct years (only rows the admin changed; an out-of-date page is refused), delete needs the tick box, report uses the active or picked season (with query parameters, also as a mentor), gaps, mentors refused. |
| `qualification/QualificationServiceTest` | Integration | Qualification rules: in progress while the off-season runs, not qualified after, joined after the off-season = new member (joined on its last day isn't), frozen years survive Advance, pairing with the latest Off-season before the competition (Not set ignored), no off-season, zero hours = qualified, decisions replace the result and record who/when, clear, competition seasons only. |
| `admin/QualificationAdminTest` | Integration (HTTP) | Qualification page with and without `?season=`, no competition season, mentors get 403 for page/CSV/decisions and don't see the card, decision form saves and clears, unknown choice refused, CSV columns and the download log (no results logged). |
| `kiosk/KioskSeasonProgressTest` | Integration (HTTP) | No `season` in the scan JSON by default; exact season line when turned on; never for unknown IDs. |
| `forms/FormServiceTest` | Integration | Column order and unique names, archive keeps records, delete only when unused, grid rows/missing/filters, tick/untick, two open pages don't undo each other, archived/missing rejected, strict cell parsing, per-student status. |
| `admin/MentorTimeTest` | Integration (HTTP) | Mentors: add/list separately, unique badge IDs across kinds, student/mentor pages 404 across kinds, no groups, kiosk scan without season line, Mentor time report/CSV vs. team time/daily/roster/forms/requirements kept apart, import refuses mentor IDs, timesheet + dashboard, mentor logins read-only. |
| `admin/FormsAdminTest` | Integration (HTTP) | Grid render + save (filter kept), garbled cells, CSV (formula-looking form name in header neutralized), manage form types (incl. unreadable order), delete in use refused, student page summary, mentors read-only. |
| `admin/GroupsAndSettingsAdminTest` | Integration (HTTP) | Group CRUD, group checkboxes (incl. untick-all), CSV import keeps groups, season + kiosk settings, Required shop time page and exact CSV, mentor view-only. |
| `admin/MentorAccessTest` | Integration (HTTP) | Mentors: every read-only page 200; edit pages, accounts and all CSVs 403; every change (POST) 403 and nothing changes; own password change works; admin-only buttons hidden. |
| `photos/PhotoProcessingTest` | Unit | Shrinks big photos to 400 px (keeps small ones), transparency → white, EXIF/GPS removed, phone photos marked as rotated turned upright (both byte orders; broken EXIF ignored), GIF/text/empty/truncated files refused, a huge "decompression bomb" PNG refused before decoding. |
| `branding/BannerColoursTest` | Unit | Only `#rrggbb` codes accepted (CSS-injection attempts refused), WCAG contrast maths, presets valid, darker accent shade, `theme.css` content, banner text "NAME · Team N", team number parsing. |
| `branding/TeamLogoProcessingTest` | Unit | Logos fit 80×80 keeping their shape (small ones not enlarged), transparency kept, JPEG in → PNG out, PNG text chunks stripped, GIF/SVG/empty/truncated refused. |
| `admin/BrandingSettingsAdminTest` | Integration (HTTP) | Name/number saved and shown in the top bar, tab titles, login page and kiosk JSON; bad values refused; name HTML-escaped; colours in `theme.css` and its versioned URL; unreadable/invalid colours refused; logo upload/replace/remove, public PNG with transparency; mentors and anonymous can't change anything; kiosk banner files public. |
| `admin/PhotoAdminTest` | Integration (HTTP) | Upload → JPEG ≤ 400 px + edit page, replace, remove, friendly error for non-photos, mentor photos return to the mentor page, unknown person 404, no photo box on Add pages, thumbnails for admins, mentor logins 403 and no photo links, kiosk (signed out) can't fetch. |
| `notices/NoticeServiceTest` | Integration | Set/replace/remove, whitespace tidied, empty/too long/past date/unknown person refused, until-removed vs show-once, "show until" includes that whole New York day then the notice is cleaned up, an admin's change during a kiosk scan isn't lost, `toString` hides the message. |
| `kiosk/KioskNameEntryTest` | Integration (HTTP) | Sign in/out by typed name (capitals/spaces ignored, 60 s rule, entries marked), reply has no hours/season/notice and a show-once notice isn't used up, badge scans unchanged, mentors too; none vs several matches give identical replies and record nothing, partial names and single words don't match, deactivated people refused, typed text never echoed; switch on by default, off → NAME_ENTRY_OFF, mentor logins can't change it; "by name" shown on the timesheet and who's-in list. |
| `kiosk/KioskNoticeTest` | Integration (HTTP) | `notice` in the scan JSON only on SIGNED_IN (not repeat scans, sign-out or unknown IDs), show-once only at the next sign-in, markup stays plain text. |
| `admin/NoticeAdminTest` | Integration (HTTP) | Add from the edit page (warning shown), untick/clear saves them off, friendly errors (empty, past or garbled date), remove, mentors' notices, no box on Add pages, 📌 badge for admins only, mentor logins 403, unknown person 404. |
| `admin/AddAnotherStudentTest` | Integration (HTTP) | Add page focuses the badge box (edit page doesn't); "Save and add another" returns to an empty form keeping years of service, grade level and groups and makes itself the default button; "Save and finish" goes to the list; a duplicate badge shows the error and keeps the batch going. |
| `admin/StudentAdminTest` | Integration (HTTP) | Add/edit/validate/duplicate IDs, ID change keeps history, deactivate → kiosk "not recognized", search & filters, CSV upload; years of service (default 1, Not set, 1-12 only) and grade level on the form; list columns, "years of service not set" filter (opened with query parameters) and admin-only reminder. |
| `admin/YearsOfServiceAdvanceTest` | Integration (HTTP) | Advance years of service: confirmation page, only active students with a number (Not set, 12, inactive, mentors untouched, grades unchanged), tick box required, stale page/double submit refused, "last advanced by", 6-month warning, Undo reverts exactly the changed students, mentors refused. |
| `student/StudentImportServiceTest` | Integration | Valid files, Excel quirks (BOM, CRLF, Title Case headers, quoted commas), upsert/reactivate counts, all-or-nothing errors with line numbers; years of service/grade level columns (new students default to 1, empty cells keep saved values), old graduation_year files refused. |
| `student/YearsOfServiceMigrationTest` | Integration (Flyway) | V14 on old data: graduation years 2027-2030 become Senior..Freshman (others blank), years of service starts Not set, graduation_year is gone. |
| `timelog/TimesheetCorrectionServiceTest` | Integration | Fix/confirm auto-closed entries, add missed entries (counted at the kiosk), every rule (order, future, 24 h, overlap, reason, open entries), delete keeps history, audit rows, fall-back DST night. |
| `timelog/TimesheetServiceTest` | Integration | Timesheet grouped by day, midnight split like the kiosk, open entries, default/custom/invalid ranges. |
| `admin/TimesheetAdminTest` | Integration (HTTP) | Review list, confirm (CSRF required), fix via the form's datetime values, add, delete with reason, redirects, bad ranges, 404s. |
| `reports/ReportRangeTest` | Unit | Presets (incl. January's "last month"), defaults, backwards / too-long ranges. |
| `reports/SortColumnsTest` | Unit | Column sorting: defaults, first-click direction (text A→Z, numbers biggest first), empty values last, numeric IDs, unknown keys fall back, heading links/aria-sort. |
| `admin/TimesheetLinksTest` | Unit | Report name → timesheet links: only id + dates, ranges over 92 days shortened, one-day links, bad dates. |
| `admin/ReportSortingAndLinksTest` | Integration (HTTP) | Names link to timesheets in every report (also for mentor logins), daily newest first, every heading of every report sorts page + CSV, CSV follows the page order, individual CSV newest day first. |
| `reports/CsvExportTest` | Unit | BOM + header, quoting, formula-injection neutralizing (text only, not numbers), decimal hours. |
| `reports/ReportServiceTest` | Integration | Team totals/days/visits, who is listed (active with zero, inactive only with time), clipping to the range, midnight split, review counts, open entries, daily attendance, individual entries. |
| `admin/ReportAdminTest` | Integration (HTTP) | Pages render, exact CSV content and headers (file names, no-store), formula names neutralized, roster re-import format, bad ranges, 404, sign-in required. |

Integration tests extend `support/IntegrationTest`, which starts the app once against a
throwaway PostgreSQL container, turns the scheduler off, empties the tables and resets the fake
clock before every test. To control time in a test:

```java
setNow("2026-11-14T23:59");             // New York local time
clock.advance(Duration.ofSeconds(30));  // move forward
```

To test an admin page, create the account first, then act as it:

```java
createAdmin("chris");                                   // real account (ActiveAccountFilter checks it)
mvc.perform(post("/admin/students")
        .with(user("chris").roles("ADMIN"))             // "signed in as chris"
        .with(csrf())                                   // include the CSRF token, like a real form
        .param("studentNumber", "123").param("firstName", "Ada").param("lastName", "Lovelace"));
```

**When you fix a bug, first write a test that fails because of it.** When you add a rule, add
tests for its edges (exactly 60 seconds, exactly midnight, DST days).

---

## 7. How to add the planned features

These are suggestions to keep the code consistent - adapt as needed.

### Adding a database column or table

1. Create `src/main/resources/db/migration/V5__add_student_group.sql` (next number, short
   description, two underscores).
2. Update/add the entity class to match.
3. Run `mvn verify` - Hibernate validation will tell you if they don't match.
4. The next release is then **"Database change: yes"** in `CHANGELOG.md`: rolling back past it
   means restoring the pre-update backup (see the next section). Never edit a migration that
   has already been released; add a new one.

### Versions, releases and updating a Pi (already built, GitHub issue #51)

- **The version number** lives only in `pom.xml` (`<version>`, Semantic Versioning). The
  `build-info` goal of the Spring Boot Maven plugin copies it into the jar, Spring Boot turns
  that into a `BuildProperties` bean, and `config/AppVersion` (bean name `appVersion`) hands it
  to the templates: `admin/fragments.html :: footer` (signed-in pages only) and the "About this
  install" box on Settings. It's **not** on the kiosk, on purpose. Every signed-in admin template
  includes the footer just before `</body>`; add it to new pages too.
- **Release vs. development numbers.** A release commit's `pom.xml` says `X.Y.Z`; straight after
  tagging, `main` moves to the next `X.Y.Z-dev` (docs/RELEASING.md §6). `AppVersion.isRelease()`
  is true only for a plain `X.Y.Z`; otherwise `display()` adds "(development build, not a
  release)", Settings explains it, and `logReady()` logs a warning line *after* the unchanged
  "ready" line. `update.sh` refuses a tag whose `pom.xml` has a `-dev` number.
- **The "ready" log line.** When the app has started, `AppVersion.logReady()` logs
  `Soarin Timesheet version X is ready`. `scripts/update.sh` and `scripts/rollback.sh` wait for
  that exact line. `AppVersionTest` fails if it and `READY_MESSAGE` in `scripts/update-common.sh`
  drift apart.
- **The scripts** (`update.sh`, `rollback.sh`, shared helpers in `update-common.sh`) are plain
  bash with a `--dry-run` mode. Things worth knowing before changing them:
  - Each script's steps are inside a `main()` function, called on the last line. The scripts run
    `git checkout`, which replaces the script file *while bash is reading it*; the function makes
    bash read everything first.
  - After switching the code, a script must not call other scripts from `scripts/`, because they
    are now the *other* version's copies. That's why `restore_backup` in `update-common.sh`
    repeats `restore.sh`'s steps.
  - "Did the database change?" = did any file under `db/migration` change between the two
    commits (`migration_changes`). No database-schema changes happen any other way.
  - `backups/update-history.tsv` records each update/rollback; `rollback.sh` undoes only the
    last update, once. `staging-rehearse.sh` adds a `reset` line when it replaces all data.
  - `staging-rehearse.sh <from> <to>` (staging only) exists because staging follows `main`: its
    database is newer than any release. It puts the *data* back too (a saved
    `backups/release-<from>.dump`, or an empty database + demo profile), then runs `<from>`'s own
    `update.sh` (or UPDATING.md §3 when `<from>` predates `update.sh`), and saves
    `backups/release-<to>.dump` for next time.
  - `git fetch` errors are captured (`fetch_tag` / `fail_fetch`) and explained in plain words
    instead of showing git's raw "fatal: couldn't find remote ref".
  - CI runs `shellcheck -x` and an end-to-end job (`update-rollback` in `ci.yml`) that makes
    throwaway local tags and really updates and rolls back a running stack. Run your change
    through it.
- **The process** for people: [`docs/RELEASING.md`](RELEASING.md) (owner: number, notes, staging
  rehearsal, tag from the owner's own computer, then the `-dev` bump) and
  [`docs/UPDATING.md`](UPDATING.md) (whoever runs the live Pi). The Pi never contacts the internet
  except the `git fetch` of the one release someone asked for.

### Adding an admin page or section

1. Put the rules in a service (e.g. `timelog/CorrectionService`) with `@Transactional` methods
   that take the acting admin's username and log what they did.
2. Add a controller in `org.soarin.timesheet.admin` mapped under `/admin/...` (protected
   automatically). Follow `StudentAdminController`: GET shows a form, POST validates, calls the
   service, then redirects with a flash message.
3. Add templates under `templates/admin/<section>/`, starting each with the `head`/`nav`
   fragments from `templates/admin/fragments.html`. No inline scripts or styles (CSP).
4. Add a link in the `nav` fragment and a card on `templates/admin/home.html`.
5. Add the page to `AdminSecurityTest.EveryPageRenders` and write tests for the rules.

### Roles: admins and read-only mentors (already built)

- `AccountRole` has `ADMIN` (everything) and `MENTOR` (look, don't touch; no CSV downloads).
- **Server-side rules:** `SecurityConfig.MENTOR_READABLE_PAGES` lists the pages mentors may
  GET; `/admin/account/password` is open to both roles; everything else under `/admin` is
  `hasRole(ADMIN)`. So every POST, every `.csv` and the accounts pages are admin-only by default.
- **Templates** hide admin-only buttons with `sec:authorize="hasRole('ADMIN')"` - that's only
  tidiness; the rules above are the real protection.
- **Role changes** (`AccountService.setRole`) take the same table lock and last-admin check as
  deactivation, and `ActiveAccountFilter` signs the person out on their next click if their role
  in the database no longer matches their session.

- **Deleting accounts (issue #37):** `AccountService.deleteAccount` only deletes an account that is
  already deactivated and isn't yours, under the same table lock. Nothing has a foreign key to
  `admin_account` - history stores the username as text (`time_entry_audit.admin_username`,
  `student_form.recorded_by`) - so a delete can't orphan or cascade into history. To stop a new
  account reusing the name and "inheriting" that history, the username is written to
  `retired_username` (`V13`) in the same transaction, and `createAccount` refuses retired names.

**Letting mentors see a new page:** add its URL to `MENTOR_READABLE_PAGES` (GET only, never a
page that changes data), hide any edit buttons on it, and add it to `MentorAccessTest`
(`mentorCanViewTheReadOnlyPages`). **A new admin-only page needs nothing extra** - it's
protected automatically; add it to `mentorCannotOpenEditPagesAccountsOrDownloads`.

### Changing time entries (how corrections work - already built)

All admin changes to time entries go through `timelog/TimesheetCorrectionService`. It:

1. Row-locks the student (the same lock the kiosk takes), then loads the entry, so a correction
   and a scan never interleave.
2. Converts the admin's New York wall-clock input with `ShopCalendar.atShopTime`.
3. Checks the rules (order, not in the future, ≤ 24 h, no overlaps, reason required, only
   today's current entry may stay open).
4. Changes the entry through `TimeEntry.manual / correct / markReviewed`.
5. Writes a `TimeEntryAudit` row in the same transaction.

If you add a new way to change entries (e.g. a bulk "sign everyone out" button), add it to this
service so it gets the same checks and audit trail - never change entries directly from a
controller.

### Groups, seasons and required hours (already built; reworked in issue #48)

- `groups/GroupService` - group names only. Membership is set on the student form
  (`StudentDetails.groupIds` → `StudentService.applyGroups`); `null` means "leave groups alone",
  which is how the CSV import keeps them.
- `season/SeasonService` - the seasons list (no overlaps: checked here for a friendly message,
  and by the database's `EXCLUDE` constraint as a backstop), each season's "from year N and up"
  `HourRule`s, "copy hours from the last season of the same type", the **Required shop time**
  report for the active (or a chosen) season (statuses MET / ON_TRACK / BEHIND / NOT_STARTED /
  YEARS_NOT_SET / NO_REQUIREMENT, with "on track" meaning at least an even share of the requirement
  for how far through the season we are), `kioskProgressFor`, and the kiosk switches in `shop_settings`.
- `season/SeasonYearsService` - years of service **frozen per season** so "Advance years of
  service" can't change an earlier season's result (#49 depends on this). Rows are recorded only
  for the active season: at start-up and nightly (`SeasonYearsScheduler`), when the report opens,
  when a season is saved, and when a student is added (`StudentAddedEvent`). A "Not set" row is
  filled in once the student's number is set; admins can correct rows per season.
- Time is always counted with `ReportService` (team time for the report, `studentEntries` for the
  kiosk), so the hours match every other page.

### Forms (already built)

- `forms/FormType` (JPA entity) is a kind of form; `forms/FormRecordRepository` reads/writes
  `student_form` with plain SQL (`NamedParameterJdbcTemplate`) because each row is just a pair of
  ids plus who/when. Both run in the same transaction inside `FormService`.
- **Saving the grid applies only the difference** between the boxes ticked when the page was drawn
  (hidden `was` fields) and the boxes ticked now (`done`) - so two admins saving different cells
  don't undo each other. Keep that if you change the grid.
- Archive (hide, keep records) vs. delete (only when unused: the `student_form` foreign key is
  `ON DELETE RESTRICT`).
- Want a "forms missing" notice somewhere else? Use `FormService.statusFor(studentId)`. Don't show
  form status on the kiosk.

### Mentor time (already built) - mentors live in the `student` table

**Design decision (V7):** mentors who scan in are rows in `student` with `kind = 'MENTOR'`
(`PersonKind`). An earlier version of this guide suggested a separate `mentor` table; we chose
the `kind` column instead because mentors then reuse the kiosk toggle, midnight auto sign-out,
review queue, timesheets, audited corrections and individual CSV with **zero duplicated code**.
Think of the `student` table as "people who scan in".

The rule that keeps it safe: **anything about students must ask for students.**
- `StudentService.search(text, filter)` returns students only; pass a `PersonKind` to get mentors.
- `ReportService.teamTime(range)` = students; `teamTime(range, MENTOR)` = Mentor time.
  `daily` and `roster` are students only. Inside, `forEachEntryDay` skips the other kind.
- `StudentRepository.findActiveWithGroups` (requirements) and the forms grid are students only.
- **Group mentors (issue #46):** mentors *can* be in groups, sharing the `student_group_member`
  table with students. So every "members of a group" query filters by kind
  (`findMembersOfGroup` = students, `findMentorsOfGroup` = mentors, `countActiveMembers` = students),
  and `SeasonService.requirementFor` returns zero for any mentor - that one check covers the kiosk
  season line and the Required shop time report.
- The roster CSV import refuses a mentor's badge ID.
- `StudentAdminController` 404s for mentor ids and `MentorAdminController` 404s for student ids.

When you add a student feature, filter by kind and add a line to `MentorTimeTest` proving mentors
stay out. A mentor's badge row is unrelated to a mentor *login* (`admin_account` role MENTOR).

### Adding a report (the `reports` package - already has team time, daily, roster, individual)

1. Add a method to `ReportService` that takes a `ReportRange`. Reuse its private
   `forEachEntryDay(...)`, which loads every entry in the range in one query and hands you each
   entry's time per shop day (already clipped to the range and split at midnight). Never group by
   the UTC date in SQL.
2. Add a `ReportCsv` method that turns the result into rows. Pass text as `String` (it gets
   formula-injection protection) and hours via `CsvExport.hours(...)`.
3. Add two GET handlers to `admin/ReportAdminController` (page + `.csv`), using its
   `rangeForPage` / `rangeForDownload` / `download` helpers and `logExport`. Keep file names free
   of student names.
4. Add a template under `templates/admin/reports/` using the `rangePicker` fragment, a card on
   `reports/index.html`, and tests (service numbers + exact CSV content).
5. **Sortable columns:** list the columns in `admin/ReportColumns` (`.text(...)` for A→Z-first,
   `.number(...)` for biggest/newest-first), and in the handlers call
   `ReportColumns.X.resolve(sort, dir)` + `.sorted(rows, order)` for both the page and the CSV, and
   put `order.keeping(...)` in the model as `sort`. In the template, make each `<th>` sortable with
   `th:insert="~{admin/fragments :: sortLink('Label', 'key')}"` and pass `sort`/`dir` on the
   Download CSV link. `ReportSortingAndLinksTest` clicks every heading - add the new keys there.
6. **Names:** link a person to their timesheet with
   `th:with="timesheetUrl=${@timesheetLinks.forRange(person, from, to)}" th:href="@{${timesheetUrl}}"`
   (`admin/TimesheetLinks`) - it only puts the internal id and dates in the URL, and fits the
   timesheet page's 92-day limit. (Don't call the bean inside `@{...}` directly: Thymeleaf
   evaluates link URLs in restricted mode, which forbids bean calls.)

The **Required shop time** report is the exception to step 1: it covers the season rather than a
chosen range, so it lives in `SeasonService.requirementReport` (with `season/RequirementCsv`).
**Mentor time** needs mentor records first (see above).

### Season progress on the kiosk (already built, off by default)

`KioskService` adds `SeasonService.kioskProgressFor(student)` to `ScanResult.season`;
`KioskController` sends it as the optional `season` object and `kiosk.js` shows one line. It is
empty unless the Settings switch is on, the season is under way, and the student has a
requirement. Anything else added to the kiosk must follow the same opt-in, minimal approach.

### Kiosk notices (already built)

- `KioskService.scan` calls `NoticeService.takeForSignIn` **only** after it has recorded a
  sign-in, inside the same transaction - so a "show once" notice is used up only if the sign-in
  is really saved. The message travels in `ScanResult.notice` → `ScanResponse.notice` →
  `kiosk.js`, which shows it with `textContent` (never `innerHTML`) and keeps the result on screen
  for 12 s instead of 5.
- **A scan must never fail because of a notice.** Deleting a show-once notice uses
  `StudentNoticeRepository.deleteIfUnchanged` (delete *where version = the one read*): if an admin
  saved a new notice at that instant, nothing is deleted and no error is raised. The admin side is
  the one that gets an "optimistic lock" error in that race, and `NoticeAdminController` turns it
  into "the notice changed at the same moment - please check and save again".
- Anything else you add to the kiosk screen must follow the same rules: minimal, opt-in, and
  remembering that the screen is visible to everyone in the shop.

### Profile pictures (already built, admin only)

- **Deactivating a person deletes their photo.** `StudentService.setActive(id, false, ...)`
  publishes a `PersonDeactivatedEvent`; `PhotoService.onPersonDeactivated` (an `@EventListener`)
  deletes the photo inside the same transaction. The event keeps the `student` package free of
  dependencies on features built on it - use the same event if another feature needs to tidy up
  when someone leaves. `V11` applied the rule once to people who were already inactive.
- `PhotoAdminController` has three URLs under `/admin/people/{id}/photo` (view, upload, delete).
  They are **not** in `SecurityConfig.MENTOR_READABLE_PAGES`, so only admins reach them; the
  list/timesheet templates hide the `<img>` from mentors with `sec:authorize` as well, so mentor
  pages don't even contain a broken image.
- `PhotoService.process` does all the checking: JPEG/PNG only (by content, not file name),
  refuses anything over 50 megapixels *before* decoding it (a tiny file can claim a huge size
  and exhaust the Pi's memory), shrinks to 400 px, flattens transparency onto white and
  re-encodes as JPEG **without metadata** - that is what removes GPS location from phone photos.
  Because that also drops the EXIF "Orientation" tag phones use for portrait shots,
  `ExifOrientation` reads that one tag first and turns the pixels to match.
  The original upload is never stored.
- **Design decision: photos are stored in the database** (`student_photo.content`, `bytea`),
  not as files on a Docker volume as first planned. At ~30 KB each, a whole team is a few MB;
  keeping them in PostgreSQL means `scripts/backup.sh` / `restore.sh` already include them,
  there's no second volume to forget when moving to a new Pi, and deleting a person can't leave
  orphan files. If photos ever become large or numerous, revisit this.
- Upload size limits are in `application.yml` (`spring.servlet.multipart`, 5 MB per file);
  a bigger file gets the friendly "413" message on `error.html`.
- The `?v=<upload time>` on the edit page's `<img>` URL makes the browser fetch a new photo
  immediately after a replace.

### Team name, logo and banner colours (already built - `branding` package)

- **One place to read it:** `BrandingService.current()` returns a `Branding` record (plain
  values). Admin templates call it as `${@brandingService.current()}` in the `head` and `nav`
  fragments of `templates/admin/fragments.html` (`th:with` keeps one call per fragment). There is
  no cache on purpose - it's a primary-key read, and nothing can go stale.
- **The kiosk** is a static page, so `static/kiosk-banner.js` fetches `GET /branding/info` (JSON)
  and fills in `<header id="banner">`, re-checking every minute so an open kiosk follows changes.
  It's a separate file from `kiosk.js` so the scanning code isn't touched by branding work.
- **Colours and the CSP:** the Content-Security-Policy forbids inline styles, so colours reach
  pages through a generated stylesheet, `GET /branding/theme.css`, containing only CSS variables
  (`--banner-bg`, `--banner-text`, `--accent`, `--accent-dark`) that `admin.css` and `kiosk.css`
  use. Because this stylesheet is on every page (including the public kiosk), **only validated
  `#rrggbb` codes** are ever stored (`BannerColours.normalise`, plus a database CHECK) - never let
  free text into it. Contrast must be ≥ 4.5:1 (WCAG AA) for banner text/background and for white
  on the accent. The kiosk result colours (green/blue/amber/red) are fixed in `kiosk.css` and must
  stay that way.
- **Logo:** `TeamLogoProcessing` reuses `photos.SafeImageDecoder` (content check, 50-megapixel
  limit before decoding, subsampled decode for the 1 GB Pi), fits it into 80×80 on a transparent
  canvas, and writes a fresh PNG (no metadata). Stored in the database like photos, so backups
  include it.
- **Public URLs:** `SecurityConfig.PUBLIC_BRANDING` allows GET only on the three `/branding/...`
  URLs without sign-in. Changing anything is `POST /admin/settings/...` (admins only).
