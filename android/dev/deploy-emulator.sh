#!/usr/bin/env bash
# Builds the debug app and (re)launches it on the running emulator, but only when android/ or shared/
# changed since the last deploy. Run by the Claude Code Stop hook (.claude/settings.json), or by hand.
# Log: android/app/build/emulator-deploy.log. Pass --force to deploy even if nothing changed.
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT" || exit 0
STATE_DIR="$ROOT/android/app/build"
LOG="$STATE_DIR/emulator-deploy.log"
STAMP="$STATE_DIR/.emulator-deploy-fingerprint"
LOCK="$STATE_DIR/.emulator-deploy.lock"
mkdir -p "$STATE_DIR"

# Tools: hooks don't source ~/.zshrc, so find JDK 21 and adb ourselves.
if [[ -z "${JAVA_HOME:-}" ]] || ! "$JAVA_HOME/bin/java" -version 2>&1 | grep -q '"21'; then
  JAVA_HOME="$(/usr/libexec/java_home -v 21 2>/dev/null)" && export JAVA_HOME
fi
SDK="$(sed -n 's/^sdk\.dir=//p' local.properties 2>/dev/null)"
ADB="${SDK:-$HOME/Library/Android/sdk}/platform-tools/adb"
[[ -x "$ADB" ]] || ADB="$(command -v adb || true)"
[[ -n "$ADB" ]] || exit 0

# Only with an emulator attached (never a physical device).
SERIAL="$("$ADB" devices | awk '$1 ~ /^emulator-/ && $2 == "device" { print $1; exit }')"
[[ -n "$SERIAL" ]] || exit 0

# Fingerprint of the app's inputs: committed trees + uncommitted diff + untracked files.
fingerprint() {
  {
    git rev-parse HEAD:android HEAD:shared 2>/dev/null
    git diff HEAD -- android shared ':!android/app/src/test' ':!shared/src/*Test' 2>/dev/null
    git ls-files --others --exclude-standard -- android shared | while read -r f; do echo "$f"; cat "$f"; done
    cat gradle.properties settings.gradle* build.gradle* gradle/libs.versions.toml 2>/dev/null
  } | shasum | cut -d' ' -f1
}
NOW="$(fingerprint)"
if [[ "${1:-}" != "--force" && -f "$STAMP" && "$(cat "$STAMP")" == "$NOW" ]]; then exit 0; fi

# One deploy at a time; a newer turn's hook just skips (its changes get picked up next time).
mkdir "$LOCK" 2>/dev/null || exit 0
trap 'rmdir "$LOCK"' EXIT

{
  echo "== $(date '+%F %T') deploying to $SERIAL"
  if ANDROID_SERIAL="$SERIAL" ./gradlew :android:app:installDebug -q; then
    "$ADB" -s "$SERIAL" shell am start -S -n com.qualityspend.app/.MainActivity >/dev/null
    echo "$NOW" > "$STAMP"
    echo "== deployed"
  else
    echo "== build/install FAILED (will retry next turn)"
  fi
} >>"$LOG" 2>&1
exit 0
