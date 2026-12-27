# Balance alerts: E5 Near credit limit, E6 Low balance (plan, rev 2)

Status: plan, not built. Extends `design/push-notifications/` (events.md, delivery.md, settings-sheet.md). Everything
not changed here stands as written there: the notification log and claim (events.md §3.1), quiet hours and re-check
(§4), channels and lock screen (§4.4), the settings model and its rules (§5), the Accounts › Notifications sheet
(settings-sheet.md). Mockup: `design/balance-alerts/mockups.html`. Latest migration is V33, so this is **V34**.
Rev 2 answers review round 1 (balance math out of SQL, one writer and its lock, log key, edge cases, API errors, 150%).

## 0. Decision summary

| # | Event | Fires when | Level set where | Default | Who |
|---|---|---|---|---|---|
| E5 | **Near credit limit** | A sync moves a card's used share of its effective limit (manual ?: Plaid) to or past the card's level | Per account, in its settings sheet: Off, 50, 75, 80, **90**, 95% | Switch **on**; every credit card's level **90%** | Owner and members |
| E6 | **Low balance** | A sync moves a checking or savings account's spendable balance below its level | Per account, in its settings sheet: Off, $50, $100, $250, $500, $1,000, $2,500 | Switch **on**; every account's level **Off** (nothing fires until a level is picked) | Owner and members |

- **Levels are per account and belong to the household** (stored on `accounts`), set by the owner, like the credit
  limit (`PATCH /v1/accounts/{id}` is already owner-only). Each person only chooses whether they hear them (their own
  switch). One card can be at 90% and a HELOC off; the family sees one number per account.
- **One dip alerts once.** Each crossing starts an *episode* stored on the account (`credit_alert_since`,
  `low_balance_since`), exactly like E2's `reauth_since`. The log row is `(person, event, account id, since)`. The
  episode ends only past a re-arm margin (hysteresis, §2.1), so a balance wobbling around the level never re-alerts.
- **Evaluated in sync only**, right where balances are written (`upsertAccounts`), by one Kotlin writer
  (`BalanceAlertEpisodes.recompute`, §2.2) under the item's sync lock, with the evaluator called **after commit**.
  Edits to a level or a limit go through the same writer and never send (§2.5).
