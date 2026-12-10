# QualitySpend TODO

Matt's running list. Bigger plans live in `ios/PLAN.md`, `web/PLAN.md` and `deploy/PLAN.md`.

## Features
- **Upcoming expenses from recurring costs.** List what's due next (merchant, expected date, usual amount),
  built on what the backend already finds: `RecurringDetector` (`backend/.../service/Recurring.kt`) groups
  charges by merchant and spots a steady cadence (weekly, biweekly, monthly, quarterly, yearly), and
  `RecurringTagger` gives those charges the "Recurring" label after every sync (once per charge,
  `recurring_tagged`; labeling one by hand teaches it the merchant). Next date = last charge + cadence;
  amount = the series' usual amount. Decide where it shows (Overview card, Budgets/Bills).
  - Dates are approximate: show the usual day of the month, or a short range when it moves around.
  - A charge labeled "Recurring" by hand with no cadence yet is "date unknown", not guessed.
  - A yearly charge needs two charges (over a year of history) before it has a date.
  - When the amount varies (utilities), say it's approximate ("about $84").
- **Spending graph on iOS.** Android and web have it (the Spent card's gear: running total, daily, no graph). iOS: draw
  it from `SpendingChartDisplay` and keep the choice in `UserDefaults` through `SpendingGraphStore`.
- **Push notifications.** Not started (Android + iOS).
- **Pull retirement balances from Plaid.** Retirement is typed in by hand today; link investment/retirement
  accounts and fill each person's balance.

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
- **Official Apple and Google sign-in logos** from their brand kits (never redrawn), plus Terms and
  Privacy URLs.
