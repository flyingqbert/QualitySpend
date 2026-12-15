#!/usr/bin/env bash
# D3: builds the web app for production and publishes it on Firebase Hosting (deploy/PLAN.md).
#   ./deploy/deploy-web.sh                    # check, build, CSP, local CSP check, deploy, live CSP check
#   CHANNEL=try-x ./deploy/deploy-web.sh      # a preview channel instead of the live site (expires in 7 days)
# Needs web/.env.local (or .env.production.local) with the four NEXT_PUBLIC_FIREBASE_* values.
set -euo pipefail
cd "$(dirname "$0")/../web"
export PATH="/opt/homebrew/opt/node@22/bin:$HOME/.local/pnpm10/bin:$PATH"

PROJECT="${PROJECT:-qualityspend}"
SITE="${SITE:-https://qualityspend.web.app}"
PORT=3299

if [[ -n "$(git status --porcelain --untracked-files=no -- . ../api)" ]]; then
  echo "web/ has uncommitted changes; commit first so the site matches a commit (its /version.json names it)." >&2
  exit 1
fi
for key in API_KEY AUTH_DOMAIN PROJECT_ID APP_ID; do
  grep -qs "^NEXT_PUBLIC_FIREBASE_$key=." .env.production.local .env.local \
    || { echo "NEXT_PUBLIC_FIREBASE_$key is missing from web/.env.local: sign-in would have no buttons." >&2; exit 1; }
done

pnpm check
# Same origin as the page (web.app or a custom domain): Hosting sends /v1/** to Cloud Run, so no CORS and connect-src 'self'.
NEXT_PUBLIC_API_BASE_URL=same-origin pnpm build
node scripts/hosting-config.mjs

node scripts/serve-static.mjs out "$PORT" firebase.json >/dev/null &
server=$!
trap 'kill $server 2>/dev/null || true' EXIT
until curl -s -o /dev/null "http://127.0.0.1:$PORT/"; do sleep 0.2; done
node scripts/check-csp.mjs "http://127.0.0.1:$PORT"
kill $server

if [[ -n "${CHANNEL:-}" ]]; then
  firebase hosting:channel:deploy "$CHANNEL" --project "$PROJECT" --expires 7d
else
  firebase deploy --only hosting --project "$PROJECT" --message "$(git rev-parse --short HEAD)"
  node scripts/check-csp.mjs "$SITE"
  echo "Live: $SITE ($(curl -s "$SITE/version.json"))"
fi
