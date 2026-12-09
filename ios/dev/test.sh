#!/bin/bash
# Builds Shared.xcframework, generates the Xcode project and runs the iOS unit + snapshot tests on one simulator.
#   ios/dev/test.sh                 verify (every snapshot must match)
#   ios/dev/test.sh --record        re-record snapshots (then look at the PNGs in QualitySpendSnapshotTests/__Snapshots__)
#   ios/dev/test.sh --only <Class>  one test class, e.g. --only QualitySpendSnapshotTests/SignInSnapshotTests
set -euo pipefail
IOS="$(cd "$(dirname "$0")/.." && pwd)"
DEVICE="${QS_SIM_DEVICE:-iPhone 17}"
OS="${QS_SIM_OS:-27.2}"
RECORD=0; ONLY=()
while [ $# -gt 0 ]; do
  case "$1" in
    --record) RECORD=1 ;;
    --only) shift; ONLY+=("-only-testing:$1") ;;
  esac
  shift
done
"$IOS/dev/build-shared.sh" Debug
(cd "$IOS" && xcodegen generate --quiet)
export TEST_RUNNER_SNAPSHOT_RECORD=$RECORD
xcodebuild test -project "$IOS/QualitySpend.xcodeproj" -scheme QualitySpend -configuration Debug \
  -destination "platform=iOS Simulator,name=$DEVICE,OS=$OS" -derivedDataPath "$IOS/build/DerivedData" \
  CODE_SIGNING_ALLOWED=NO "${ONLY[@]+"${ONLY[@]}"}" 2>&1 | tee "$IOS/build/test.log" | grep -E '^(Test Case|.*error:|.*failed|\*\* )' || true
grep -q '\*\* TEST SUCCEEDED \*\*' "$IOS/build/test.log"
