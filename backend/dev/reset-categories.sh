#!/usr/bin/env bash
# LOCAL DEVELOPMENT ONLY. Clears the category from every transaction in your local database so you can
# practice categorizing from scratch. Every purchase becomes Uncategorized and Needs review again.
#
#   ./backend/dev/reset-categories.sh
#
# What it changes (all users in the local database):
#   - category, category source and rule cleared (so no "Suggested" chip either)
#   - split lines removed (a split is a categorization too)
#   - needs review switched back on, except card payments / transfers / income ("excluded")
# What it keeps: transactions, labels, notes, rules, categories, budgets, bank connections.
#
# Run from the repo root. Reads the database settings from .env. Afterwards, pull down to refresh in
# the app (or reopen it) so it reloads.
set -euo pipefail

set -a; [ -f .env ] && . ./.env; set +a
if [ "${APP_ENV:-local}" != "local" ]; then
  echo "Refusing to run: APP_ENV is '${APP_ENV}', not 'local'." >&2; exit 1
fi

URL="${DATABASE_URL:-jdbc:postgresql://localhost:5432/qualityspend}"
HOSTPORT_DB="${URL#jdbc:postgresql://}"          # localhost:5432/qualityspend
HOSTPORT="${HOSTPORT_DB%%/*}"
DB="${HOSTPORT_DB#*/}"; DB="${DB%%\?*}"
HOST="${HOSTPORT%%:*}"
PORT="${HOSTPORT##*:}"; [ "$PORT" = "$HOSTPORT" ] && PORT=5432

case "$HOST" in
  localhost|127.0.0.1) ;;
  *) echo "Refusing to run against a non-local database host: $HOST" >&2; exit 1 ;;
esac

export PGPASSWORD="${DATABASE_PASSWORD:-qualityspend}"
psql -v ON_ERROR_STOP=1 -h "$HOST" -p "$PORT" -U "${DATABASE_USER:-qualityspend}" -d "$DB" <<'SQL'
BEGIN;
DELETE FROM splits;
UPDATE transactions
   SET category_id = NULL,
       category_source = 'none',
       rule_id = NULL,
       needs_review = NOT excluded,
       reviewed_at = NULL,
       updated_at = now();
COMMIT;
SELECT count(*) FILTER (WHERE NOT excluded) AS now_uncategorized,
       count(*) FILTER (WHERE excluded)     AS excluded_left_alone
  FROM transactions;
SQL
echo "Done. Pull down to refresh in the app."
