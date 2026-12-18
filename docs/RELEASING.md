# Making a release (checklist for the project owner)

A **release** is a numbered version (e.g. `v1.2.0`) that the **live Pi** may install. The
person who runs the live Pi installs it with `scripts/update.sh v1.2.0`
([docs/UPDATING.md](UPDATING.md)).

**The rules:**

- **Staging follows `main`; the live Pi installs only releases.** Every merged pull request goes
  to the staging Pi. Nothing reaches the live Pi until it's in a release.
- **A release must have run on the staging Pi first**, including an *update* from the previous
  release with a copy of realistically-shaped data (never real student data off the live Pi;
  use the demo profile or made-up rows).
- **One place for the number:** `<version>` in `pom.xml` (the one right after
  `<artifactId>soarin-timesheet</artifactId>`, **not** the Spring Boot one above it). The admin
  footer shows it, and `update.sh` refuses a tag whose `pom.xml` says something else.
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

- [ ] `pom.xml`: set our `<version>` to the new number **without the `v`** (e.g. `1.2.0`).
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

## 4. Test it on staging

- [ ] Put the staging Pi on the **previous** release first, with test data in it:
      `git fetch origin --tags && git checkout --detach v1.1.0 && docker compose up -d --build`
- [ ] Then update it **the way the live Pi will**, with a *temporary* tag that exists only on
      the staging Pi (the real one comes in step 5, after testing):
      ```bash
      git fetch origin
      git tag v1.2.0 origin/main                   # temporary, staging only - never pushed
      SOARIN_UPDATE_REMOTE=. scripts/update.sh v1.2.0
      ```
      (`SOARIN_UPDATE_REMOTE=.` makes the script take the release from this folder instead of
      downloading it from GitHub, where the tag doesn't exist yet.)
      Check the notes it prints, the backup, and that the footer says the new version.
- [ ] Click through what changed, and do the release's extra steps.
- [ ] **Try `scripts/rollback.sh`** and make sure the previous version comes back (and, for a
      database change, that the data from before the update is there). Then update again.
- [ ] Afterwards, delete the temporary tag and put staging back on `main`:
      `git tag -d v1.2.0 && git checkout main && git pull && docker compose up -d --build`.
      (Deleting it matters: the real tag from step 5 is a different git object, and git won't
      download a tag over an existing one with the same name.)

## 5. Tag it and publish (the one step that makes it real)

From the merged release commit on `main`:

```bash
git fetch origin
git tag -a v1.2.0 -m "v1.2.0" origin/main     # or the exact commit that was tested
git push origin v1.2.0
```

Then on GitHub: **Releases → Draft a new release** → choose tag `v1.2.0` → title `v1.2.0` →
paste the `CHANGELOG.md` entry → **Publish release**. Everyone watching releases gets an email.

**Never move or delete a tag once pushed.** If a release is wrong, make a new one (v1.2.1).
`update.sh` refuses a tag that changed under it, on purpose.

## 6. Tell the person who runs the live Pi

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
2. Test on staging (section 4). There's no previous release yet, so test the first-update steps
   from UPDATING.md §3 instead: put staging on the commit the live Pi runs, then follow §3.
3. Tag and publish `v1.0.0` (section 5).
4. Ask the person who runs the live Pi to follow **UPDATING.md §3, "The very first update"**,
   and to send you the `git log -1 --oneline` line first.

## Later: ready-built images

Today every Pi builds the app itself (10-15 minutes). If that gets painful, CI could publish
ready-built images for each tag, so updating and rolling back take about a minute. That's a
bigger change (a package registry, and a different `docker-compose.yml`) and isn't done yet.
