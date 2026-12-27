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
