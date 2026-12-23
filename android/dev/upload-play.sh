#!/usr/bin/env bash
# Builds the signed release bundle and publishes it to a Google Play track (internal testing by default), through the
# Google Play Developer API. TODO.md › Store / release; setup steps in android/ARCHITECTURE.md › Release.
#   ./android/dev/upload-play.sh "What changed."     # build from HEAD, upload, release to internal testing
#   ./android/dev/upload-play.sh --check             # only prove access: open an edit and throw it away
#   ./android/dev/upload-play.sh --no-build "..."    # upload the bundle already in build/outputs
#   ./android/dev/upload-play.sh --no-build --upload-only   # send the bundle to a throwaway edit, release nothing
#   TRACK=alpha ./android/dev/upload-play.sh "..."   # another track (alpha = closed testing)
#
# No key file: your own gcloud login asks the IAM Credentials API for a 15-minute token of the publisher service
# account ($PLAY_SA), scoped to Play only. Needs roles/iam.serviceAccountTokenCreator on that account, and the account
# invited in Play Console › Users and permissions with release rights to the app.
#
# The bundle goes up in resumable chunks (CHUNK_KB, default 256; a multiple of 256): a chunk that stalls or drops is
# sent again from the last byte Play has, so a flaky connection slows the upload down instead of failing it.
set -euo pipefail
cd "$(dirname "$0")/../.."

PACKAGE="com.qualityspend.app"
PROJECT="${PROJECT:-qualityspend}"
PLAY_SA="${PLAY_SA:-play-publisher@qualityspend.iam.gserviceaccount.com}"
TRACK="${TRACK:-internal}"
# The upload key's SHA-256 (~/.qualityspend/upload.jks): Play rejects a bundle signed by anything else.
UPLOAD_KEY_SHA256="0F:62:EA:A0:1C:DE:D9:E5:B0:F6:3C:B7:77:38:C0:87:F3:E4:CA:28:52:8B:68:66:E3:CD:56:BD:47:8D:5B:9C"
AAB="android/app/build/outputs/bundle/release/app-release.aab"
API="https://androidpublisher.googleapis.com/androidpublisher/v3/applications/$PACKAGE"
UPLOAD_API="https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/$PACKAGE"

check_only=false build=true upload_only=false notes=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --check) check_only=true ;;
    --no-build) build=false ;;
    --upload-only) upload_only=true ;;
    -h|--help) sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    -*) echo "Unknown option $1 (see --help)." >&2; exit 2 ;;
    *) notes="$1" ;;
  esac
  shift
