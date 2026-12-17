# QualitySpend TODO

Matt's running list. Bigger plans live in `ios/PLAN.md`, `web/PLAN.md` and `deploy/PLAN.md`.

## Features
- **Push notifications.** Designed, not built: `design/push-notifications/` (events, settings, delivery; build phases N1–N4 in delivery.md §10).
- **Pull retirement balances from Plaid.** Designed, not built: [`design/retirement-balances/plan.md`](design/retirement-balances/plan.md)
  (mockups: `mockups.html`; build phases R1–R4 in §10; decisions in §11, all accepted Dec 17 2026). Retirement is typed in by hand today.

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
- **Terms and Privacy URLs.** Drafts exist as Docs (filled-in blanks, family/retirement/goals updates and a
  lawyer's read still to do); then set `Legal.kt` and `web/.../signin/legal.ts`. (Apple/Google logos: done.)
