#!/bin/bash
# Builds the Kotlin Multiplatform core as Shared.xcframework and copies it to ios/build/Shared.xcframework,
# which the Xcode project links. Runs as the scheme's build pre-action; safe to run by hand.
#   ios/dev/build-shared.sh [Debug|Cloud|Release]   (default: $CONFIGURATION, else Debug)
# Gradle's up-to-date checks make it ~free when shared/ hasn't changed. Debug and Cloud use the debug framework.
# Note: a Gradle run can upset a running local backend (shared daemon); restart it after if it starts failing.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CONFIG="${1:-${CONFIGURATION:-Debug}}"
if [ "$CONFIG" = "Release" ]; then FLAVOR=release; TASK=assembleSharedReleaseXCFramework; else FLAVOR=debug; TASK=assembleSharedDebugXCFramework; fi

# Xcode doesn't read ~/.zshrc: find JDK 21 ourselves.
if [ -z "${JAVA_HOME:-}" ] || ! "$JAVA_HOME/bin/java" -version 2>&1 | grep -q '"21'; then
  for c in "$(/usr/libexec/java_home -v 21 2>/dev/null || true)" /opt/homebrew/opt/openjdk@21 /usr/local/opt/openjdk@21; do
    if [ -n "$c" ] && [ -x "$c/bin/java" ]; then export JAVA_HOME="$c"; break; fi
  done
fi

LOG="$ROOT/ios/build/build-shared.log"
mkdir -p "$ROOT/ios/build"
echo "[build-shared] $CONFIG → :shared:$TASK" | tee "$LOG"
if ! (cd "$ROOT" && ./gradlew ":shared:$TASK" -q >>"$LOG" 2>&1); then
  echo "[build-shared] Gradle failed; see $LOG" >&2
  tail -30 "$LOG" >&2
  exit 1
fi
rsync -a --delete "$ROOT/shared/build/XCFrameworks/$FLAVOR/Shared.xcframework/" "$ROOT/ios/build/Shared.xcframework/"
echo "[build-shared] ios/build/Shared.xcframework ($FLAVOR) ready" | tee -a "$LOG"