done
if [[ ${#notes} -gt 500 ]]; then echo "Release notes are ${#notes} characters; Play allows 500." >&2; exit 2; fi

# A Play token for the publisher account, minted from your gcloud login.
user_token="$(gcloud auth print-access-token)"
token_reply="$(curl -sS -X POST \
  -H "Authorization: Bearer $user_token" -H "X-Goog-User-Project: $PROJECT" -H "Content-Type: application/json" \
  -d '{"scope":["https://www.googleapis.com/auth/androidpublisher"],"lifetime":"900s"}' \
  "https://iamcredentials.googleapis.com/v1/projects/-/serviceAccounts/$PLAY_SA:generateAccessToken")"
token="$(jq -r '.accessToken // empty' <<<"$token_reply")"
if [[ -z "$token" ]]; then
  echo "Couldn't get a Play token for $PLAY_SA:" >&2
  jq -r '.error.message // .' <<<"$token_reply" >&2
  echo "Check that the account exists, that you have Service Account Token Creator on it, and that the IAM Credentials API is enabled in $PROJECT." >&2
  exit 1
fi

# call METHOD URL [curl args...]: prints the JSON reply; on an HTTP error prints Play's message and fails.
call() {
  local method="$1" url="$2"; shift 2
  local out status
  out="$(mktemp)"
  status="$(curl -sS -o "$out" -w '%{http_code}' -X "$method" -H "Authorization: Bearer $token" "$@" "$url")"
  if [[ "$status" != 2* ]]; then
    echo "Play API $method ${url#https://androidpublisher.googleapis.com} failed (HTTP $status):" >&2
    jq -r '.error.message // .' "$out" >&2 2>/dev/null || cat "$out" >&2
    rm -f "$out"
    return 1
  fi
  cat "$out"; rm -f "$out"
}

edit_id=""
discard_edit() { [[ -n "$edit_id" ]] && call DELETE "$API/edits/$edit_id" >/dev/null 2>&1 || true; }
trap discard_edit EXIT

if $check_only; then
  edit_id="$(call POST "$API/edits" | jq -r .id)"
  track_state="$(call GET "$API/edits/$edit_id/tracks/$TRACK" | jq -c '[.releases[]? | {name, status, versionCodes}]')"
  echo "Access OK: $PLAY_SA can edit $PACKAGE. $TRACK track now: $track_state"
  exit 0
fi

if $build; then
  if [[ -n "$(git status --porcelain --untracked-files=no -- android shared gradle build.gradle.kts settings.gradle.kts)" ]]; then
    echo "android/ or shared/ has uncommitted changes; commit first so the build matches a commit." >&2
    exit 1
  fi
  echo "Building the release bundle from $(git rev-parse --short HEAD)…"
  ./gradlew :android:app:bundleRelease --console=plain -q
fi
[[ -f "$AAB" ]] || { echo "No bundle at $AAB; run without --no-build." >&2; exit 1; }
if ! keytool -printcert -jarfile "$AAB" 2>/dev/null | grep -q "SHA256: $UPLOAD_KEY_SHA256"; then
  echo "$AAB isn't signed with the upload key (is ~/.qualityspend/upload-keystore.properties there?)." >&2
  exit 1
fi

# upload_bundle: sends $AAB to the open edit in resumable chunks and prints Play's reply (the bundle's JSON).
# Protocol: POST ?uploadType=resumable opens a session (its URL in Location); each PUT sends one chunk with
# Content-Range and gets 308 + "Range: bytes=0-N" until the last one gets 200 + the bundle. After a dropped chunk,
# PUT "bytes */total" asks how much Play has, and the upload carries on from there.
upload_bundle() {
  local total chunk session headers status body offset tries=0 max_tries=20 end range
  total="$(wc -c <"$AAB" | tr -d ' ')"
  chunk=$(( ${CHUNK_KB:-256} * 1024 ))
  if (( chunk <= 0 || chunk % 262144 != 0 )); then echo "CHUNK_KB must be a positive multiple of 256." >&2; return 1; fi
  headers="$(mktemp)"; body="$(mktemp)"
  status="$(curl -sS -D "$headers" -o "$body" -w '%{http_code}' -X POST -H "Authorization: Bearer $token" \
    -H "X-Upload-Content-Type: application/octet-stream" -H "X-Upload-Content-Length: $total" -H "Content-Length: 0" \
    "$UPLOAD_API/edits/$edit_id/bundles?uploadType=resumable")" || status=000
  session="$(tr -d '\r' <"$headers" | awk 'tolower($1)=="location:" {print $2}')"
  if [[ "$status" != 2* || -z "$session" ]]; then
    echo "Couldn't start the upload (HTTP $status):" >&2; jq -r '.error.message // .' "$body" >&2 2>/dev/null || cat "$body" >&2
    rm -f "$headers" "$body"; return 1
  fi
  offset=0
  while :; do
    end=$(( offset + chunk < total ? offset + chunk : total ))
    printf '\r  %d of %d KB' $(( end / 1024 )) $(( total / 1024 )) >&2
    # A chunk that moves slower than 1 KB/s for 30 s counts as dropped.
    status="$(tail -c +$(( offset + 1 )) "$AAB" | head -c $(( end - offset )) | curl -sS -D "$headers" -o "$body" -w '%{http_code}' \
      -X PUT -H "Authorization: Bearer $token" -H "Content-Range: bytes $offset-$(( end - 1 ))/$total" \
      --data-binary @- --speed-limit 1024 --speed-time 30 --max-time 300 "$session" 2>/dev/null)" || status=000
    case "$status" in
      200|201) echo >&2; cat "$body"; rm -f "$headers" "$body"; return 0 ;;
      308) offset="$(tr -d '\r' <"$headers" | awk -F'[-=]' 'tolower($1)=="range: bytes" {print $3 + 1}')"; offset="${offset:-0}"; tries=0; continue ;;
      000|408|429|5*) ;;   # dropped, timed out or busy: ask Play where it got to, then resend from there
      *) echo >&2; echo "Upload failed (HTTP $status):" >&2; jq -r '.error.message // .' "$body" >&2 2>/dev/null || cat "$body" >&2
         rm -f "$headers" "$body"; return 1 ;;
    esac
    tries=$(( tries + 1 ))
    if (( tries > max_tries )); then echo >&2; echo "Upload kept failing at byte $offset of $total; gave up after $max_tries tries in a row without progress." >&2; rm -f "$headers" "$body"; return 1; fi
    sleep $(( tries < 6 ? 2 ** tries : 30 ))
    status="$(curl -sS -D "$headers" -o "$body" -w '%{http_code}' -X PUT -H "Authorization: Bearer $token" \
      -H "Content-Range: bytes */$total" -H "Content-Length: 0" --max-time 60 "$session" 2>/dev/null)" || status=000
    case "$status" in
      200|201) echo >&2; cat "$body"; rm -f "$headers" "$body"; return 0 ;;   # the last chunk did land
      308) range="$(tr -d '\r' <"$headers" | awk -F'[-=]' 'tolower($1)=="range: bytes" {print $3 + 1}')"
           # Part of the chunk landed: that's progress, so the retry count starts over.
           if (( ${range:-0} > offset )); then tries=0; fi
           offset="${range:-0}" ;;
      *) ;;                # couldn't ask either: resend the same chunk on the next try
    esac
  done
}

edit_id="$(call POST "$API/edits" | jq -r .id)"
echo "Uploading $(du -h "$AAB" | cut -f1 | tr -d ' ') bundle in ${CHUNK_KB:-256} KB chunks…"
version_code="$(upload_bundle | jq -r '.versionCode // empty')"
[[ "$version_code" =~ ^[0-9]+$ ]] || { echo "Play's reply had no versionCode." >&2; exit 1; }
if $upload_only; then
  echo "Uploaded as versionCode $version_code into a throwaway edit; discarding it (nothing released)."
  exit 0
fi
version_name="$(grep -m1 -oE 'versionName = "[^"]+"' android/app/build.gradle.kts | cut -d'"' -f2)"
release_name="$version_name ($version_code)"

release="$(jq -n --arg name "$release_name" --arg code "$version_code" --arg notes "$notes" --arg track "$TRACK" '{
  track: $track,
  releases: [{name: $name, versionCodes: [$code], status: "completed"}
    + (if $notes == "" then {} else {releaseNotes: [{language: "en-US", text: $notes}]} end)]
}')"
call PUT "$API/edits/$edit_id/tracks/$TRACK" -H "Content-Type: application/json" -d "$release" >/dev/null
call POST "$API/edits/$edit_id:commit" >/dev/null
edit_id=""   # committed: nothing to discard
echo "Released $release_name to the $TRACK track. Testers get it from the Play Store within minutes to a few hours."
