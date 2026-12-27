#!/usr/bin/env bash
# Why is a deploy or Play upload hanging? Runs the network checks from deploy/README.md › "Uploads hang"
# and says which link is broken. Read-only: it uploads nothing of ours and releases nothing.
#
#   ./deploy/diagnose-network.sh            # all checks
#   ./deploy/diagnose-network.sh --quick    # skip the gcloud and Play checks (no Google sign-in needed)
#
# Background (Dec 23–27, 2026): on home Wi-Fi, gcloud's upload to Cloud Storage and the Play upload's chunks hung
# while small requests and HTTP/2 worked, and everything worked on a phone hotspot. It cleared by itself; packet
# size (MTU) was ruled out. Run this while the hang is happening: a passing run on a healthy network proves nothing.
set -uo pipefail
cd "$(dirname "$0")/.."

quick=false
[[ "${1:-}" == "--quick" ]] && quick=true

STORAGE="https://storage.googleapis.com/"
UPLOAD="https://storage.googleapis.com/upload/storage/v1/b/qs-network-check/o"
fails=()
pass() { printf '  \033[32mPASS\033[0m  %s\n' "$1"; }
fail() { printf '  \033[31mFAIL\033[0m  %s\n' "$1"; fails+=("$2"); }
skip() { printf '  skip  %s\n' "$1"; }

# Seconds a curl call took, or "HUNG" when it timed out or couldn't connect.
timed() {
  local out
  out="$(curl "$@" -s -o /dev/null -w '%{http_code} %{time_total}' 2>/dev/null)" || { echo "HUNG"; return; }
  [[ "${out%% *}" == "000" ]] && echo "HUNG" || echo "$out"
}

echo "Network: $(route -n get default 2>/dev/null | awk '/interface:/ {i=$2} /gateway:/ {g=$2} END {print i" via "g}')"
echo

echo "1. Packet size (MTU)"
if ping -D -c 2 -t 5 -s 1472 8.8.8.8 >/dev/null 2>&1; then pass "1500-byte packets get through"
elif ping -D -c 2 -t 5 -s 1464 8.8.8.8 >/dev/null 2>&1; then fail "1500-byte packets are dropped, 1492 get through" mtu
else fail "even 1492-byte packets are dropped (or ping is blocked)" mtu
fi

echo "2. Cloud Storage over HTTP/1.1 (what gcloud and the Play upload use)"
for v in 4 6; do
  r="$(timed -$v --http1.1 -m 15 "$STORAGE")"
  if [[ "$r" == "HUNG" ]]; then
    if [[ $v == 6 ]] && ! curl -6 -s -o /dev/null -m 5 https://www.google.com/ 2>/dev/null; then skip "IPv6: this network has no IPv6"
    else fail "IPv$v: no answer in 15 s" "http1_v$v"; fi
  else pass "IPv$v: answered in ${r#* }s"; fi
done
r="$(timed --http2 -m 15 "$STORAGE")"
[[ "$r" == "HUNG" ]] && fail "HTTP/2: no answer in 15 s" http2 || pass "HTTP/2: answered in ${r#* }s"

echo "3. 5 MB upload (random bytes; Google refuses it at the end, which is expected)"
blob="$(mktemp)"; head -c 5000000 /dev/urandom >"$blob"
r="$(timed --http1.1 -m 60 -X POST --data-binary @"$blob" "$UPLOAD")"
rm -f "$blob"
[[ "$r" == "HUNG" ]] && fail "upload stalled (no reply in 60 s)" upload || pass "5 MB went up in ${r#* }s"

if $quick; then
  echo "4. gcloud"; skip "--quick"
  echo "5. Play"; skip "--quick"
else
  echo "4. gcloud (Python's network stack, which hung when curl didn't)"
  if ! command -v gcloud >/dev/null; then skip "gcloud isn't installed"
  else
    gcloud storage ls gs://qualityspend_cloudbuild/ >/dev/null 2>&1 &
    pid=$!; start=$SECONDS
    while kill -0 $pid 2>/dev/null && (( SECONDS - start < 30 )); do sleep 1; done
    if kill -0 $pid 2>/dev/null; then kill $pid 2>/dev/null; fail "gcloud storage ls: no answer in 30 s" gcloud
    elif wait $pid; then pass "gcloud listed the build bucket in $(( SECONDS - start ))s"
    else fail "gcloud storage ls failed (sign-in? run: gcloud auth login)" gcloud_auth
    fi
  fi

  echo "5. Play upload service"
  if out="$(./android/dev/upload-play.sh --check 2>&1)"; then pass "Play access check OK"
  else fail "Play access check failed: $(echo "$out" | tail -1)" play
  fi
fi

echo
if (( ${#fails[@]} == 0 )); then
  echo "All checks pass: this network reaches Google's upload servers. If a deploy still hangs, look at the deploy's own log."
  exit 0
fi

echo "What it means:"
has() { [[ " ${fails[*]} " == *" $1 "* ]]; }
if has mtu; then
  echo "- Packet size: large packets are dropped. Test: sudo networksetup -setMTU en0 1400, retry, then set it back to 1500."
  echo "  Fix on the router: WAN MTU 1492 (PPPoE) or turn on MSS clamping."
fi
if has http1_v4 || has http1_v6 || has upload; then
  if has http1_v6 && ! has http1_v4; then
    echo "- Only IPv6 hangs: turn off IPv6 on the router (or the Mac's Wi-Fi) as a workaround."
  else
    echo "- Uploads to Google hang on this network. Try a phone hotspot:"
    echo "    works there  -> it's this connection: restart the modem; turn off router 'security/protection' features;"
    echo "                    if it persists, call the ISP while it's happening and show them this output."
    echo "    hangs there  -> it's Google's side: check https://status.cloud.google.com and wait."
  fi
fi
if has http2 && ! has http1_v4; then echo "- HTTP/2 hangs but HTTP/1.1 works: unusual; most likely a filtering proxy on this network."; fi
if has gcloud && ! has http1_v4 && ! has upload; then
  echo "- curl works but gcloud hangs: gcloud's Python (CLOUDSDK_PYTHON / gcloud info) or a proxy setting; try 'gcloud info --run-diagnostics'."
fi
has gcloud_auth && echo "- gcloud isn't signed in: gcloud auth login (not a network problem)."
if has play && ! has http1_v4 && ! has upload; then
  echo "- Only the Play check failed: read its message above (credentials or Play Console access), not a network problem."
fi
exit 1
