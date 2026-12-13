# Development and deployment

## Repositories

`royal` (API, `specs/`) and `royal_admin` (Flutter web dashboard), siblings under `~/git`. The originals `guest`,
`guest_dashboard`, `wizard`, `waha_platform` are never modified.

## Run locally

```bash
# API + MySQL + dashboard + payment return page
cd royal && cp .env.example .env     # set passwords and the first admin
../royal_admin/scripts/build_release.sh prod   # or build_debug.sh dev build
docker compose up -d --build
```

| Service | Address |
|---|---|
| Dashboard | http://localhost:8001 |
| API | http://localhost:8086 |
| MySQL | localhost:3312 |
| Payment return page | port 8002 |

Tests: `mvn test` in `royal` (needs Docker), `flutter test` in `royal_admin`.

## Build workflow (from Waha Platform)

| Script | Does |
|---|---|
| `royal_admin/scripts/build_debug.sh [env] [run\|build]` | debug run/build, no version change; falls back to `config/<env>.example.json` |
| `royal_admin/scripts/build_release.sh <env>` | bumps `pubspec.yaml` (`tool/bump_version.py`: patch +1, build number = today), then `flutter build web --release --dart-define-from-file=config/<env>.json` |
| `config/<env>.json` | git-ignored; copy from `*.example.json`. Holds `API_BASE_URL` |

## Server address at run time (from Waha Platform)

The dashboard picks the API address in this order: **(1)** the address saved on this device, **(2)** `web/config.json`
next to the app, **(3)** `API_BASE_URL` from the build, **(4)** `http://localhost:8086`.

- "Change server" on the sign-in page (and on the offline page) opens the Server connection screen.
- The new address is tested first (`GET /api/health` must answer `{"status":"UP"}`); only then is it saved, the old
  session ended and the app reconnected. A failure changes nothing.
- It is stored in browser local storage, so it survives restarts. "Use the default server" removes it.
- If the server cannot be reached the app shows the address, a countdown and retries after 10 s, doubling up to 5 min.
- The API's `CORS_ALLOWED_ORIGINS` must include the dashboard's origin, whatever server it points to.
- Operators can also change the default for everyone by editing `config.json` on the web server; no build.

## Configuration (environment)

`DB_*`, `ADMIN_USERNAME` / `ADMIN_PASSWORD` (first SUPER_ADMIN of the owner company), `CORS_ALLOWED_ORIGINS`,
`SELF_REGISTRATION`, `SUBSCRIPTIONS_ENABLED`, `TRIAL_DAYS`, `GRACE_DAYS`, payment gateway keys (owner company only).
See `.env.example`.

Photos are stored under `MEDIA_DIR` (Docker volume `media-data`): back it up with the database.

## First admin and recovery

On an empty database the API creates the first admin (`ADMIN_USERNAME` / `ADMIN_PASSWORD`, default `admin` / `admin`,
company code `owner`); it never touches an existing account. `scripts/admin-create.sh` creates it if missing and
`scripts/admin-reset.sh [--company <code>] [--username <name>]` restores the password, the role and an active account
without a portal sign-in. Both run the application's own code in a one-off container. Change the password at once.

## Backups

`scripts/backup.sh` and `scripts/restore.sh` dump and restore the whole database, so every company at once.
