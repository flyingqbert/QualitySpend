#!/bin/bash
# Archives the Release app and uploads it to App Store Connect for TestFlight (PLAN.md I7a/I7b).
#   ios/dev/upload.sh           archive, export and upload; stops at gate G2 for "Are you sure?"
#   ios/dev/upload.sh --dry-run archive and export an .ipa into ios/build/export, upload nothing (needs G1, not G2)
#
# ⛔ Gate G2 (PLAN.md §7a): the first upload ties com.qualityspend.app to the team's App Store Connect account for good.
# Every upload shows the team and bundle id and needs the Team ID typed back at a terminal; it refuses without one, so
# no script or agent can answer for you. Before the first run: G1 passed (Release has a DEVELOPMENT_TEAM and the
# Firebase iOS app for com.qualityspend.app is in GoogleService-Info.plist), and the app record exists in App Store
# Connect. Signing in: Xcode › Settings › Accounts, or an App Store Connect API key in ASC_KEY_PATH, ASC_KEY_ID and
# ASC_ISSUER_ID. The build number is the commit count on HEAD, like Android's versionCode.
set -euo pipefail
IOS="$(cd "$(dirname "$0")/.." && pwd)"
ROOT="$(cd "$IOS/.." && pwd)"
ARCHIVE="$IOS/build/QualitySpend.xcarchive"
EXPORT="$IOS/build/export"
DRY_RUN=0
case "${1:-}" in
  --dry-run) DRY_RUN=1 ;;
  -h|--help) sed -n '2,12p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
  "") ;;
  *) echo "Unknown option $1 (see --help)." >&2; exit 2 ;;
esac
fail() { echo "$*" >&2; exit 1; }

cd "$IOS"
xcodegen generate --quiet
settings="$(xcodebuild -project QualitySpend.xcodeproj -scheme QualitySpend -configuration Release -showBuildSettings 2>/dev/null)"
setting() { awk -v k="$1" '$1 == k && $2 == "=" { $1 = ""; $2 = ""; sub(/^ +/, ""); print; exit }' <<<"$settings"; }
TEAM="$(setting DEVELOPMENT_TEAM)"
BUNDLE_ID="$(setting PRODUCT_BUNDLE_IDENTIFIER)"
VERSION="$(setting MARKETING_VERSION)"

# Gate G1 not passed: Release has no team, so it can't be signed (project.yml keeps it empty on purpose).
[[ -n "$TEAM" ]] || fail "⛔ Gate G1 isn't passed: Release has no DEVELOPMENT_TEAM in project.yml, so it can't be signed. See PLAN.md §7a."
plist_bundle="$(/usr/libexec/PlistBuddy -c 'Print :BUNDLE_ID' QualitySpend/GoogleService-Info.plist 2>/dev/null || true)"
[[ "$plist_bundle" == "$BUNDLE_ID" ]] || fail "GoogleService-Info.plist is for '$plist_bundle', not $BUNDLE_ID: Google sign-in would fail. Register $BUNDLE_ID in Firebase (part of G1) and use its plist."
[[ -z "$(git -C "$ROOT" status --porcelain --untracked-files=no -- ios shared)" ]] || fail "ios/ or shared/ has uncommitted changes; commit first so the build matches a commit."
BUILD="$(git -C "$ROOT" rev-list --count HEAD)"

echo "Team $TEAM · $BUNDLE_ID · $VERSION ($BUILD) · $(git -C "$ROOT" rev-parse --short HEAD)"
if [[ $DRY_RUN -eq 0 ]]; then
  echo
  echo "⛔ Gate G2: uploading ties $BUNDLE_ID to team $TEAM's App Store Connect account. This can't be undone"
  echo "   (moving it to another team needs App Transfer, which needs a released version)."
  [[ -t 0 ]] || fail "No terminal to confirm at; run this yourself in Terminal."
  read -r -p "Are you sure? Type the Team ID to upload: " typed
  [[ "$typed" == "$TEAM" ]] || fail "Didn't match $TEAM; nothing uploaded."
fi

auth=()
if [[ -n "${ASC_KEY_PATH:-}" ]]; then
  auth=(-authenticationKeyPath "$ASC_KEY_PATH" -authenticationKeyID "${ASC_KEY_ID:?ASC_KEY_ID}" -authenticationKeyIssuerID "${ASC_ISSUER_ID:?ASC_ISSUER_ID}")
fi

echo "Building Shared.xcframework (Release)…"
"$IOS/dev/build-shared.sh" Release >/dev/null
echo "Archiving…"
rm -rf "$ARCHIVE" "$EXPORT"
xcodebuild archive -project QualitySpend.xcodeproj -scheme QualitySpend -configuration Release \
  -destination 'generic/platform=iOS' -archivePath "$ARCHIVE" -derivedDataPath "$IOS/build/DerivedData" \
  -allowProvisioningUpdates "${auth[@]+"${auth[@]}"}" CURRENT_PROJECT_VERSION="$BUILD" > "$IOS/build/archive.log" 2>&1 \
  || { grep -E 'error:' "$IOS/build/archive.log" | head -20 >&2; fail "Archive failed; full log: ios/build/archive.log"; }

[[ $DRY_RUN -eq 1 ]] && destination=export || destination=upload
options="$IOS/build/ExportOptions.plist"
cat > "$options" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>method</key><string>app-store-connect</string>
  <key>destination</key><string>$destination</string>
  <key>teamID</key><string>$TEAM</string>
  <key>signingStyle</key><string>automatic</string>
  <key>manageAppVersionAndBuildNumber</key><false/>
  <key>uploadSymbols</key><true/>
</dict></plist>
PLIST
echo "$([[ $DRY_RUN -eq 1 ]] && echo Exporting || echo Uploading)…"
xcodebuild -exportArchive -archivePath "$ARCHIVE" -exportPath "$EXPORT" -exportOptionsPlist "$options" \
  -allowProvisioningUpdates "${auth[@]+"${auth[@]}"}" > "$IOS/build/export.log" 2>&1 \
  || { grep -E 'error:|Error' "$IOS/build/export.log" | head -20 >&2; fail "Export failed; full log: ios/build/export.log"; }

if [[ $DRY_RUN -eq 1 ]]; then
  echo "Exported $(ls "$EXPORT"/*.ipa) (not uploaded)."
else
  echo "Uploaded $VERSION ($BUILD). It shows in App Store Connect › TestFlight after processing (usually 10–30 minutes)."
fi
