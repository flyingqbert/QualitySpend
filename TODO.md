# QualitySpend TODO

Matt's running list. Bigger plans live in `ios/PLAN.md`, `web/PLAN.md` and `deploy/PLAN.md`.

## Features
- **Push notifications.** N1–N4 built: FCM sender, Android and iOS display, Accounts › Notifications sheet on both apps. Production sends through FCM since Dec 23, 2026 (revision 00027). Left: watch the first real pushes on a phone; iOS delivery waits on gate G1 (`design/push-notifications/delivery.md` §10).

## Plaid
- **Moving from the free Trial to a paid plan** (needed once we pass 10 bank logins): steps, costs and open
  questions in [`TODO-plaid-upgrade.md`](TODO-plaid-upgrade.md).

## Public launch
- **Google Play and App Store for anyone, with paid plans by number of bank connections**: blockers, pricing
  decisions and to-dos in [`TODO-public-launch.md`](TODO-public-launch.md).

## Build tools
- **Upgrade to AGP 9.1 or later** (with Gradle 9 and compileSdk 37), as its own change, not mixed with a feature. Not urgent: builds and Play
  uploads work.
  - **Why:** AGP 8.13.2's lint and R8 are older than our Kotlin 2.4.21 and can't read its metadata. Release builds print
    "Module was compiled with an incompatible version of Kotlin… expected version is 2.2.0" (from
    `:shared:lintVitalAnalyzeRelease`) and R8 warnings ("An error occurred when parsing kotlin metadata", 145 on 2026-12-30).
    Harmless today (the app doesn't include `kotlin-reflect`), but release lint may miss problems in `shared`.
  - **It also unblocks** the libraries held back for it: newer AndroidX/Compose and OkHttp 5.5+ (now `strictly` 5.4.0 in `shared`
    and the app). See `android/ARCHITECTURE.md` › Versions.
  - **First check:** the AGP 9 version's lint and R8 support our Kotlin
    (https://developer.android.com/studio/build/kotlin-d8-r8-versions), and the Kotlin Multiplatform plugin supports it.
  - **Moves with it:** Paparazzi to alpha05.1 or later (it needs AGP 9; expect to re-record snapshots), and the separate
    `kotlin-android` plugin goes (AGP 9 has Kotlin built in).
  - **Done when:** both messages are gone from `:android:app:bundleRelease`, all tests and `verifyPaparazziDebug` pass, the iOS
    framework builds, the minified release runs signed in on a phone or emulator, and the pins in `CLAUDE.md` and
    `android/ARCHITECTURE.md` are updated.

## Store / release
**Decided 2026-12-18: family only, no public listing.** iOS through TestFlight internal testers, Android through Google
Play internal testing. Sign-up stays invite-only.
- **Android:** upload key, signing config and versionCode done (2026-12-20): the key and its passwords are in
  `~/.qualityspend/` on Matt's Mac only (back them up; Play App Signing can reset a lost upload key). Its SHA-1/SHA-256 are
  in Firebase and assetlinks.json, and the minified release ran signed in on the emulator. 2026-12-21: Play developer account (Channel Q LLC) and
  app created; versionCode 276 built for internal testing; Play's app-signing SHA-256s (classical and post-quantum) are in
  assetlinks.json. Its SHA-1s/SHA-256s are in Firebase and the web is deployed. Google sign-in works in the Play install (it needed the key Play signs installs with, 53:BE…/61:5B…). Uploads: `android/dev/upload-play.sh` (works; 0.1.0 (293) on internal testing, 2026-12-22). Play Console also needs the App content forms (Data safety, privacy policy URL).
- **Account deletion URL** (Play's Data safety form): https://qspend.channelqdevelopment.com/delete-account/ is live, public,
  with support@channelqdevelopment.com for people who can't sign in. Delete account also removes the
  person's Firebase sign-in record (deployed 2026-12-22, with its delete-only IAM role); untested on a real deletion.
- **iOS:** I7a done (privacy manifest, `ios/dev/upload.sh`). Next: the gates in `ios/PLAN.md` §7a, one at a time, once Apple
  converts Matt's Individual membership to Channel Q LLC (requested; no reply yet). (The Sandbox bank check from the simulator passed 2026-12-21.)
- **Terms and Privacy.** Live at https://qspend.channelqdevelopment.com/terms/ and /privacy/ (2026-12-21; source
  `web/src/content/legal/*.md`: edit, bump "Last updated", `./deploy/deploy-web.sh`). Every blank is filled (Channel Q
  LLC, Minnesota law, support@channelqdevelopment.com); families, bills, goals, retirement, 529 and notifications are
  covered. Sign in shows "By continuing you agree" with links to both on every app
  (2026-12-21; Android has it from 293; iOS ships it with its first TestFlight build). Still to do: a lawyer's read. (Apple/Google logos: done.)
