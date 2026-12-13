#!/usr/bin/env bash
# Restores access: sets the administrator password back to "admin", makes the account active with its required role,
# creates it when missing and signs out its sessions. No portal login needed: it works straight on the database.
# Running instances keep an in-memory sign-in lock for up to 15 minutes after repeated wrong passwords: restart the api
# (docker compose restart api) to clear it.
#
#   scripts/admin-reset.sh                         # owner company, user admin, password admin
#   scripts/admin-reset.sh --company grand-marina  # that hotel's manager instead (the company must exist)
#   scripts/admin-reset.sh --username boss
#
# Uses the same code as the app (password hashing, roles) in a one-off container. The default password is "admin":
# change it after signing in. Set ADMIN_TASK_PASSWORD to start with another one.
set -euo pipefail
cd "$(dirname "$0")/.."
company=owner; username=admin
while [ $# -gt 0 ]; do
  case "$1" in
    --company) company=$2; shift 2;;
    --username) username=$2; shift 2;;
    *) echo "Unknown option $1" >&2; exit 2;;
  esac
done
exec docker compose run --rm --no-deps -e ADMIN_USERNAME= -e ADMIN_PASSWORD= api \
  --spring.main.web-application-type=none --royal.payments.reconciler-enabled=false \
  --royal.admin-task=reset --royal.admin-company="$company" --royal.admin-username="$username" \
  ${ADMIN_TASK_PASSWORD:+--royal.admin-task-password="$ADMIN_TASK_PASSWORD"}
