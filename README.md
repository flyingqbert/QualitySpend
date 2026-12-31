# QualitySpend

A family budgeting app: native iOS and Android apps plus a website, all signed in to the same account,
with bank and credit card transactions pulled in through [Plaid](https://plaid.com).

| Folder | What it is | Status |
|---|---|---|
| `backend/` | Kotlin + Ktor API, Postgres | First version working |
| `shared/` | Kotlin Multiplatform core: API models, Ktor client, repositories, formatting (see [`shared/CONTRACT.md`](shared/CONTRACT.md)) | Android + JVM working; iOS targets declared |
| `android/` | Jetpack Compose app on the shared core (see [`android/ARCHITECTURE.md`](android/ARCHITECTURE.md)) | In progress; debug build signs in as a dev user |
| `ios/` | SwiftUI app on the shared core | Not started |
| `web/` | Next.js website (static export) | P0: shell, dev sign-in, Accounts › devices; see `web/README.md` |

## How the pieces fit

- People sign in with **Firebase Auth** (Apple, Google or email). Every request carries the Firebase ID
  token plus an `X-Device-Id`, so one device can be signed out without touching the others. A device id the server
  hasn't seen is accepted only within 10 minutes of a real sign-in, and only if that sign-in is newer than the person's
  latest device sign-out; otherwise 401 `device_signed_out` (dev sign-in is exempt).
  Each device also remembers its last sign-out, so a session from before it stays refused after signing in there again.
- A bank is linked **once per account**, from any device. The app opens Plaid Link, gets a short-lived
  `public_token`, and hands it to the backend. The backend swaps it for Plaid's `access_token`,
  **encrypts it and keeps it server-side**, and every device then sees the same transactions.
  Devices never see the access token.
- New transactions arrive through `/transactions/sync` with a saved cursor. The sync runs when Plaid's
  `SYNC_UPDATES_AVAILABLE` webhook fires, when someone taps **Sync now**, and right after linking.
  Plaid pulls from the bank on its own schedule (about once a day for some banks), so Sync now first asks it to check
  right away (`/transactions/refresh`, at most once an hour per bank; skipped where Plaid doesn't offer it), and
  apps show when Plaid last checked the bank (`/item/get`, read on every sync) rather than when we last asked.
  Each transaction gets a category from, in order: your own choice, your rules (first match wins),
  Plaid's category mapped onto yours, or Uncategorized. Card payments, transfers and income are
  marked *excluded* and stay out of budgets.
- After every sync, charges that repeat on a steady schedule (weekly to yearly, similar amounts) get a
  **Recurring** label, once each: removing it by hand sticks. Labeling a charge Recurring yourself makes
  later charges from that merchant at a similar amount get the label too.
- When a bank needs you to log in again, the connection shows **Needs re-auth**. Any device can fix it
  by opening Plaid Link in update mode; the access token stays the same.

## Running the backend on your computer

You need **JDK 21** and **Postgres 16**: either Homebrew (`brew services start postgresql@16`, then create the
`qualityspend` and `qualityspend_test` databases owned by user `qualityspend` / password `qualityspend`, see
`backend/dev/create-test-db.sql`) or Docker (`docker compose up -d db`, which creates both).

```bash
# 1. Settings: copy the template, then fill in your Plaid client_id and sandbox secret.
cp .env.example .env
openssl rand -base64 32        # paste the output into TOKEN_ENCRYPTION_KEY in .env

# 2. Database (skip if Postgres is already running via Homebrew)
docker compose up -d db

# 3. Server (http://localhost:8080)
./gradlew :backend:run

# 4. In another terminal: link a fake Sandbox bank and pull its transactions
./backend/dev/sandbox-link.sh
```

Plaid can't send webhooks to `localhost`, so locally new transactions come in with **Sync now**
(`POST /v1/connections/{id}/sync`). To test webhooks, point `PLAID_WEBHOOK_URL` at a tunnel to your machine.

**Signing in locally.** With `APP_ENV=local` and `DEV_AUTH_ENABLED=true`, the server also accepts
`Authorization: Bearer dev-<any-name>`, which signs you in as that test user. This shortcut is switched
off whenever `APP_ENV` isn't `local`.

**Push notifications locally.** `PUSH_SENDER=log` (the default) decides every notification and logs it; nothing is sent.
For real pushes to your phone, opt in with `PUSH_SENDER=fcm` and `FCM_ACCESS_TOKEN_SOURCE=gcloud`: the server sends
through FCM HTTP v1 as your `gcloud` login (`gcloud auth print-access-token`, cached 50 minutes, billed to
`FIREBASE_PROJECT_ID` via `x-goog-user-project`; no key file), so you need `cloudmessaging.messages.create` on the
Firebase project (Owner has it). `POST /v1/dev/notifications/test` then sends each type to your devices. `fcm` without the
`gcloud` source refuses to start off Google Cloud. On Cloud Run the sender uses the service account's metadata token.

**Tests** run against the `qualityspend_test` database:

```bash
./gradlew :shared:jvmTest :shared:testDebugUnitTest :backend:test
```

## API

All `/v1` endpoints need `Authorization: Bearer <Firebase ID token>` and these headers:
`X-Device-Id` (a random id the app makes once per install and keeps), `X-Device-Name`
(e.g. "Matt's iPhone"), `X-Device-Platform` (`ios`, `android` or `web`) and `X-Time-Zone` (IANA id, e.g. `America/Chicago`; decides which month "now" is).
Apps also send `X-Client-Version` (their version name, e.g. `0.1.0`) and `X-Client-Platform` (same values as
`X-Device-Platform`). With `MIN_CLIENT_VERSION_ANDROID`, `_IOS` or `_WEB` set (unset = no check), every `/v1` call
from an older build of that platform, or one that sends no version, gets 426 `upgrade_required` before sign-in is
checked. Any other platform value counts as `other` and is never checked or refused; a call with neither platform
header isn't checked.
Money is in integer cents: positive means spent, negative means a refund or payment. Months look like `2026-11`.
Errors are `{"code", "message", "field"}`: `field` names the request field a 400 is about (`goalCents`, `name`,
`month`, `cursor`…) when the server knows it, else null. Lists that page take `limit` and `cursor` and return
`{"items", "nextCursor"}` (null on the last page).

The API is pre-release: breaking changes are allowed until the first store release (the last one:
`/v1/goals/{id}/entries` now pages as `{items, nextCursor}` instead of a bare array). After that release, response
and request changes are additive only (new fields with defaults); anything breaking needs a new path, or a
`MIN_CLIENT_VERSION_*` bump in the same release. Details: `shared/CONTRACT.md` › Wire format.

| Method | Path | What it does |
|---|---|---|
| GET | `/health` | Server and database are up |
| GET | `/v1/me` | Who's signed in, on which device; `role` (`owner` / `member`) and, for a member, `familyOwnerName`; `seenGuides` (walkthroughs this person has seen) |
| PUT | `/v1/me/guides/{guide}` | Mark a walkthrough (`bills`, `welcome`, `welcome_web`) seen by the signed-in person. Idempotent; an unknown guide is 400 |
| DELETE | `/v1/me` | Delete account: ends every bank connection at Plaid and deletes all of the person's data. Older tokens for that sign-in then get 401 `account_deleted`; a new sign-in starts a fresh account. A family member deletes only themselves; an owner with members deletes the family's data (members get a fresh, empty account) |
| GET | `/v1/family` | Family: the caller's `role`, the `owner`, `members` (`isYou`, `joinedAt`) and, for the owner, pending `invites`. A member reads and edits the owner's data (every route below acts on it), except the **owner-only** routes (403 `owner_only`): Plaid link/exchange, reauth-complete, unlinking, `PATCH /v1/accounts/{id}`, family invites/removal, and `reauthEnabled` in `PATCH /v1/notifications/settings` |
| POST | `/v1/family/invites` | Owner: invite an `email` (replaces its pending invite; 409 `already_member`). Returns `code` (`ABCD-EFGH`, shown only now; only its hash is stored) and `joinUrl` (the QR). Expires in 7 days. A verified email with a pending invite may sign up even when it isn't in `ALLOWED_EMAILS` |
| DELETE | `/v1/family/invites/{id}`, `/v1/family/members/{personId}` | Owner: withdraw an invite / remove a member (they get a fresh, empty account) |
| POST | `/v1/family/join` | `code` (any case, dash optional) for the caller's verified email. 404 `invalid_code` for a bad, expired, used or other-email code; 409 `has_banks` (unlink banks first), `has_members`, `already_member`; 429 past 3 tries a second. Deletes the joiner's own data, in one transaction with the membership. Returns the family |
| POST | `/v1/family/leave` | Member: leave; back to a fresh, empty account (409 `not_member` otherwise) |
| GET | `/v1/devices` | Signed-in devices (drops devices idle 60+ days) |
| DELETE | `/v1/devices/{id}` | Sign one device out |
| POST | `/v1/devices/sign-out-others` | Sign out every other device, or only one platform's (optional `{platform}`) |
| POST / DELETE | `/v1/devices/push-token` | Push notifications (design/push-notifications/delivery.md §4): set `{token}` (1–4096 chars) on the caller's **current** device / clear it (idempotent). 204; never returned or logged (logs carry an 8-char SHA-256 prefix). A token on another device row moves here, and if that row is someone else's it's signed out too; a unique-index collision is retried once, then 409 `push_token_conflict`. 400 `push_unsupported` from the web; 429 past 3 a second. Every sign-out path (device, sign out others, idle 60 days, delete account) clears the token |
| GET / PATCH | `/v1/notifications/settings` | The caller's own notification settings (design/push-notifications/events.md §5; defaults on first read): every scalar field, `offCategoryIds`, `mutesMonth` (the caller's current month in their zone, else the family owner's, else America/Chicago), `mutedCategoryIds` (that month only) and `mutedSeries` (`{id, merchant}`). `reauthEnabled` is null for a member; `creditLimitEnabled` / `lowBalanceEnabled` (E5 Near credit limit, E6 Low balance; on by default, owner and members alike; turning one on baselines it). PATCH: scalar fields only, send only what changes (`clearWarnPercent` turns the warning off); 400 with `field` outside the shared `NotificationSettingsRules` ranges; a member sending `reauthEnabled` gets 403 `owner_only` |
| PUT / DELETE | `/v1/notifications/off-categories/{categoryId}` | Never alert for this category / alert again. Idempotent, 204; archived categories are accepted (the row stays); 404 for another family's or a deleted category; merging or deleting a category drops its rows |
| PUT / DELETE | `/v1/notifications/muted-series/{seriesId}` | Mute / unmute an Upcoming series' reminders, stored by merchant key (survives a `MERCHANT_KEY_VERSION` re-key). Idempotent, 204; PUT 404s unless the id is one of the family's series (detected, hidden or already muted); DELETE of an unmuted id is a no-op |
| PUT / DELETE | `/v1/notifications/mutes/{categoryId}/{month}` | Mute / unmute a category's budget alerts for the caller's current month (204). Last month is accepted and changes nothing (that mute already ended); older is 400 `month_closed`, a later month 400. 404 for another family's category. Joining, leaving or being removed from a family deletes the person's mutes, off categories, muted series and notification log and resets their settings |
| POST | `/v1/plaid/link-token` | Token for opening Plaid Link (`itemId` set = fix a connection). `platform: "web"` adds Plaid's OAuth `redirect_uri`, picked by the server from its `PLAID_WEB_REDIRECT_URIS` allow-list (the entry on the caller's `Origin`, else the first; never a client value; none configured = no redirect URI, non-OAuth banks only). Android sends `androidPackageName` as before |
| POST | `/v1/plaid/exchange` | Finish linking with Link's `publicToken` |
| GET | `/v1/connections` | Linked banks, their accounts and status (`connected` / `needs_reauth`); each account's `setAsideCents` is what its active and reached savings goals hold (paused ones too), plus server-computed `spendableCents` (checking/savings: available, else balance), `freeToSpendCents` (spendable − set aside) and `breakdown` (the Free to spend lines: `balance`/`available`, `pending`/`adjustment`, one `goal` line per goal; null when nothing is set aside), and `plan529` (529 accounts: `growthBp`, `monthlyContributionCents`, `drawStartMonth`, `drawYears`; null until set up; members see it too), and the balance alert amounts `creditAlertLeftCents` (alert when this much credit or less is left) and `lowBalanceCents` (null = Off). Each connection also has `logoUrl` (the bank's logo, relative to the API base and versioned, `/v1/institutions/ins_…/logo?v=…`; null = no logo yet or none) and `brandColor` (Plaid's `#RRGGBB`, only with a `logoUrl`). `PATCH /v1/accounts/{id}` and Overview's connections carry the same |
| POST | `/v1/connections/{id}/sync` | Sync now |
| POST | `/v1/connections/{id}/reauth-complete` | Call after Plaid Link update mode succeeds |
| DELETE | `/v1/connections/{id}` | Unlink a bank and delete its data |
| PATCH | `/v1/accounts/{id}` | Any of: `shown` (Show in QualitySpend), `inOverview` (count in Overview & budgets; off = Transactions only), `creditLimitCents` / `clearCreditLimit` (typed-in limit, kept through syncs), `plan529` (the full 529 projection plan; 400 `not_529` on other accounts, 400 `invalid` with `field` outside the shared `Plan529Math` limits) / `clearPlan529` (not both), and the balance alert amounts (design/balance-alerts/custom-amounts.md §5): `creditAlertLeftCents` / `clearCreditAlert` (cards and credit lines; less than the card's limit; a card gets 10% of its limit, rounded to $10, the first time it has one; Off stays off) and `lowBalanceCents` / `clearLowBalance` (checking, savings, money market, cash management); both $0.01–$1,000,000. Errors, each with `field` and a message from shared `BalanceAlertLevels.Errors`: a value and its clear together 400 `bad_request`; out of range 400 `invalid`; `creditAlertLeftCents` on a card with no limit 400 `no_limit`, not less than the limit (after this PATCH) 400 `above_limit`, on another kind of account 400 `not_credit`; `lowBalanceCents` on another kind 400 `not_depository`. A lowered limit at or under the amount pauses the alert (kept). Changing an amount or the limit, or showing the account again, re-decides its alert episodes silently (an edit never sends) |
| GET | `/v1/transactions` | Filters: `month`, `from`/`to` (inclusive ISO dates), `category` (id or `uncategorized`; repeat for any of several), `accountId`, `labelId`, `needsReview`, `pending`, `excluded`, `categorySource` (`plaid`/`rule`/`manual`/`none`; repeatable), `search`, `overview` (only accounts counted on Overview), `spending` (only what budgets count: accounts counted on Overview, not excluded, not paid from savings; with `month` and `category` the rows add up to that budget line, a split matching by its lines only). `sort` = `date` (default) / `amount` / `merchant`, `order` = `asc` / `desc` (default desc, merchant asc); ties newest first, and the cursor carries the order (a cursor from another order is 400). `limit` (max 200), `cursor`. The review queue is `needsReview=true` in the default order (date, then id, newest first: the apps' queue order), `limit=200` |
| GET | `/v1/transactions/summary` | Same filters; totals over every match: `count`, `totalCents` (purchases minus refunds), `excludedCount` (payments/transfers/income, not added) |
| POST | `/v1/dev/reset` | **Local only** (dev sign-in on): delete your transactions (`removeRules`, `removeLabels` optional), clear sync cursors and re-sync |
| POST | `/v1/dev/notifications/test` | **Local only** (dev sign-in on): one sample notification of `{type}` (a `PushType` wire value; no body = one of every type) to your devices through the configured push sender (real pushes with `PUSH_SENDER=fcm`, see "Push notifications locally"), nothing logged in `notification_log`. Returns `{sent}`; 400 for an unknown type, 409 `push_off` with `PUSH_SENDER=off` |
| POST | `/internal/notifications/tick` | **Google Cloud only** (Cloud Scheduler, every 5 minutes, OIDC as the invoker like the other `/internal/` routes): releases deferred notifications, retries and reclaims, runs each person's daily Upcoming and digest evaluations by their local time, deletes rows older than 13 months. 204 even when sends failed. Locally the same pass runs in-process every minute |
| POST | `/internal/retirement/refresh` | **Google Cloud only** (Cloud Scheduler job `retirement-refresh`, daily 06:00 America/Chicago, OIDC like the other `/internal/` routes): queues the usual `/internal/sync/{itemId}` task for each connected bank holding a linked retirement account that hasn't synced in 20 hours (investment-only banks rarely send webhooks). Logs `{selected, enqueued}`; 204 |
| GET / PATCH | `/v1/transactions/{id}` | Read (rows carry `ruleId`: the rule that filed it while `categorySource` is `rule`); set category, note, labels, reviewed or excluded |
| POST | `/v1/transactions/bulk` | On `ids`, or on every visible row a `filter` matches (the list's filters as a body; not both; 1,000 rows max, 400 above; optional `expectedCount` with `filter`: 409 `count_changed` when a different number matches now): `categoryId` (by hand), `addLabelIds`, `removeLabelIds`, `markReviewed` / `reviewed` (false = back to Needs review), `excluded` (409 `paid_from_savings` if any is). With `categoryId`, split purchases keep their lines, category and review state; labels and `excluded` still reach them. Returns `{updated, previous, splitsKept, reviewed}`: rows changed, each as it was (category, `categorySource`, `ruleId`, excluded, needsReview, labels), split purchases the category skipped, and rows moved out of Needs review |
| POST | `/v1/transactions/restore` | Undo a bulk change: send `previous` back as `items`; each row is put back exactly (`manual` stays manual). Ownership per row: gone, hidden or other people's rows (and rows whose category is gone, or now paid from savings while the snapshot says excluded) are skipped and counted. Returns `{restored, skipped, items}` |
| PUT | `/v1/transactions/{id}/splits` | Split across categories (lines must add up; empty list un-splits) |
| POST / DELETE | `/v1/transactions/{id}/paid-from-goal` | Paid from savings (`goalId`): a `paid` ledger entry of −min(purchase, saved) linked to the purchase; the purchase is left out of budgets and Overview spending **in full** (`SPENDING_TRANSACTIONS`), stays in Transactions. A goal left at $0 becomes `paid`; with money left it settles like a take-out (the app asks Keep / Take out only for a goal that had reached its target). Pending and split purchases are fine: the link follows pending → posted, and a charge that posts (or changes) for less takes only that from the goal (money that comes back to a paid or completed goal stays released). If the bank removes the purchase, or its bank is unlinked, the payment is undone (the goal gets its money back; that ledger line can't be restored: 409 `purchase_removed`). Refunds/income and excluded rows are 400; excluding a paid purchase is 409 `paid_from_savings`; 409 `already_paid` / `goal_closed`; 404 for someone else's or a hidden account's purchase, or someone else's goal. DELETE soft-removes the entry: back in budgets, a `paid` goal reopens, a completed one stays completed. Both return `{transaction, goal}` |
| GET / POST | `/v1/categories` | List (`includeArchived=true` for all) / create your own |
| PATCH | `/v1/categories/{id}` | Rename, set or clear budget, rollover, archive |
| POST | `/v1/categories/reorder` | Set display order |
| POST | `/v1/categories/{id}/merge` | Merge into another category |
| GET / POST / DELETE | `/v1/labels`, `/v1/labels/{id}` | Labels such as "Kids" or "Reimbursable" |
| GET / POST | `/v1/rules` | List / create (`applyToPast` re-runs rules on old transactions) |
| PUT / DELETE | `/v1/rules/{id}` | Edit / delete |
| POST | `/v1/rules/reorder`, `/v1/rules/{id}/apply`, `/v1/rules/apply` | Order (first match wins) / apply one rule to past / run all rules (rule-filed transactions skip review) |
| GET | `/v1/budgets/{month}` | Budget, carry-in, spent and remaining per category, with each line's `status` (`under`/`over`/`no_budget`) and uncapped `percent`; the month's `spentInBudgetedCents`, `leftCents`, `percent`, and `daysLeft` counted from `asOf` (the caller's today; null for another month). Overview's `budget` and the PUT/DELETE responses are the same shape |
| GET | `/v1/budgets/{month}/{categoryId}/days` | One category's graph: running spending totals by day (`totalsCents`, through today; the last one is its `spentCents`) and the whole month before (`previousTotalsCents`), the same shape as Overview's `spendingDays`. 404 for someone else's category |
| GET | `/v1/spending/years/{year}` | Year in review: twelve `months` (`month`, `totalSpentCents`, each equal to Overview's total for that month), the year's `totalSpentCents`, and `firstYear`, the first year with spending (the caller's current year when there's none). 400 for a bad year |
| GET | `/v1/overview?month=` | The app's Overview in one call: the month's budgets, needs-review count and first 5 rows, uncategorized count, connections, and `goalsSummary` for the Saving card: `goals` (the goals holding money; same shape as `/v1/goals`) plus server totals over them, `count`, `totalSavedCents`, `totalGoalCents` |
| PUT / DELETE | `/v1/budgets/{month}/{categoryId}` | Override / restore one month's budget |
| GET | `/v1/bills/{month}?today=` | Bills cards for a month (design/bills-setup/plan.md §2): cards added by then and not removed yet, plus old imports with an amount that month or the month before. Amount: entry (imported sheet), else the sum of labeled posted transactions from `labelFrom` on, else typed. Plus the balance before, the server's `billsTotalCents`, `withholdingTotalCents` and `leftCents` (null without a balance), `suggestions` / `canRestoreSuggestions` (this month and the next only) and `labelUse`; every bills write that returns a month returns the same. `today` is the client's date, used when within 2 days of the server's date in America/Chicago (else the server's) |
| POST | `/v1/bills/{month}/types?today=` | Add a card from the month on: `{ createId, kind, name, suggestionKey?, amountCents? }` (the amount is for withholding, and required). 201 `{ typeId, result: new / back, month }`; 200 and no change for a repeated `createId`. 409 `duplicate_name`, `name_until` |
| GET | `/v1/bill-types/{id}/history?month=YYYY-MM` | A bill card's 12 months up to `month` (kept for older apps; use `/chart`) |
| GET | `/v1/bill-types/{id}/chart?month=YYYY-MM` | The same 12 `points`, plus `averageCents` (rounded down), `highCents`, `lowCents` over the months above $0 (null without any). It goes by the card's label: months before the label counted come from the card that held it then (`cardName` when that has another name). `continuesOn`: where a removed card's label went |
| PATCH | `/v1/bill-types/{id}?today=` | Rename a card (`name`); tie it to a label (`labelId`, or `newLabelName` to create or reuse one by name) or clear it (`clearLabel`); labels not for withholding. `month`: the one on screen (absent: this month). 409 `duplicate_name`, `name_until`, `label_in_use`, `card_removed` |
| POST | `/v1/bill-types/{id}/remove?today=` | `{ month }`: take the card off from that month on; earlier months keep it. Returns `{ month, previous }` (`previous` null on a repeat). 409 `card_removed` if it was removed from another month |
| POST | `/v1/bill-types/{id}/restore?today=` | Undo: `{ month, previous }` from the remove. Repeating it is fine. 409 `undo_name_taken`, `undo_label_taken`, `undo_changed` |
| POST | `/v1/bill-suggestions/dismiss` / `restore` | Hide suggested bills / show them again, for the household: `{ keys: [...] }` or `{ all: true }`. Idempotent; 204, so refetch the month |
| PUT | `/v1/bills/{month}/types/{id}` | Set a card's amount for a month (withholding: saves the month's set; later months carry it); 404 in months after the card was removed |
| DELETE | `/v1/bills/{month}/types/{id}` | Remove a bill amount typed in for the month (the card shows "—" again) |
| PUT | `/v1/bills/{month}/balance` | Set or clear (`null`) the month's "Balance before" |
| GET / POST | `/v1/goals` | Savings goals (money set aside on paper in a shown checking/savings account; nothing moves at the bank) / create one (`name`, `goalCents`, `accountId`, `contributionCents`, `schedule` `day_of_month` with `scheduleDay` 1–28 or 31 = last day, or `paycheck` with `paycheckPayer` (a candidate's `payer`) and `paycheckEvery` 1–26; optional `autoIncrease` {`kind` `percent` (value in basis points, ≤ 10,000) or `amount` (cents), `value`, `everyMonths` 1–120}, first increase `everyMonths` from today) |
| (all goal responses) | `derived` | Every goal the server returns (`/v1/goals`, writes, ledger results, Overview's `goalsSummary.goals`) carries `derived`, worked out with the shared goal math as of the caller's today (`X-Time-Zone`; `asOf`): `leftCents`, `percent`, `effectiveContributionCents` (increases applied), `nextContribution` {`date` (null for a paycheck without a known cadence), `amountCents`, `paychecksAway`, `text`}, `increaseNextOn`, `projectedReachMonth` + `projectionText`, `pausedByAccount`, `canPause` / `canWithdraw` / `canPayFrom`, `statusKey` (`schedule`, `needs_account`, `auto_save_off`, `saving_paused`, `reached`, `kept`, `paid`, `completed`) with English `statusText`, `scheduleText`, `progressText`, `increaseText` |
| POST | `/v1/goals/preview` | The goal editor's draft worked out without saving (`goalId` for an edit, else a new goal needing `accountId`; the rest as on create): returns the goal with its `derived` values. Read-only, validated like the writes, 404 for someone else's goal or account, 429 `rate_limited` (with `Retry-After`) past ~10 previews a second per user (shared with the retirement preview) |
| GET | `/v1/goals/paycheck-candidates?accountId=` | Paychecks to save on: posted deposits into the account from the last 180 days, by payer (2+ deposits), newest payer first, each with `cadenceDays` (null until steady) and its last 4 deposits; 404 for an unknown or someone else's account, 400 for one that can't hold a goal |
| PATCH / DELETE | `/v1/goals/{id}` | Edit (send only what changes; an unchanged account isn't re-checked); a new payer, switching schedules or another account for a paycheck goal restarts saving from today (no catch-up), a new `paycheckEvery` restarts the count, paycheck fields without the paycheck schedule are 400; `autoIncrease.kind` `off` turns it off, a new `everyMonths` moves the next increase; `status`: `completed` (Mark complete, releases the money), `paid` ("Take $X out" after paying a purchase from it; needs a paid entry) or `active` (reopen a completed or paid goal) / delete with its history |
| GET / POST | `/v1/goals/{id}/entries` | Ledger, newest first, paged (`limit` default 50, max 200; `cursor`) as `{items, nextCursor}` / add money (`one_time`, allowed past the goal) or take money out (`withdrawal`, never below $0 saved); returns the goal and the entry |
| DELETE / POST | `/v1/goals/{id}/entries/{entryId}`, `…/{entryId}/restore` | Remove one ledger line (refused if saved would go below $0) / undo that; return the goal (and entry). Completed goals answer 409 `goal_closed` to any ledger change; restoring a paid entry whose purchase is paid again elsewhere is 409 `already_paid`; restoring a paycheck's line whose deposit the bank removed is 409 `paycheck_removed` |
| GET | `/v1/retirement` | Retirement calculator: `settings` (`roiBeforeBp`, `roiAfterBp`, `taxRateBp`; defaults 700 / 500 / 2800 until first changed) and `people` (0–2, by `position`). Months are `YYYY-MM`, rates basis points, money cents; `projection` (null with nobody): per person, household monthly income, totals and the chart, as of the user's month (`asOfMonth`), computed with the shared `RetirementMath`. **Balances from Plaid** (design/retirement-balances): each person has `balanceSource` (`typed` / `linked`: the sum of `accountIds`' balances, never below 0, dated by the oldest / `paused`: linked, but `paused` `{reason: reauth / hidden / missing / no_balance, accountId, itemId, institutionName, accountLabel}` says why one isn't syncing, and the newer of the typed value and the last synced total is used), `balanceAsOf` (the date is Plaid's own, not our sync time), `released` (`{at, kind: unlinked / moved, name}`: links cleared, typed again at the last synced total; cleared by a typed save or a new link) and `accountIds`. `balanceCents` / `balanceUpdatedAt` are that overlay, worked out on every read (never stored by a sync). `growsFrom` (synced data only, also after a release until a typed save): the projection grows the balance from that instant to now at the before-retirement return; typed balances count as entered today. Top level `eligibleAccounts`: the household's shown accounts that can count (`{accountId, label, mask, institutionName, unmarked, balanceCents, balanceDate, balanceAsOf, personId, itemStatus}`; the server's subtype list in `Visibility.kt`, retirement ones first). Members get the same |
| PATCH | `/v1/retirement/settings` | Send only what changes; ranges 0–1500 / 0–1200 / 0–9900 |
| POST | `/v1/retirement/people` | Add a person (`name`, `birthMonth`, `salaryCents`, `contributionBp`, `matchBp` (of what they put in, ≤ 20,000), `matchUpToBp`, `pensionBp`, `balanceCents`, `stopWorkMonth`, `withdrawalAge` 1–120, `retirementYears` 1–80); a third is 400 "Two people max." |
| POST | `/v1/retirement/preview` | The saved plan with overrides, without saving (a `balanceCents` override on a `linked` person is 409 `balance_linked`, as PATCH): `settings` (fields as on PATCH) and `people` (with `id`: that saved person's changed fields, 404 if not yours; without: someone not added yet, every field required); returns the `/v1/retirement` shape with its `projection` from the same `RetirementMath`. Read-only, checked like the writes, rate-limited with the goal preview (429) |
| PATCH / DELETE | `/v1/retirement/people/{id}` | Edit (send only what changes; the merged answers are checked; a withdrawal age before the stop month is allowed; sending `balanceCents` stamps `balanceUpdatedAt` and clears `released`; 409 `balance_linked` "This balance syncs from linked accounts." on a `linked` person) / delete (frees their accounts). 404 for someone else's |
| PUT / DELETE | `/v1/retirement/people/{id}/accounts/{accountId}` | **Owner-only** (403 `owner_only`). Count an account toward the person's balance / stop counting it; both idempotent (200 when nothing changes) and return the `/v1/retirement` shape plus `change` (`movedFrom`, `releasedPersonId`). An account counts for one person: PUT on another person's account moves it, and if it was their last they're released (`moved`) at their total. DELETE of the last account: typed again at the total shown. 404 for a person or account outside the household; 400 `not_retirement` ("This account can't count toward retirement.") for one not in the list or hidden. Unlinking a bank (`DELETE /v1/connections/{id}`) releases (`unlinked`) everyone linked to it, clearing all their links |
| GET | `/v1/upcoming?today=` | Upcoming expenses (design/upcoming-expenses/plan.md): the data owner's recurring series from Overview charges (`OVERVIEW_TRANSACTIONS`, not excluded, pending included) that carry the Recurring label and aren't hidden. Per item: `status` (upcoming / late / unknown), `section` (late / next30 / later / unknown), `onCard` (≤ 4, ≤ 1 late), `cadence`, `stepDays` (28-day bills), `expectedOn` / `earliest` / `latest`, `dateKind` (single / range / around / by / unknown), `dropAfter`, `usualCents`, `amountVaries`, `minCents` / `maxCents`, last charge, `source` (detected / labeled); plus `totalCents` / `totalApprox` for the next 30 days and `dismissed` (hidden merchants). `today` is the client's date, used when within 2 days of the server's UTC date (else the server's; echoed). Both roles |
| GET | `/v1/upcoming/{id}/charges?today=` | A listed or hidden series' newest 6 charges (`TransactionDto`s, newest first); 404 for an unknown, someone else's or gone series |
| POST | `/v1/upcoming/{id}/dismiss` / `restore` | Not recurring (hide the merchant from Upcoming; the tagger stops labeling its new charges; labels untouched) / Bring back (and label what came meanwhile). Idempotent, `{ id, dismissed }`; 404 unless the id is a current series or a stored hide of the caller's family. Labeling a charge Recurring by hand also brings its merchant back |
| GET | `/v1/institutions/{institutionId}/logo?v=` | **No auth.** A bank's logo (Plaid's public brand asset, PNG ≤ 64 KB, ≤ 512 px), as named by a connection's `logoUrl`. `Cache-Control: public, max-age=31536000, immutable`, `ETag` (304 on `If-None-Match`); `v` is only a cache key (any value gets the current bytes); 404 (cached 5 min) when there's no logo or the id isn't `ins_<digits>`. Never calls Plaid: logos are fetched and cached once per institution after a link or sync (3 s budget; retried 1 h / 6 h / 24 h / daily on failure, rechecked every 30 days) |
| POST | `/webhooks/plaid` | Plaid webhooks (signature-checked) |

Monthly savings contributions are set aside only by the server: after every sync (once the sync has
committed) and hourly (in-process `SavingsTicker`), each goal in its own transaction, one per goal per
month (`savings_entries.period_key`), in the person's time zone (`users.time_zone`, remembered from the
last request that sent `X-Time-Zone`: with devices in different zones, the last one to call wins; requests
without the header use it too). A contribution that would pass the goal is cut to what's left and the goal
becomes `reached`. Saving pauses while a goal's account is hidden, isn't a checking/savings account, or its bank is removed (the same rule as the shared `SavingsGoal.isPaused`), and resumes from
that day (no catch-up) when the account is shown again or another one is picked.

Request and response shapes are in
[`shared/src/commonMain/kotlin/com/qualityspend/shared/api/Dtos.kt`](shared/src/commonMain/kotlin/com/qualityspend/shared/api/Dtos.kt).

**OpenAPI spec:** [`api/openapi.yaml`](api/openapi.yaml) (OpenAPI 3.1) describes every `/v1` route and DTO for clients
that don't use `shared` (the web app). It's generated, not hand-written: after adding or changing a route (list it in
`backend/src/main/kotlin/com/qualityspend/routes/ApiSpec.kt`) or a DTO, run

```bash
./gradlew :backend:openApi      # rewrites api/openapi.yaml; commit it with the change
```

`:backend:test` fails if the checked-in file is stale or a registered `/v1` route is missing from `ApiSpec.kt`;
`:shared:jvmTest` compares key DTOs to golden JSON files. The web app can generate TypeScript types with
`npx openapi-typescript api/openapi.yaml -o <web>/src/api/schema.d.ts`. Details: `shared/CONTRACT.md` › Wire format.

## Not built yet

- Moving to Google Cloud: Cloud Run, Cloud SQL, Cloud Tasks for background syncs, Cloud KMS instead of the local encryption key
- Push notifications: the apps' side (N3 Android display, N4 iOS). The server decides, logs and can send every
  notification (design/push-notifications): `PUSH_SENDER=fcm` sends through FCM HTTP v1 (`FcmPushSender`), `log` (the
  local default) writes each one to the log instead, `off` turns evaluation off. Production still runs the dark launch
  (`log`) until it's switched in `deploy/setup.sh`
- The iOS and web apps (Android is in progress)