- **Copy names the level, never the balance**: "… is below $500", "… passed 90% of its credit limit". This changes
  Matt's rule [M] to **"alert levels may appear, balances never"**: open question 1. Once he says yes, that sentence
  is written into events.md §7 (and the payload/copy tests' comments) **before shipping**; if he says no, the strict
  copy in §10.1 ships instead.
- **Tap → Accounts, scrolled to that account's row** (its balance line is there, masked if Hide balances is on), for
  owner and members alike; no sheet opens (§7). 1 tap.
- **Web**: the two level rows in the web account settings sheet (owner); no web notification settings ([M2] 5).

## 1. Goal and flows

A family hears when a card is nearly maxed or checking is running low, in time to pay or move money, without
nagging, and without a balance on the lock screen.

| Flow | Steps | Taps |
|---|---|---|
| Set a low balance alert | Accounts › tap the checking row → **Low balance alert** → **Below $500** (saves, back to the sheet) | 3 (from Accounts) |
| Change a card's level | Accounts › tap the card row → **Near-limit alert** → **80%** | 3 |
| Turn an alert off for one account | Same row → **Off** | 3 |
| See the account from a notification | Tap it → Accounts, scrolled to the row, row briefly focused (TalkBack focus) | 1 |
| Stop hearing one event (me only) | Accounts › **Notifications** → switch | 2 |
| Stop hearing it from the shade (Android) | Long-press → channel switch | 2 |
| Level set but my own switch is off | In the picker, the note's **Turn on** | +1 |

## 2. Rules (server)

### 2.1 What's measured: shared math, the number the app already shows (no balance math in SQL)

All of this is Kotlin in shared **`BalanceAlertMath`**, the same functions `Account.balanceDisplay` (AccountDisplay.kt)
uses for the row's "$412.00 available of $5,000.00", so the alert and the row can't disagree. SQL only reads rows and
writes `since` by account id.

- **E5**: `limit = manual ?: plaid`; `left = manual − current` when a manual limit is set, else Plaid's `available`
  when reported (BCU's `available = 0` with no Plaid limit = not reported), else `limit − current`;
  `used = max(0, limit − left)`. **Past** when `used × 100 ≥ level × limit` (integer cents × percent; 89.99% is not 90).
  **Re-armed** when `used × 100 < (level − 5) × limit` (90% re-arms under 85%).
- **E6**: `spendable = available ?: current` (the server's `spendableCents`, moved into the same shared function).
  Not Free to spend: set-asides are on paper; the risk is an overdraft (open question 4). **Past** when
  `spendable < level`. **Re-armed** when `spendable ≥ level + max(level / 10, 2500)` ($500 re-arms at $550).
- **Eligible**: `shown = true`, `missing_since IS NULL`, item `status = connected`, currency USD.
  - E5: `type = credit`, or `type = loan` with a limit (a HELOC; level Off by default).
  - E6: `type = depository`, subtype in a shared list (`checking`, `savings`, `money market`, `cash management`).
    CDs, HSAs and 529s never get the row.
  - **Count in Overview doesn't matter** (a card left out of budget totals can still max out); **hidden accounts get
    no alerts**. The level list's help line says so (§3.2).
- **Edge cases** (each a `BalanceAlertMath` test vector):

| Input | Result |
|---|---|
| Credit `current` negative (overpaid) | `used` clamps to 0: not past; an open episode re-arms |
| Credit `available` above the limit | `left > limit`, `used` clamps to 0: same as above |
| `iso_currency_code` set and not `USD` | Not evaluated; the episode is left as it is (needs the new column, §8) |
| Balance null, or (E5) no effective limit, or limit ≤ 0 | **Sync:** not evaluated, episode left as it is (no data isn't a recovery). **Edit:** see §2.5 |
| Level Off | Episode cleared in every mode |

### 2.2 One writer: `BalanceAlertEpisodes.recompute(tx, accountIds, mode)`

The only code that writes `credit_alert_since` / `low_balance_since`. Modes: `sync`, `edit`, `baseline`.

1. **Lock first.** Every caller holds the item's sync lock, the advisory lock `SyncService.lockItem` already takes
   (`pg_advisory_xact_lock(hashtextextended('plaid_item_sync:<itemId>', 0))`), moved to a shared `Tx.lockItemSync(itemId)`.
   Sync holds it already; the PATCH and the baseline take it for the account's item before reading. So a sync and a
   PATCH on the same account are serialized, and each sees the other's committed balance and level.
2. Read the accounts (balances, limits, levels, currency, `since`, `alerts_checked_at`) and decide in Kotlin with
   `BalanceAlertMath`.
3. Write by id, conditionally: start `UPDATE accounts SET credit_alert_since = ? WHERE id = ? AND credit_alert_since IS
   NULL RETURNING id`; end `… SET credit_alert_since = NULL WHERE id = ? AND credit_alert_since IS NOT NULL`. `since` is
   `now()` **truncated to whole seconds before it's written**, so the log's `period` and the re-check compare equal values.
4. Set `alerts_checked_at = now()`. Return the episodes that started, each tagged `send` or `silent`.

| Mode | Called from | Starts are | Ends use |
|---|---|---|---|
| `sync` | `SyncService`, in the `upsertAccounts` transaction, after the balance loop | `send`, except an account whose `alerts_checked_at` is null (its first look: shipping V34, a first link, a relinked item's new account ids): `silent` | re-arm margin |
| `edit` | `PATCH /v1/accounts/{id}` changing a level, the manual limit, or `shown` back on | `silent` | plain level (not past → cleared). No effective limit after the edit (manual cleared, no Plaid limit) → cleared |
| `baseline` | Turning E5/E6 on, first device, joining a family | nothing changes on `accounts`; writes `silent` log rows for open episodes | n/a |

- After commit, the caller hands the started episodes to a new hook `balanceAlertsStarted(started)` (never throws into
  the sync or the PATCH). The evaluator writes one log row per recipient through the existing `LogWriter`: `send` →
  `pending` (or `deferred` in quiet hours); `silent` → `silent`.
- **No SQL backfill in V34.** Existing accounts start with `alerts_checked_at` null, so each one's first sync after
  deploy is its silent baseline. Shipping sends nothing.
- **Relinked bank** (new Plaid account ids): new rows, `alerts_checked_at` null, so a silent baseline, not a fresh alert.
- **Re-runs, webhook retries, two instances**: the lock plus `WHERE since IS NULL` start an episode once, and the log
  key conflicts. Nothing sends twice.
- **Flapping**: a new episode within 24 hours of the last *sent* row for the same `(person, event, account)` is written
  `silent`, as E2 does.

### 2.3 The notification log key

| Column | E5 | E6 |
|---|---|---|
| `event` | `credit_limit` | `low_balance` |
| `ref_id` | the account id (uuid text) | the account id |
| `period` | `credit_alert_since`, `NotificationPeriods.episode(since)` (whole-second ISO, as `reauth`) | `low_balance_since`, same |

- The primary key `(person_id, event, ref_id, period)` is unchanged. **V34 replaces the `event` CHECK** on
  `notification_log` to add the two values.
- **Account deleted** (a bank unlinked, account delete): `ref_id` has no FK, and no cleanup is needed. Account ids are
  never reused, a pending or deferred row is `dropped` at re-check (account gone), and rows age out at 13 months like
  the rest. A person's log still cascades from `users`.

### 2.4 Re-check before sending (adds to events.md §4.3)

| Event | `dropped` when |
|---|---|
| E5 / E6 | The account's current `since` (whole seconds) ≠ the row's `period` (episode ended or restarted), the account is hidden, missing or gone, the level is Off, or the person turned the event off |

A new episode has a new `since`, so it inserts a new row; a `dropped` row never needs reviving. Text is rebuilt at send
time from the current level.

### 2.5 Edits never send

- `edit` mode (§2.2) runs inside the PATCH, under the same lock: a newly past account starts silently, a no-longer-past
  one is cleared at once (no margin: the person just moved the line). Members get no alert from a settings change
  either (same spirit as E1: budget edits don't trigger).
- This is the one place missing data clears an episode: clearing the manual limit with no Plaid limit leaves the card
  with no level to measure, so its episode ends. In `sync` mode missing data leaves it (§2.1).
- A Plaid-reported limit that changes during a sync is a sync change and can alert.

### 2.6 Recipients and baselines

- Owner and every member, each by their own switch (`creditLimitEnabled`, `lowBalanceEnabled`). Unlike E2 a member
  gets these: the money is shared.
- **Baselines** write `silent` rows for every open episode (`since` not null), as E2's does: turning the event on, the
  first device registering, joining a family (events.md §3.4). Leaving or removal deletes the log as today.

### 2.7 Delivery

| Event | Android channel id · name · importance | iOS category · level · hidden-preview placeholder · summary |
|---|---|---|
| E5 | `credit_limit` · "Near credit limit" · DEFAULT | `CREDIT_LIMIT` · `.active` · `Card alert` · `%u card alerts` |
| E6 | `low_balance` · "Low balance" · DEFAULT | `LOW_BALANCE` · `.active` · `Balance alert` · `%u balance alerts` |

- One notification per account (a sync rarely starts two; batching would hide which account). No actions.
- `VISIBILITY_PRIVATE` with the public versions (§5). Quiet hours defer them (default on, 22:00–07:00).
- Payload data: `type` (`credit_limit` / `low_balance`) and `accountId` only; add both to the payload allowlist.

## 3. Screens and sheets

### 3.1 Account settings sheet (`AccountSettingsSheet`, owner): one new row

The level is a pick-one list, so it reuses the **Counts toward retirement** pattern: a `NavigationRow` with a trailing
value, whose list *replaces the sheet's content* (no stacked sheet); a tap saves and goes back. No Save, no Done.

```
BCU Visa Signature ••4417                                  (FeatureSheet title)
Credit card                                                (subtitle)
┌ QsListCard ─────────────────────────────────────────────┐
│ Count in Overview & budgets                     [ on ]  │ QsLabeledSwitch (existing)
│ Pending charges come in reversed                [off ]  │ QsLabeledSwitch (existing)
└─────────────────────────────────────────────────────────┘
[ Counts toward retirement card, when shown (existing) ]
Credit limit  [$ 5,000.00            ]                      QsTextField (existing)
Your bank reports $5,000.00. …  [Save limit] [Remove limit] HelperText, buttons (existing)
┌ QsListCard ─────────────────────────────────────────────┐
│ Near-limit alert                              90%   ›   │ NavigationRow(trailing = "90%", stackTrailing = true)
│ When this card passes 90% of its limit.                 │   subtitle
└─────────────────────────────────────────────────────────┘
                                               [ Done ]     footer (existing)
```

- Placed **under the credit limit**, since its meaning depends on it.
- **No effective limit**: the card is replaced by one `HelperText` line, `Add a credit limit to get a near-limit
  alert.` Typing and saving a limit brings the row in (the episode is recomputed silently, §2.5).
- **Checking / savings** (no limit block): the same card sits right after the switches card:

```
┌ QsListCard ─────────────────────────────────────────────┐
│ Low balance alert                              Off  ›   │ NavigationRow(trailing = "Off" | "Below $500")
│ Get an alert when this account runs low.                │   subtitle (on: "When a sync brings it below $500.")
└─────────────────────────────────────────────────────────┘
```

- Members don't get this sheet for these accounts (only a read-only 529 sheet), so nothing changes for them here.
- Hide balances doesn't mask levels: like the credit limit field, they're settings the person typed, not balances.

### 3.2 The level list (content swap, `FeatureSheet`)

```
‹  Near-limit alert                                         (title, back affordance as the time list)
   BCU Visa Signature ••4417                                (subtitle)
┌ only when the viewer's own switch is off ───────────────┐
│ Near credit limit alerts are off for you.  [ Turn on ]  │ HelperText + QsTextButton, above the options
└─────────────────────────────────────────────────────────┘
┌ QsListCard(selectableGroup) ────────────────────────────┐
│ Off                                                     │ OptionRow
│ 50% of the limit                                        │
│ 75% of the limit                                        │
│ 80% of the limit                                        │
│ 90% of the limit                                  ✓     │ OptionRow(selected)
│ 95% of the limit                                        │
└─────────────────────────────────────────────────────────┘
Everyone in the family with Near credit limit on gets it.   HelperText (help line)
Count in Overview doesn't change this; hidden accounts get no alerts.
```

- **Scrolling and 150%**: the list content scrolls inside the sheet (`verticalScroll`, as the account sheet). The
  "off for you" note sits **above the options**, not pinned, so it's the first thing read and seen, and it scrolls away
  with the list. At 1.5× the Low balance list (note + 7 options + help) is taller than the sheet; every row stays
  reachable by scrolling, nothing is clipped, and the selected row is scrolled into view when the list opens. At 1.5×
  the note's `Turn on` goes under its text.

- Low balance: `Off`, `Below $50`, `Below $100`, `Below $250`, `Below $500`, `Below $1,000`, `Below $2,500`
  (`BalanceAlertLevels.lowChoices` in shared). A level saved by another client that isn't a choice (web or API) shows
  as an extra checked row, `Below $300`.
- Tap → optimistic save through `ConnectionsRepository` (one key), back to the sheet with the new trailing value.
  **Turn on** PATCHes the person's own switch through `NotificationSettingsRepository` and asks for OS permission if
  never asked (settings.md §2.7), then the note goes away.
- No new component: `NavigationRow`, `OptionRow`, `QsListCard`, `HelperText`, `QsTextButton`, `FeatureSheet`. One new
  `NavigationRow` parameter, `stackTrailing` (§4, 150% font), used by both level rows.

### 3.3 Notifications sheet: two new switches

Added to the events card after **Bank needs re-auth** (the account-related events together):

```
│ Over budget                                    [ on ]  │
│ Bank needs re-auth                             [ on ]  │ owner only
│ Near credit limit                              [ on ]  │ new (creditLimit)
│ When a card passes the alert level in its settings.    │
│ Low balance                                    [ on ]  │ new (lowBalance)
│ When checking or savings drops below its alert level.  │
│ Upcoming charges                               [ on ]  │
│ Purchases to review                            [off ]  │
```

- `QsLabeledSwitch`, `NotificationSwitch.CreditLimit` / `.LowBalance`, same save, rollback, channel-off and
  permission behavior as the other four. Members see both.

## 4. States

| State | Behavior |
|---|---|
| Loading | The account sheet is already loaded (it opens from a loaded row). The picker's "off for you" note needs notification settings: it shows only once they've loaded; nothing waits on them |
| Save fails (level) | Trailing value rolls back; sheet snackbar `Couldn't save the alert` + `AppError.message` |
| Save fails (Turn on) | Note stays; snackbar `Couldn't turn on alerts` + `AppError.message` |
| Offline | Optimistic, then the same rollback as above |
| No limit (E5) | Helper line instead of the row (§3.1) |
| Account hidden while the sheet is open | Rows stay but nothing is evaluated (§2.1); the existing sheet handles `shown = false` |
| Tapped notification, account gone or hidden | Accounts, no scroll, snackbar `That account isn't in QualitySpend anymore.` |
| Destination load fails | Accounts' existing error state (`AppError.readMessage` + Try again) |
| Member | No level rows (no sheet); both switches in Notifications. Tapping a notification: Accounts scrolled to that account's row with focus on it, the same as the owner; no sheet opens (a member can't open this account's sheet) |
| 150% font | **Rule:** when `isLargeFontScale()`, the level row's trailing value (`90%`, `Below $2,500`) moves to its own line under the subtitle (caption, muted), with the chevron staying beside the title's first line; at 1× it's inline. `NavigationRow` gets one parameter for this, `stackTrailing: Boolean = false` (its existing `amount` already stacks this way, but it draws money text, and `90%` isn't money). iOS and web follow the same rule at AX1 / 200% zoom. The level list scrolls (§3.2); the note's `Turn on` moves under its text |

## 5. Copy (all in shared: `NotificationCopy`, `NotificationSettingsDisplay`, a new `BalanceAlertDisplay`)

**Account names in notifications** are spoken-safe (no "••"): `{institution} {kind} ending in {mask}`, kind =
`card` / `checking` / `savings` / `account`; no mask → the account's name. E.g. `BCU card ending in 4417`.

| Where | Text |
|---|---|
| E5 title / body | `BCU card ending in 4417 is near its limit` / `It passed 90% of its credit limit.` |
| E5 at or past 100% at send time | `BCU card ending in 4417 is at its limit` / `New charges may be declined.` |
| E5 public (lock screen) | `Card alert` / `A card is near its limit.` |
| E6 title / body | `BCU checking ending in 0000 is below $500` / `A sync brought it under the alert level you set.` (member: `… the alert level set for it.`) |
| E6 public | `Balance alert` / `An account is running low.` |
| Channels (desc.) | `Near credit limit`: `When a card passes the alert level set for it.` · `Low balance`: `When a checking or savings account drops below the level set for it.` |
| Notifications sheet | `Near credit limit` / `When a card passes the alert level in its settings.` · `Low balance` / `When checking or savings drops below its alert level.` · spoken: `Near credit limit alerts`, `Low balance alerts` |
| Account sheet rows | `Near-limit alert` · on: `When this card passes 90% of its limit.` · off: `Get an alert before this card reaches its limit.` · `Low balance alert` · on: `When a sync brings it below $500.` · off: `Get an alert when this account runs low.` · trailing `Off`, `90%`, `Below $500` |
| No limit | `Add a credit limit to get a near-limit alert.` |
| Lists | titles as the rows; options `Off`, `50% of the limit` …, `Below $50` …; help `Everyone in the family with Near credit limit on gets it.` / `… with Low balance on gets it.`; note `Near credit limit alerts are off for you.` / `Low balance alerts are off for you.` + `Turn on` |
| Errors | `Couldn't save the alert` · `Couldn't turn on alerts` · `That account isn't in QualitySpend anymore.` · API messages (§8) |
| Help line (lists) | `Count in Overview doesn't change this; hidden accounts get no alerts.` |

`NotificationCopy` gains `nearLimit(name, percent, atLimit)` and `lowBalance(name, levelCents, isOwner)`: inputs are
a level and a flag, never a balance, so the existing "no balance-typed inputs" test still holds.

## 6. Color and accessibility

- Only ground, surface, ink, muted, hairline, accent. **No warning color** on the rows or the list: a level is a
  setting, not an over-budget state. The notification icon is the usual accent mark.
- `NavigationRow` is one TalkBack stop: `Near-limit alert, 90%, When this card passes 90% of its limit. Double-tap to
  change.` (`onClickLabel = "Change"`). OptionRows are a `selectableGroup`, read `selected`. Back affordance:
  `Back to BCU Visa Signature ••4417 settings` (the screen-reader text uses "ending in 4417").
- After a tap-through, TalkBack/VoiceOver focus lands on the account row (`TalkBackFocus.kt`).
- Every row ≥ 48dp; contrast as the existing tokens (≥ 4.5:1 light and dark).

## 7. Platforms

- **Android**: §3, `AccountsRoute(fixConnectionId, accountId)` (new optional `accountId`, read once in the VM; scrolls the
  row into view and moves TalkBack focus to it; never opens a sheet, for owner or member). Two channels registered
  from `NotificationCopy.channelNames`.
- **iOS**: same sheet rows and list (`qsSheet` content swap as Counts toward), two categories, the same deep link.
  `.active`, no actions.
- **Web** (desktop and phone): the two rows in `AccountSettings` (`AccountSheets.tsx`) as a select-style list in the
  same sheet (owner only, as the credit limit), strings in `strings.ts` checked against the shared golden. No
  notification switches on web ([M2] 5).
- **Shared**: `BalanceAlertMath` (used share, spendable, past / re-armed, integer only; `AccountDisplay` calls it too), `BalanceAlertLevels` (choices, default 90),
  `BalanceAlertDisplay` (row/list strings and models), `NotificationCopy` additions, `NotificationSwitch` entries,
  `Account.creditAlertPercent` / `lowBalanceCents`, `NotificationSettings.creditLimitEnabled` / `lowBalanceEnabled`.

## 8. Data needs (none exist yet)

- **V34** `balance_alerts.sql`:
  - `accounts`: `credit_alert_percent smallint NULL CHECK (credit_alert_percent BETWEEN 50 AND 95 AND credit_alert_percent % 5 = 0)`,
    `low_balance_cents bigint NULL CHECK (low_balance_cents BETWEEN 1 AND 100000000)`, `credit_alert_since timestamptz`,
    `low_balance_since timestamptz`, `alerts_checked_at timestamptz` (null = not baselined yet, §2.2),
    `iso_currency_code text` (Plaid's `balances.iso_currency_code`, written by `upsertAccounts`; null = USD).
    Set `credit_alert_percent = 90` where `type = 'credit'` (a plain level default, no balance math); `upsertAccounts`
    inserts new credit accounts with 90. **No episode backfill in SQL**: the first `sync`-mode recompute per account is
    the silent baseline (§2.2).
  - `notification_log`: drop and re-add the `event` CHECK with `credit_limit` and `low_balance`. Key unchanged (§2.3).
  - `notification_settings`: `credit_limit_enabled boolean NOT NULL DEFAULT true`,
    `low_balance_enabled boolean NOT NULL DEFAULT true`.
- **API**: `PATCH /v1/accounts/{id}` gains two pairs in the existing `creditLimitCents` / `clearCreditLimit` shape:
  `creditAlertPercent` / `clearCreditAlert` and `lowBalanceCents` / `clearLowBalance`. Errors use the existing
  `{code, message, field}` body; every `message` comes from one source, shared `BalanceAlertLevels.errors` (the apps
  only show `AppError.message`):

| Case | Status · code · `field` | `message` |
|---|---|---|
| Value and its clear in one PATCH | 400 · `bad_request` · the value's field | `Send a level or clear it, not both.` |
| Percent outside 50–95 or not a step of 5 | 400 · `invalid` · `creditAlertPercent` | `Pick 50 to 95%, in steps of 5.` |
| Amount ≤ 0 or above $1,000,000 | 400 · `invalid` · `lowBalanceCents` | `Pick an amount from $0.01 to $1,000,000.` |
| `creditAlertPercent` on a non-credit account | 400 · `not_credit` · `creditAlertPercent` | `Only cards and credit lines have this alert.` |
| `lowBalanceCents` on a non-checking/savings account | 400 · `not_depository` · `lowBalanceCents` | `Only checking and savings have this alert.` |
| A member (the route is owner-only today) | 403 · `owner_only` | existing message |
| Another family's account, or no such account | 404 · `not_found` | existing message |

  The README API table row for `PATCH /v1/accounts/{id}` lists the new fields and these codes. Account DTOs
  (connections, Overview, PATCH) carry `creditAlertPercent` and `lowBalanceCents`. Settings GET/PATCH gain
  `creditLimitEnabled`, `lowBalanceEnabled` (turning one on runs its baseline). `ApiSpec`, `shared/CONTRACT.md`.
- **Events** `credit_limit`, `low_balance` in `NotificationService` constants; hook `balanceAlertsStarted`;
  `NotificationPeriods.episode(since)` (shared with `reauth`).

## 9. Tests and snapshots

- **Backend**: crossing sends once; exactly 89.99% doesn't cross 90 and exactly 90.00% does; re-sync and duplicate webhook send nothing; hysteresis (90 → 88 → 91: one alert;
  90 → 84 → 91: two); 24h flap → silent; manual limit wins; BCU `available = 0` with no limit; Plaid `available` vs
  `current`; missing balance/limit leaves the episode; hidden / missing / re-auth item skipped; `inOverview` off still
  alerts; level or limit edit → silent rows, no send; first link silent; quiet hours defer, then drop when the episode
  ended; member gets it, switch off doesn't; baselines (enable, first device, join); first sync after V34 (null
  `alerts_checked_at`) writes silent rows only; relinked item's new accounts silent; overpaid card and `available` above
  the limit re-arm; non-USD skipped; clearing the manual limit mid-episode clears it; deleted account's pending row
  dropped at re-check; **race:** a sync and a level PATCH on the same account run concurrently (two connections, the
  PATCH holding the lock first and then the sync, and the reverse), and in both orders the end state is one episode,
  at most one `pending` row, and no alert for a crossing the PATCH caused; PATCH errors per the §8 table.
- **Shared**: `BalanceAlertMath` vectors (also asserting `AccountDisplay` agrees); `NotificationCopy` golden for both
  events incl. at-limit, member wording, no-mask names; payload allowlist; `BalanceAlertDisplay` rows and lists.
- **Android Paparazzi** (light, dark, 150%): card sheet with the row (150%: value stacked); card with no limit; checking Off; checking
  Below $500; both lists; list with the "off for you" note (150%: scrolled to the end, and from the top); Notifications sheet owner and member with six switches.
- **iOS** twins of the same (light, dark, AX1). **Web**: Vitest for the rows and save/rollback; Playwright shots of the
  card and checking sheets, phone and desktop.

## 10. Open questions for Matt

**Decided (Matt, Dec 27 2026): all five recommendations accepted.** Q1's rule is written into events.md §7.

1. **Rule change: "alert levels may appear, balances never"** (replaces [M] "notifications never show balances").
   A level bounds the balance ("below $500" says it's under $500). *Recommend:* yes; lock screens show no name or
   amount. After a yes, the sentence goes into events.md §7 before shipping. Strict alternative if no:
   `BCU checking ending in 0000 is running low` / `It's under the alert level you set.`
2. **Credit alert on by default at 90% for every card?** *Recommend:* yes (each account's first look is a silent baseline, so shipping is quiet).
3. **Low balance levels: presets only, or a typed amount?** *Recommend:* presets ($50 to $2,500) for one-tap saves;
   add `Other amount…` later if a real number is missing.
4. **Low balance measured on the bank's available balance, or Free to spend (after set-asides)?** *Recommend:* the
   bank's (spendable): the alert is about overdrafts. Free to spend below $0 already shows in warning color in the app.
5. **Members hear both by default?** *Recommend:* yes, with their own switches; only the owner sets the levels.
