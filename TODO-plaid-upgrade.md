# TODO: move Plaid from the free Trial to a paid plan

Linked from `TODO.md`. Written Dec 27, 2026 from Plaid's billing docs (https://plaid.com/docs/account/billing/,
https://plaid.com/pricing/) and how the backend uses Plaid today. Some answers are only in the Dashboard; they're marked
**Check**.

## When to do it

- [ ] Only when we need more bank logins. Trial allows **10 Production Items in total**: removing one doesn't free a
  slot, and every relink uses a new one. Trial has no stated time limit.
- [ ] Count Items used so far: Plaid Dashboard › Activity / Usage.

## Before switching

- [ ] List the products to request. On a paid plan you keep **only the products named on the Production request form**.
  The backend uses:
  - **Transactions**: the sync (`products = ["transactions"]` in `ConnectionService.kt` / `PlaidApi.kt`).
  - **Transactions Refresh**: `/transactions/refresh`, at most once per item every 10 minutes (`REFRESH_EVERY` in
    `ConnectionService.kt`) when someone syncs.
  - **Balance**: retirement balances call `/accounts/get` (`HttpPlaidApi.kt`). **Check** on the form whether that's covered
    by Transactions or needs Balance requested on its own.

## Switching

- [ ] Pick **Pay-as-you-go**: dashboard.plaid.com › Settings › Team › Plans
  (https://dashboard.plaid.com/settings/team/plans). No minimum spend or commitment. (Growth is an annual plan with a
  minimum, through sales: overkill for a family app.)
- [ ] Fill in the Production request (https://dashboard.plaid.com/overview/request-products): Transactions, Transactions
  Refresh, and Balance if listed. Finish anything open in the Launch Center
  (https://dashboard.plaid.com/developers/launch-center): company profile (Channel Q LLC), app details, security
  questions. **Check:** approval time isn't published.
- [ ] Read the prices on the form before submitting (not public):
  - **Transactions:** a monthly fee per linked Item as long as its access token exists; calendar months (UTC), not
    pro-rated. Unlinking (`/item/remove`) ends it.
  - **Transactions Refresh:** a fee per call. Every manual sync or Overview pull-to-refresh that triggers one costs money;
    the only cost that grows with use. If it adds up, raise `REFRESH_EVERY` or refresh only on manual sync.

## After approval

- [ ] Nothing in QualitySpend changes: same Production environment, same `PLAID_ENV`, no app release.
- [ ] **Check** whether the Production secret changed. If it did: update it with `./deploy/setup.sh`, then
  `./deploy/deploy-backend.sh` (runbook: `deploy/README.md` › Rotate a secret).
- [ ] **Check** that banks linked during Trial still sync (the docs don't say). Sync each bank once in the app; relink any
  that show "needs re-auth".
- [ ] If adding a Fidelity login later, Plaid may need Fidelity access requested separately.
- [ ] Update the docs: the "free Trial plan" line in `CLAUDE.md` (Open items), the Trial item-limit note in
  `deploy/PLAN.md`, and this file (mark done). Keep invite-only sign-up: it stops strangers creating paid Items.

## Open questions for Plaid support (or the Dashboard) before clicking upgrade

- [ ] How long does approval take?
- [ ] Do API keys / the Production secret change?
- [ ] Do Items created during Trial keep working, or must they be relinked?
- [ ] Price per Item per month for Transactions, and per call for Transactions Refresh.
