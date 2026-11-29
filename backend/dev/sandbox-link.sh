#!/usr/bin/env bash
# Links a fake Plaid Sandbox bank to a dev user and pulls its transactions, with no app needed.
# Run from the repo root while the server is running (./gradlew :backend:run):
#   ./backend/dev/sandbox-link.sh            # signs in as dev user "matt"
#   ./backend/dev/sandbox-link.sh someone    # or any other dev user id
set -euo pipefail

USER_ID="${1:-matt}"
API="${API:-http://localhost:${PORT:-8080}}"

set -a; [ -f .env ] && . ./.env; set +a
if [ "${PLAID_ENV:-sandbox}" != "sandbox" ]; then
  echo "This script only works with PLAID_ENV=sandbox." >&2; exit 1
fi
: "${PLAID_CLIENT_ID:?Set PLAID_CLIENT_ID in .env}" "${PLAID_SECRET:?Set PLAID_SECRET in .env}"

AUTH=(-H "Authorization: Bearer dev-$USER_ID" -H "X-Device-Id: sandbox-script-0001"
      -H "X-Device-Name: Sandbox script" -H "X-Device-Platform: web" -H "Content-Type: application/json")

echo "1. Asking Plaid Sandbox for a public token (stands in for the Plaid Link screen)…"
PUBLIC_TOKEN=$(curl -sf https://sandbox.plaid.com/sandbox/public_token/create \
  -H "Content-Type: application/json" -H "PLAID-CLIENT-ID: $PLAID_CLIENT_ID" -H "PLAID-SECRET: $PLAID_SECRET" \
  -d '{"institution_id":"ins_109508","initial_products":["transactions"]}' \
  | grep -o '"public_token": *"[^"]*"' | sed -E 's/.*"([^"]+)"$/\1/')
[ -n "$PUBLIC_TOKEN" ] || { echo "Plaid didn't return a public token; check PLAID_CLIENT_ID and PLAID_SECRET." >&2; exit 1; }

echo "2. Sending it to the QualitySpend server, which stores the access token encrypted…"
ITEM=$(curl -sf "$API/v1/plaid/exchange" "${AUTH[@]}" -d "{\"publicToken\":\"$PUBLIC_TOKEN\",\"institutionName\":\"Sandbox bank\"}")
ITEM_ID=$(echo "$ITEM" | sed -E 's/^\{"id":"([^"]+)".*/\1/')
echo "   Linked item $ITEM_ID"

echo "3. Syncing transactions (Sandbox can take a few seconds to have history ready)…"
for attempt in 1 2 3 4 5 6; do
  RESULT=$(curl -sf -X POST "$API/v1/items/$ITEM_ID/sync" "${AUTH[@]}")
  echo "   $RESULT"
  case "$RESULT" in *'"added":0'*) sleep 5 ;; *) break ;; esac
done

echo "4. Newest transactions as the apps will see them:"
curl -sf "$API/v1/transactions?limit=5" "${AUTH[@]}"
echo
