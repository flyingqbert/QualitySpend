# QualitySpend TODO

Matt's running list. Bigger plans live in `ios/PLAN.md`, `web/PLAN.md` and `deploy/PLAN.md`.

## Features
- **Push notifications.** N1 and N2 built and deployed in log-only mode (nothing is sent yet); N3 and N4 are left: `design/push-notifications/` (phases in delivery.md §10).
- **Try retirement balances from Plaid on a real account.** Built and deployed 2026-12-18
  ([`design/retirement-balances/plan.md`](design/retirement-balances/plan.md)); linking a real retirement account is untested.

## Data checks
- **Pending credit-card amounts with the wrong sign.** BCU Visa pending charges seemed to arrive negative,
  which throws off the Spent total. Since 0371636 (V20) a posted transaction keeps the amount its pending
  version had in `pending_amount_cents`. Once a few weeks of data exist, compare (read-only, Cloud SQL):
  ```sql
  SELECT date, merchant, pending_amount_cents, amount_cents FROM transactions
  WHERE pending_amount_cents IS NOT NULL ORDER BY date DESC;
  ```
  If pending amounts are reliably reversed, add a per-card "Pending amounts come in reversed" setting.

## Store / release
**Decided 2026-12-18: family only, no public listing.** iOS through TestFlight internal testers, Android through Google
Play internal testing. Sign-up stays invite-only.
- **Android:** upload key, signing config and versionCode done (2026-12-20): the key and its passwords are in
  `~/.qualityspend/` on Matt's Mac only (back them up; Play App Signing can reset a lost upload key). Its SHA-1/SHA-256 are
  in Firebase and assetlinks.json, and the minified release ran signed in on the emulator. 2026-12-21: Play developer account (Channel Q LLC) and
  app created; versionCode 276 built for internal testing; Play's app-signing SHA-256s (classical and post-quantum) are in
  assetlinks.json. Its SHA-1s/SHA-256s are in Firebase and the web is deployed. Google sign-in works in the Play install (it needed the key Play signs installs with, 53:BE…/61:5B…). Uploads: `android/dev/upload-play.sh`, once its service account is set up (android/ARCHITECTURE.md › Release). Play Console also needs the App content forms (Data safety, privacy policy URL).
- **Account deletion URL** (Play's Data safety form): https://qspend.channelqdevelopment.com/delete-account/ is live, public,
  with support@channelqdevelopment.com for people who can't sign in. Removing the Firebase sign-in record on delete is not built.
- **iOS:** I7a done (privacy manifest, `ios/dev/upload.sh`). Next: the gates in `ios/PLAN.md` §7a, one at a time, once Apple
  converts Matt's Individual membership to Channel Q LLC (requested; no reply yet). (The Sandbox bank check from the simulator passed 2026-12-21.)
- **Terms and Privacy.** Live at https://qspend.channelqdevelopment.com/terms/ and /privacy/ (2026-12-21; source
  `web/src/content/legal/*.md`: edit, bump "Last updated", `./deploy/deploy-web.sh`). Every blank is filled (Channel Q
  LLC, Minnesota law, support@channelqdevelopment.com); families, bills, goals, retirement, 529 and notifications are
  covered. Sign in shows "By continuing you agree" with links to both on every app
  (2026-12-21; Android and iOS need a new build). Still to do: a lawyer's read. (Apple/Google logos: done.)
