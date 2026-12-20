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
- **Android:** release key and signing config; add the new key's fingerprints (and Play's app-signing key's) to Firebase
  and `web/public/.well-known/assetlinks.json`; run the minified release build on a phone (it compiles, never run).
- **Account deletion URL** (Play's Data safety form): https://qualityspend.web.app/delete-account/ is live, public,
  with support@channelqdevelopment.com for people who can't sign in. Removing the Firebase sign-in record on delete is not built.
- **iOS:** I7a (privacy manifest, `ios/dev/upload.sh`), then the gates in `ios/PLAN.md` §7a, one at a time.
- **Terms and Privacy URLs.** Drafts exist as Docs (filled-in blanks, family/retirement/goals updates and a
  lawyer's read still to do); then set `Legal.kt` and `web/.../signin/legal.ts`. (Apple/Google logos: done.)
