#!/bin/bash
# Sends one sample push to the booted simulator's Debug app (com.qualityspend.app.dev), with real ids filled in.
#   ios/dev/push/send.sh over_budget CATEGORY_ID=<uuid>
#   ios/dev/push/send.sh reauth ITEM_ID=<connection id>
#   ios/dev/push/send.sh review_digest TRANSACTION_ID=<uuid>
#   ios/dev/push/send.sh low_balance ACCOUNT_ID=<account id>     (credit_limit too)
# Placeholders left unfilled still show the alert; tapping it then opens a screen with nothing to find.
# Debug in the simulator accepts `to: "simulator"` while signed in (no Apple team, so no real registration; see
# ios/README.md › Push notifications).
set -euo pipefail
DIR="$(cd "$(dirname "$0")" && pwd)"
EVENT="${1:?usage: send.sh <event> [PLACEHOLDER=value ...]; events: $(cd "$DIR" && ls *.apns | sed 's/\.apns//' | tr '\n' ' ')}"
shift
FILE="$DIR/$EVENT.apns"
[ -f "$FILE" ] || { echo "No sample $EVENT.apns"; exit 1; }
TMP="$(mktemp -t qs-push).apns"
cp "$FILE" "$TMP"
for pair in "$@"; do
  key="${pair%%=*}"; value="${pair#*=}"
  sed -i '' "s|\"$key\"|\"$value\"|g; s|$key,|$value,|g; s|,$key\"|,$value\"|g" "$TMP"
done
xcrun simctl push booted com.qualityspend.app.dev "$TMP"
rm -f "$TMP"
