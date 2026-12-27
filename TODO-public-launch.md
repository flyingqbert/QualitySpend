# TODO: public launch with paid plans (Google Play and App Store)

Linked from `TODO.md`. Written Dec 27, 2026. Goal (Matt): anyone can download QualitySpend, create an account and link
their own banks, paying a monthly plan sized by how many banks they link (e.g. 5 for $4.99, 10 for $8.99). This reverses
the Dec 18, 2026 decision "family only, no public listing". Plaid's paid plan is a prerequisite:
[`TODO-plaid-upgrade.md`](TODO-plaid-upgrade.md).

## What blocks it in today's build

| Blocker | Where it stands |
|---|---|
| Invite-only sign-up | The backend won't start on Cloud Run without `ALLOWED_EMAILS` (`config/AppConfig.kt`); strangers get `not_invited`. |
| No subscriptions | No Play Billing, no StoreKit, no plan/entitlement on the server, no limit on linked banks. |
| iOS not shipped | Gates G1–G4 (`ios/PLAN.md` §7a) wait on Apple converting the Individual membership to Channel Q LLC; a finance app needs the company account. |
| Sign in with Apple | Required by App Store review when Google sign-in is offered; built, hidden until G3. |
| Plaid | Trial = 10 Items total. Public use needs the paid plan and Plaid's production review of a consumer app. |
| Legal | Terms and Privacy are live but unreviewed by a lawyer; selling subscriptions for a bank-data app makes that a must. |
| App review access | Reviewers can't link a real bank; there's no demo account with sample data in production. |

## Pricing decisions (Matt, before any design)

- [ ] **Unit: bank connections (Plaid Items), not accounts.** One sign-in (e.g. the BCU login) can hold checking, savings
  and a card; Plaid bills per Item. "5 bank connections" tracks cost; "5 accounts" doesn't. Fix connection (update mode)
  reuses the Item and shouldn't count.
- [ ] **Prices vs costs.** Apple and Google keep 15% on subscriptions for small businesses ($4.99 → ~$4.24, $8.99 →
  ~$7.64). Get Plaid's per-Item monthly price (Dashboard, Production request form) and make each tier cover its maximum
  Items plus Transactions Refresh calls, with margin.
- [ ] **Store billing is required** for a subscription that unlocks the app: Play Billing (Android), StoreKit (iOS). A web
  checkout (e.g. Stripe) for web sign-ups is optional, later.
- [ ] **Families:** one plan per family, paid by the owner, members share its limit? (recommended) Or per person?
- [ ] **Free tier / trial:** e.g. a 14-day free trial (store introductory offers), or free with no banks linked.
- [ ] **Downgrade / lapse:** block new links, make extra banks read-only, or ask which to keep? After a grace period,
  `/item/remove` the extras so they stop costing a monthly fee.

## Business and accounts (Matt)

- [ ] Reverse the "family only" decision (update `CLAUDE.md` Open items and `TODO.md` › Store / release).
- [ ] Apple: finish the Channel Q LLC conversion, then gates G1–G4, one at a time, each with its "Are you sure?" yes.
- [ ] Plaid: paid plan and production approval for a public app (`TODO-plaid-upgrade.md`).
- [ ] Apple Paid Apps agreement; Google Play payments profile; tax and banking forms on both.
- [ ] Lawyer: Terms, Privacy, and subscription terms (auto-renewal, cancellation, refunds).
- [ ] Store paperwork: Play Data safety, App content and financial features declaration; Apple privacy labels and age
  rating; screenshots, descriptions, support and marketing URLs. Confirm Play's 12-tester / 14-day closed test doesn't
  apply (it's for personal accounts; Channel Q LLC is an organization).

## Backend (design council first, then review council)

- [ ] Open sign-up (drop the `ALLOWED_EMAILS` requirement in production) with abuse limits on sign-ups and link-token
  requests.
- [ ] Plans and entitlements per family: tier, bank-connection limit, status (trial, active, grace, lapsed), source store.
- [ ] Enforce the limit on the server at link-token creation and token exchange; downgrade/lapse handling, including
  `/item/remove` after the grace period.
- [ ] Purchase verification: Google Play Developer API + Real-time developer notifications (Pub/Sub); App Store Server API +
  App Store Server Notifications v2. A plan bought on iPhone works on Android and the web.
- [ ] Capacity: Cloud SQL `db-f1-micro` and the sync scheduler are sized for one family (`deploy/PLAN.md` › Cost); plan for
  many, and monitor Plaid cost per Item.

## Apps

- [ ] Plan screen (paywall) on Android and iOS: purchase, restore, "Manage subscription" links, Apple's required
  subscription wording. Show the limit when linking ("3 of 5 bank connections used").
- [ ] Web: show the plan and send people to their store to change it.
- [ ] Ship Sign in with Apple (G3).
- [ ] Demo account for App Review with sample data (no real bank).
- [ ] The Play Billing library is a new dependency: ask Matt before adding it (CLAUDE.md › versions are pinned).

## Operations

- [ ] Support inbox and response plan (support@channelqdevelopment.com), alerts and a status page.
- [ ] Per-user cost monitoring for Plaid; a kill switch for new links if costs run away.

## Suggested order

1. Matt's pricing, family and downgrade decisions (above).
2. Apple company account → gates G1–G4; Plaid paid plan; lawyer.
3. `/design-council` "Subscriptions and public launch" plan, then `/review-council` phases: backend entitlements and store
   verification, Android paywall, iOS paywall, web plan page, open sign-up last.
4. Store listings and review submissions.
