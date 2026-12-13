# Installing ROYAL

This installs ROYAL on one Linux computer, used from that computer. For use by other computers or
tablets, or over the internet, continue with [DEPLOYMENT.md](DEPLOYMENT.md).

## 1. What you need

- Docker with Compose v2 (`docker compose version`).
- Flutter 3.44 or newer (`flutter --version`), to build the dashboard.
- `git` and `openssl`.
- Free ports 3312, 8086, 8001 and 8002.
- An internet connection while installing. The running app needs none, except for online payments.

Java and MySQL do **not** need to be installed: both run in Docker.

## 2. Get the two projects side by side

    some-folder/
    ├── royal/              backend, database, these documents
    └── royal_admin/    web app

The folder names matter: `royal/docker-compose.yml` serves `../royal_admin/build/web`.

## 3. Settings

    cd royal
    cp .env.example .env
    chmod 600 .env

Open `.env` and fill in:

| Setting | Value |
|---|---|
| `DB_PASSWORD`, `DB_ROOT_PASSWORD` | Two different values from `openssl rand -hex 16` |
| `ADMIN_USERNAME`, `ADMIN_PASSWORD` | The first admin account; password of 8 characters or more. Leave both empty to get the documented default: company code `owner`, user `admin`, password `admin` (change it at once) |

Leave the rest as it is. Online payments are optional and can be added later.

## 4. Build and start

    cd ../royal_admin
    ./scripts/build-web.sh
    cd ../royal
    docker compose up -d --build

The first run downloads images and libraries and takes several minutes. Check it:

    docker compose ps                          # four services, all "Up"
    curl http://localhost:8086/api/health      # {"status":"UP"}

The API may need a few seconds after starting. On the very first start it can answer before the
admin account has been saved; if signing in fails at once, wait half a minute and try again.

## 5. First sign-in

1. Open <http://localhost:8001> and sign in with the admin account. With several hotels on the server, give company code `owner`.
2. Change the password: account menu (top corner), **Change password**.
3. Remove the values of `ADMIN_USERNAME` and `ADMIN_PASSWORD` from `.env`, then run
   `docker compose up -d`.
4. In **Settings**, set the hotel name, **time zone** and **currency**.
   The currency cannot be changed after the first reservation.
5. In **Settings → Users**, give each member of staff their own account.
6. In **Rooms**, add room types, then rooms.

## Lost the admin password

Run these in the `royal` folder; they work straight on the database and need no sign-in:

    scripts/admin-create.sh                          # creates the admin if missing; never overwrites an existing one
    scripts/admin-reset.sh                           # password back to "admin", role restored, account active, sessions ended
    scripts/admin-reset.sh --company grand-marina    # that hotel's manager instead (the company must exist)

The first admin is created only while the database has no users, so a restart never changes a password. After a
reset, sign in with the default password and change it at once. If sign-in is still refused, `docker compose restart api`
clears the temporary lock. Setting `ADMIN_TASK_PASSWORD` before the command starts with another password.

## Photos

Hotel, room and menu photos are stored in the Docker volume `media-data` (folder `MEDIA_DIR`). They are not in the
database dump: back the volume up with `scripts/backup.sh`'s output, or they are lost with the volume.

## Updating

    cd royal && scripts/backup.sh
    # update the code of both projects, then:
    cd ../royal_admin && ./scripts/build-web.sh
    cd ../royal && docker compose up -d --build && docker compose restart dashboard

Database changes are applied automatically when the API starts. Staff should reload the page.

## Stopping

`docker compose down` stops ROYAL and **keeps** the data. Services start again by themselves after
a reboot if they were running and Docker starts at boot.

## If something is wrong

| Symptom | Check |
|---|---|
| "Cannot reach the server" | `docker compose ps`, then `docker compose logs api` |
| Cannot sign in on a new installation | `docker compose logs api` shows whether the first admin was created. It is created only while there are no users |
| "Too many failed attempts" | Wait 15 minutes, or `docker compose restart api` |
| A port is already in use | Another program uses 3312, 8086, 8001 or 8002 |
| The dashboard did not change after an update | Rebuild it, restart `dashboard`, reload the page |
| A gateway shows "Not set up on the server" | Its settings in `.env`, then `docker compose up -d` |
| `payment-return` does not start | `PAYMENT_RETURN_BIND` must be an address this computer has now |
