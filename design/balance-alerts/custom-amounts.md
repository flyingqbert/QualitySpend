# Balance alerts: custom amounts (amendment to plan.md rev 2; rev 2)

Status: design, not built. Amends `design/balance-alerts/plan.md` (rev 2, built and deployed: P1 f374898d, P2 2f249595,
P3 17a70047, P4 e0bdcc2b; V34 live). Everything not changed here stands: episodes and the one writer (§2.2), the log
key (§2.3), re-check (§2.4), edits never send (§2.5), recipients and baselines (§2.6), delivery (§2.7), the
Notifications sheet switches (§3.3), the tap-through (§7). Mockup: `design/balance-alerts/mockups.html` (replaced).
Next migration is **V35**. Rev 2 answers review round 1 (stored off vs never set, save ordering, roll-forward,
revision overlap, Android 323, rollback reads, one save model, closing with bad text, keyboard Done, Paused).

## 0. Decision summary (Matt, Dec 27 2026)

Both alerts drop the preset level list. Each account's settings sheet shows an on/off **switch**; when on, a **dollar
field** shows under it. **The Credit limit field drops its Save button too**: every field in the sheet saves the
same way (§3.3).

| | Fires when | Field holds | Default |
|---|---|---|---|
| E5 Near-limit (cards, HELOCs with a limit) | A sync brings the **credit left** (the "$412.00 available" the row already shows) **to or below** the amount | Dollars left before the limit | Cards **on**, amount **10% of the limit** rounded to $10 (§2.2); HELOCs off |
| E6 Low balance (checking, savings, money market, cash management) | A sync brings the spendable balance **below** the amount | Dollars | **Off** (unchanged); turning on pre-fills **$500** |

Low balance keeps its column (`low_balance_cents` already holds any cents); only its UI changes. Near-limit moves from
a percent to cents in new columns (§5.1).

## 1. Flows

"Done" in this table is the **keyboard's** Done key (Android IME action, iOS keyboard toolbar), not a button on the
screen; it counts as one tap. The sheet's own footer **Done** closes the sheet, which also saves (§3.3).

| Flow | Steps | Taps |
|---|---|---|
| Turn on a low balance alert at $500 | Accounts › checking row › **Low balance alert** switch (saves $500) | 2 |
| Turn it on at my own amount | … switch › tap the field › type `300` › keyboard Done (saves) | 4 + typing |
| Change a card's amount | Accounts › card row › tap the field › type › keyboard Done | 3 + typing |
| Same, closing instead of keyboard Done | … type › sheet footer **Done** (saves, closes) | 3 + typing |
| Change the credit limit | Accounts › card row › tap the field › type › keyboard Done (was: + Save limit) | 3 + typing |
| Turn an alert off | Row › switch | 2 |
| My own switch is off (note under the field) | **Turn on** | +1 |

Before: 3 taps for a preset, no custom amount. Now: 2 taps for the default, one more (plus typing) for any amount.

## 2. Rules (server; shared `BalanceAlertMath` / `BalanceAlertLevels`)

### 2.1 Math (integer cents)

- **E5**: `left = BalanceAlertMath.creditLeftCents(...)` (unchanged: manual limit wins, BCU's `available = 0` without a
  limit isn't reported). Needs an effective limit > 0 and `amount < limit`, else **not measured** (reading null: sync
  leaves the episode, edit ends it, as rev 2 §2.1/§2.5).
  - **Past**: `left ≤ amount`. **At limit** (send-time wording): `left ≤ 0`.
  - **Re-armed**: `left ≥ min(amount + max(amount / 10, $25), limit)`. $500 re-arms at $550, $100 at $125, $9 on a $10
    line at $10 (paid off). The cap means an episode can always end by paying the card off.
  - Overpaid card or `available` above the limit: `left > amount`, so not past (and above the re-arm line).
- **E6**: unchanged (`spendable < amount`; re-arm at `amount + max(amount / 10, $25)`).
- `BalanceAlertMath.Inputs.creditAlertPercent` becomes `creditAlertLeftCents`; `creditPast/creditRearmed/creditAtLimit`
  take `(left, amount[, limit])`. `creditUsedCents` stays (AccountDisplay uses it).

### 2.2 Stored states, defaults and the limit

Three E5 states, stored (not inferred from the limit):

| State | `credit_alert_left_cents` | `credit_alert_off` | Sheet |
|---|---|---|---|
| **On** | amount | false | switch on, field |
| **Off** (a person turned it off) | null | **true** | switch off |
| **Never set** (waiting for a limit) | null | false | no limit: helper line; with a limit it's filled before anyone sees it (below) |

- **Off is sticky.** Only the owner's switch (or a PATCH with an amount) clears `credit_alert_off`. No limit
  appearing, disappearing, flapping or being re-added turns an off card back on.
- `BalanceAlertLevels.defaultLeftCents(limit)` = 10% of the limit, rounded half up to the nearest $10, at least $10,
  always `< limit` (limits ≤ $10: 10% in cents, at least 1¢). $5,000 → $500; $7,350 → $740; $250 → $30; $12,000 → $1,200.
  `leftFromPercent(percent, limit)` = the same rounding of `(100 − percent)%` (V35, roll-forward, old clients).
- **The default fills only** (a) when `upsertAccounts` inserts a credit card that already has a limit, (b) in V35, and
  (c) in **`BalanceAlertEpisodes.reconcile`** (§2.3) for a *never-set* credit card that now has an effective limit > 0.
  (c) is the stored transition: never set (null, false) → on (amount, false), written once under the item's lock.
  Once a card is on or off it never goes back to never set, so (c) never touches it again. HELOCs are never filled
  (they start off: `credit_alert_off = true` at insert).
- **Limit lowered to or below the amount** (a sync or the owner): the amount is **kept**, the alert is **Paused**
  (not measured), and the sheet says so once (§3.3). No silent rewrite of a number someone typed.
- **Limit removed** (no effective limit): the amount is kept; the switch card gives way to the existing helper line
  `Add a credit limit to get a near-limit alert.` Adding a limit back shows the saved amount again (or Paused).

### 2.3 Reconcile and the first V35 look (new step in the one writer)

`BalanceAlertEpisodes.recompute` gains a first step, **`reconcile`**, run on the rows it already read under the item's
lock, in every mode (sync, edit, baseline), before deciding episodes:

1. **Never set + limit** → fill `leftFromPercent(credit_alert_percent, limit)` when the V34 column holds a percent (a
   card created or changed by the V34 revision during a rollback window keeps its level), else `defaultLeftCents(limit)`.
2. **Roll-forward**: a credit row with `left` null, `credit_alert_off` false and `credit_alert_percent` **null** was
   turned off by the V34 revision during a rollback → set `credit_alert_off = true`. (New code always writes the
   percent shadow, §5.1, so a null there only comes from a V34 clear.)
3. Also run once **at startup** per item (a one-off pass, each under its item's lock, edit mode, so silent), so the
   sheet is right before the next sync.

**First V35 look is silent, by a marker only new code writes:** V35 adds `credit_alert_checked_at timestamptz` (null).
An E5 episode that *starts* while it's null is `silent`; every recompute sets it. The V34 revision never reads or
writes it, so a V34 instance still serving during the Cloud Run rollout (or a rollback) can't make the first new-code
look loud by re-setting `alerts_checked_at`. V35 doesn't touch `alerts_checked_at`. **Open episodes stay open**: a
silent look never ends an episode; it ends only past the re-arm line, as before.

### 2.4 Ordering (server)

Every PATCH and sync for an account already runs under the item's lock (rev 2 §2.2), so the server applies saves in
arrival order and each sees the last committed state. A PATCH states intent for what it sends: `clearCreditAlert` →
off; `creditAlertLeftCents` → on with that amount. The client's queue (§3.4) decides the order they arrive in.

## 3. Account settings sheet (owner; `AccountSettingsSheet`)

The level list and its content swap go away. Everything is in the sheet, and **every field in it uses one save
model** (§3.3), the Credit limit field included (decided, Matt, Dec 27 2026).

### 3.1 Card (under the credit limit, as now)

```
Credit limit  [$ 5,000.00            ]                      QsTextField (existing), saves like the alert field
Your bank reports $5,000.00. …                [Remove limit] HelperText, QsTextButton (Save limit button removed)
┌ QsListCard ─────────────────────────────────────────────┐
│ Near-limit alert                                [ on ]  │ QsLabeledSwitch
│ When $500 or less of credit is left.                    │   description (saved value)
└─────────────────────────────────────────────────────────┘
Credit left at or below  [$ 500                 ]           QsTextField(prefix "$", numeric), only when on
Near credit limit alerts are off for you.  [Turn on]        HelperText + QsTextButton, only when my switch is off
Everyone in the family with Near credit limit on gets it.   HelperText
Count in Overview doesn't change this; hidden accounts get no alerts.
```

### 3.2 Checking / savings (right after the switches card, as now)

```
┌ QsListCard ─────────────────────────────────────────────┐
│ Low balance alert                               [ on ]  │ QsLabeledSwitch
│ When a sync brings it below $500.                       │
└─────────────────────────────────────────────────────────┘
Balance below  [$ 500                   ]                   QsTextField, only when on
(note, help lines as the card)
```

Off: just the switch card (`Get an alert when this account runs low.` / `Get an alert before this card reaches its
limit.`); no field, note or help lines.

### 3.3 Behavior

- **Switch** saves at once (optimistic). **On** sends the pre-fill: the amount this sheet last held (if it was turned
  off in this session), else the default (card: `defaultLeftCents(limit)`; checking: $500). The field shows it; **no
  auto-focus** (the keyboard would cover the help lines and the default is usually right). **Off** sends the clear.
- **One save model for every field in the sheet** (alert amount and Credit limit; the 529 "Added each month" pattern):
  a field saves on the keyboard's Done key, on focus loss, and when the sheet closes (footer Done, swipe, back,
  scrim), **only if** the text parses and differs from what's saved. No Save button. Clearing the Credit limit field
  and leaving it is the same as **Remove limit**. The keyboard's Done key is not a screen button; the only screen
  buttons are the footer Done (closes, which saves) and Remove limit.
  Keyboard: Android `KeyboardType.Decimal` + `ImeAction.Done`; iOS `.decimalPad` with the keyboard toolbar Done (as
  the 529 field); web `inputmode="decimal"`, Enter or blur.
- **Validation** (shared `BalanceAlertInput.parse(text, kind, limitCents)`, `Money.parse` rules: `$` and commas
  allowed, up to 2 decimals; cents kept, `300.50` saves 30,050¢):

| Input | Result on keyboard Done or blur (field error, nothing sent; the saved amount stays) |
|---|---|
| Empty, while on | `Enter an amount, or turn the alert off.` |
| Not a number / 3+ decimals | `Enter an amount like 500 or 500.50.` |
| ≤ $0 or > $1,000,000 | `Enter an amount from $0.01 to $1,000,000.` |
| Card: ≥ the effective limit | `Enter an amount less than the $5,000.00 limit.` |

  The Credit limit field keeps its existing validation and messages. Errors use `QsTextField(error)`: 2dp ink border
  + ink icon line, never warning or danger.
- **Invalid text when the sheet closes: the sheet closes and the text is dropped**, and Accounts shows a snackbar
  `Alert amount not saved.` (Credit limit: `Credit limit not saved.`), body the field's error. A swipe-down can't be
  refused cleanly on Android or iOS, so the sheet never blocks closing; the snackbar says what didn't happen.
- **Paused** (amount ≥ a lowered limit): **one message, in one place.** The switch stays on and its description is
  `Paused: the amount isn't less than the $3,000.00 limit.`; the field keeps a plain border and no error, so
  TalkBack reads the reason once (with the switch). Saving a smaller amount clears it.
- **Hide balances** doesn't mask the field or descriptions: amounts and limits are settings, not balances (as rev 2).
- **Members**: no sheet for these accounts (unchanged).

### 3.4 Save ordering (shared, one queue per account)

`ConnectionsRepository` keeps **one serialized save queue per account** for this sheet's writes (switch, alert
amount, credit limit). One PATCH in flight at a time; the next waits for it.

- Each queued save carries the **intent** at enqueue time. An amount save is dropped (not sent) if the alert is
  **off** in the current state or a later queued save: an amount never turns an alert back on after a clear. Only
  the switch turns it on.
- **Coalescing**: queued saves for the same field collapse to the newest; a save equal to the last confirmed value
  (keyboard Done then blur with the same text) is dropped, so it sends once.
- **Rollback** goes to the last **server-confirmed** state with the saves still queued re-applied on top, never
  to a stale snapshot. So a failed save can't undo a newer one, and a close-time save that lands after a failure
  is just the next queued save; it can't bring back a rolled-back value.
- **Closing during an in-flight save**: the queue outlives the sheet (it lives in the repository); the close-time save
  joins it; failures after close show the existing snackbar on Accounts.

## 4. States

| State | Behavior |
|---|---|
| Loading | Sheet opens from a loaded row; the off-for-you note waits on notification settings (unchanged) |
| Switch save fails / offline | Switch and field roll back (§3.4); snackbar `Couldn't save the alert. {AppError.message}` (existing) |
| Amount or limit save fails / offline | Field keeps the typed text with `AppError.message` as its error until edited (529 field precedent); description shows the saved amount. Keyboard Done again retries |
| Invalid text on close | Sheet closes; snackbar `Alert amount not saved.` / `Credit limit not saved.` (§3.3) |
| Turn on fails | Unchanged (`Couldn't turn on alerts. …`) |
| No limit | Helper line instead of the switch card (unchanged) |
| Paused | §3.3: switch description only |
| Server 400 (raced limit change) | Shown as the amount's field error (`AppError.message`) |
| 150% font | `QsLabeledSwitch` wraps its label and description, switch stays beside line 1 (existing). The fields are full width; labels wrap above them. The note's `Turn on` goes under its text (existing). The sheet already scrolls; a focused field scrolls into view above the keyboard (`bringIntoView`, as the 529 field). Nothing else stacks |

## 5. Data (V35, API)

### 5.1 V35 `balance_alert_amounts.sql` (add, don't drop: deploy/README)

```sql
ALTER TABLE accounts
    ADD COLUMN credit_alert_left_cents bigint CHECK (credit_alert_left_cents BETWEEN 1 AND 100000000),
    -- A person turned the near-limit alert off: sticky (§2.2). HELOCs start true.
    ADD COLUMN credit_alert_off boolean NOT NULL DEFAULT false,
    -- Written only by new code's recompute; null = this card's first V35 look, which starts episodes silently (§2.3).
    ADD COLUMN credit_alert_checked_at timestamptz;
-- Each card's percent → dollars left on its effective limit (BalanceAlertLevels.leftFromPercent; a backend test checks
-- this SQL against it). No limit: stays never set; reconcile fills it when a limit arrives.
UPDATE accounts SET credit_alert_left_cents = LEAST(
        GREATEST(ROUND(COALESCE(credit_limit_manual, credit_limit) * (100 - credit_alert_percent) / 100.0 / 1000) * 1000, 1000),
        COALESCE(credit_limit_manual, credit_limit) - 1)
  WHERE credit_alert_percent IS NOT NULL AND COALESCE(credit_limit_manual, credit_limit) > 0;
-- Off under V34 (a card or credit line with no percent) stays off; so do HELOCs never turned on.
UPDATE accounts SET credit_alert_off = true
  WHERE credit_alert_percent IS NULL AND type IN ('credit', 'loan');
```

- **Rollback-compatible:** `credit_alert_percent` and its CHECK stay. New code writes it **only as a rollback
  shadow** (90 when on or never set, null when off) and reads it **only** in reconcile (§2.3); DTOs never read it
  (§5.2). Rolled back, the V34 revision sees on cards at 90% and off cards off; amounts changed during the window
  aren't carried back (accepted), and V34's own changes are picked up by reconcile on the way forward.
- **V34 reading V35 data (rollback):** E6 values like 30,050¢ are already legal for V34: its CHECK, `lowAllowed` and
  DTOs take any cents from $0.01 to $1,000,000, and every V34 list (shared `lowBalanceList`, web `balanceAlerts.ts`,
  iOS via shared) shows an off-list level as an extra checked row (`Below $300.50`). A test pins that (§9); no guard
  needed.
- **V37 or later, a later release** (V36 went to device sign-outs) (after a week in production, old Android updated): drop `credit_alert_percent`, its shadow
  writes, reconcile's percent branches and the legacy PATCH field.

### 5.2 API

- `PATCH /v1/accounts/{id}`: new `creditAlertLeftCents` (turns on with that amount, clears `credit_alert_off`) with
  the existing `clearCreditAlert` (off, sets `credit_alert_off`); `lowBalanceCents` / `clearLowBalance` unchanged.
  The amount is checked against the effective limit **after** the same PATCH's limit change.
- Account DTOs gain `creditAlertLeftCents`.
- **Android 323 and earlier** (web ships with the API; iOS isn't out):
  - DTO `creditAlertPercent` is **derived, never stored**: `100 − ceil(left × 100 / limit)` clamped to 1–99 when on
    with a limit, else null. Old builds show it as their extra checked row (`87%`).
  - A PATCH with `creditAlertPercent` on a card that's **already on** is a **no-op** (200, nothing written: the custom
    amount wins). On a card that's off or never set, it turns on at `leftFromPercent(percent, limit)`. Both fields
    in one PATCH is a 400.

| Case | Status · code · `field` | `message` (shared `BalanceAlertLevels.Errors`) |
|---|---|---|
| Value and its clear | 400 · `bad_request` | `Send an amount or clear it, not both.` (renamed) |
| Percent and amount together | 400 · `bad_request` · `creditAlertLeftCents` | same |
| Amount out of range | 400 · `invalid` · the field | `Enter an amount from $0.01 to $1,000,000.` (was "Pick …") |
| Amount ≥ effective limit | 400 · `above_limit` · `creditAlertLeftCents` | `Enter an amount less than the $5,000.00 limit.` (`Errors.belowLimit(limit)`) |
| No effective limit | 400 · `no_limit` · `creditAlertLeftCents` | `Add a credit limit first.` |
| Not credit / not depository, member, not found | unchanged | unchanged |

README API row, `ApiSpec`, `shared/CONTRACT.md`, `web/src/api/schema.d.ts` updated.

## 6. Copy (shared `BalanceAlertDisplay`, `NotificationCopy`)

| Where | Text |
|---|---|
| Card switch | `Near-limit alert` · on `When $500 or less of credit is left.` · off `Get an alert before this card reaches its limit.` · paused `Paused: the amount isn't less than the $3,000.00 limit.` |
| Checking switch | `Low balance alert` · on `When a sync brings it below $500.` · off `Get an alert when this account runs low.` |
| Field labels | `Credit left at or below` · `Balance below` (placeholder: the default, e.g. `500`) |
| Help, note | unchanged (rev 2 §5) |
| Field errors | §3.3 table; save failure: `AppError.message` |
| Closed with bad text | `Alert amount not saved.` · `Credit limit not saved.` (body: the field error) |
| E5 notification | `BCU card ending in 4417 is near its limit` / `It has $500 or less of credit left.` At limit unchanged (`… is at its limit` / `New charges may be declined.`) |
| E6 notification, lock screen, channels, Notifications sheet | unchanged |

Rule [M] as amended in rev 2 holds: the amount is a level the owner set; the balance never appears.
`NotificationCopy.nearLimit(name, leftCents, atLimit)`: still a level and a flag, so the "no balance-typed inputs" test
holds. Amounts use `Money.formatShort()` (whole dollars drop `.00`; `$300.50` keeps cents).

## 7. Color and accessibility

- Same tokens as rev 2; no warning color anywhere (Paused and errors are words plus ink).
- Switch: one TalkBack stop, `Near-limit alert, When $500 or less of credit is left., on` (QsLabeledSwitch). Paused
  is read here, once.
- Field: label read with its value (`Credit left at or below, $500`), error as its state description (existing
  QsTextField). `Turn on` reads `Turn on Near credit limit alerts`.
- After the switch turns on, focus stays on the switch; the new field is announced politely (`Credit left at or
  below, $500`) so a TalkBack user knows it appeared.
- Targets ≥ 48dp (existing components); contrast as the tokens (≥ 4.5:1 light and dark).

## 8. Changes per layer

- **Shared**: `BalanceAlertLevels` (`defaultLeftCents`, `leftFromPercent`, `derivedPercent`, `LOW_DEFAULT_CENTS =
  50_000`, `REARM_MIN_CENTS = 2_500` for both, new `Errors`; choice lists go); `BalanceAlertMath` (§2.1);
  `BalanceAlertInput.parse`; `BalanceAlertDisplay`: `BalanceAlertSheetItem.Control(kind, title, description, on,
  fieldLabel, fieldText, placeholder, paused, offNote, help)` replaces `Row`; `Helper` stays; removes
  `BalanceAlertList`, `listKind`, `canPick`, `*ListFor`, `isNoChange`, `percentText`, `percentOption`;
  `prefillCents(account, remembered)`. `Account.creditAlertLeftCents`; `AccountSettingsForm` gains `alertText`,
  `alertError`, `rememberedAlertCents`; `limitChanged` / `savingLimit` (Save limit state) go. `ConnectionsRepository`:
  the per-account save queue (§3.4), `setBalanceAlert(kind, cents?)`, `saveCreditLimit` through the queue.
  `NotificationCopy.nearLimit`. Web golden (`BalanceAlertsGolden`) regenerated.
- **Backend**: V35; `upsertAccounts` (insert: amount or never set, HELOC off, percent shadow); `BalanceAlertEpisodes`
  `reconcile` + startup pass + `credit_alert_checked_at` silence (§2.3); `ConnectionService` PATCH (§5.2);
  `NotificationDispatcher` reads the new column; re-check's "level Off" means `credit_alert_left_cents IS NULL`.
- **Android**: `BalanceAlertSheets.kt` becomes the switch card + field (+ note, help); the list sheet, its scroll state
  and `OpenBalanceAlert`/`Pick*` actions go; new `SetBalanceAlert(on)`, `EditAlertAmount(text)`, `SaveAlertAmount`
  (keyboard Done, blur, close); Credit limit loses Save limit and saves the same way. `NavigationRow.stackTrailing`
  loses its only callers: remove it.
- **iOS**: same in the account `qsSheet` (labeled switch, TextField with toolbar Done, save on Done/blur/dismiss;
  Credit limit the same); drop the content-swap list and `stackTrailing`.
- **Web** (desktop and phone): `AccountSheets.tsx` switch + money input (the credit limit input's component), save on
  Enter/blur/close for both fields; `display/balanceAlerts.ts` ported again; drop the radio list and Save limit.
  Closing port of shared `saveClosingFields`: the limit is queued before the amount, so the amount is checked against
  the new limit (both queued before either is sent; each field reports its own failure).

## 9. Tests and snapshots

- **Shared**: `defaultLeftCents` / `leftFromPercent` / `derivedPercent` vectors ($5,000, $7,350, $250, $10, $1); past at
  `left == amount`, not at `amount + 1¢`; re-arm at $550 for $500, the cap at the limit; Paused when `amount ≥ limit`;
  `parse` table (§3.3) incl. `$1,250.50`, `0`, `-5`, `abc`, `1.234`; display items on/off/paused/no limit/note.
  **Save queue** (fake API with controllable latency and failures): rapid on/off/on sends in order and ends on; an
  amount queued behind an off is dropped and never turns it on; keyboard Done + blur with the same text sends once;
  a failure rolls back to confirmed + still-queued, never over a newer save; closing the sheet during an in-flight
  save still sends the close-time save after it, and a failure of the first doesn't undo it; credit limit and alert
  saves on one account stay ordered. **V34 compatibility**: V34's `lowBalanceList` with 30,050¢ shows `Below $300.50`
  checked (kept while V34 can be rolled back to). Copy golden (new E5 body).
- **Backend**: V35 conversion (90% of $5,000 → $500; 80% of $7,350 → $1,470; manual limit wins; no limit → never set;
  percent null → off; HELOC off) and SQL agrees with `leftFromPercent`. **Stored states:** off stays off through limit
  removed → re-added, Plaid limit null → value → null → value (flap), and a manual limit saved; a never-set card's first
  manual limit and first Plaid limit fill the default silently, once, and a later flap doesn't refill or change it; a
  BCU card (`available = 0`, no limit) stays never set, isn't evaluated and gets no default until a limit is typed.
  **Reconcile:** a V34-created card (percent 90, left null) gets `leftFromPercent`; a V34-cleared card becomes off; the
  startup pass does both. **Silence:** first sync after V35 sends nothing even when `alerts_checked_at` is set
  (simulated V34 overlap); an episode open before V35 stays open. Crossing `$500 left` sends once, $520 → $480 → $540 →
  $470: one alert (re-arm $550). **Ordering:** off then amount, and amount then off, applied in arrival order under the
  lock; rapid on/off/on ends on. **Android 323:** DTO percent derived from left/limit (null when off or no limit);
  percent PATCH on an on card is a 200 no-op; on an off or never-set card turns on at `leftFromPercent`; percent +
  amount 400. `above_limit`, `no_limit`, range 400s; limit + amount in one PATCH validated against the new limit; limit
  lowered under the amount → Paused, edit ends the episode, a sync doesn't alert; shadow written 90/null; the rev 2
  race test with the new columns.
- **Android Paparazzi** (light, dark, 150%): card on $500 (no Save limit button); card off; card Paused; card no limit;
  checking off; checking on with the off-for-you note; field error (empty, above limit). Old list snapshots deleted.
- **iOS** twins (light, dark, AX1); **web** Vitest (parse, save on blur/Enter/close, queue order, rollback) and
  Playwright shots of card and checking sheets, phone and desktop.

## 10. Open questions for Matt

Decided Dec 27 2026: the Credit limit field drops its Save button and saves like the alert field (§3.3).

**Decided (Matt, Dec 27 2026):** 1 yes ($500 pre-fill), 2 keep and pause, 4 yes (V36 drops `credit_alert_percent`).
**3 overridden:** nobody runs build 323, so **delete the percent logic everywhere**: no derived `creditAlertPercent` in
the DTO, no percent PATCH conversion or no-op, no old-client tests. The server stops reading and writing
`credit_alert_percent` in this release (V35 still converts its values; the column itself goes in V36). Where this file
says otherwise (§5.2 and its tests), this line wins.

1. **Low balance pre-fill $500?** *Recommend:* yes (a cushion against one big bill; it's only a starting value).
2. **A lowered limit at or under the amount: keep and pause, or reset to 10%?** *Recommend:* keep and pause, with the
   words in the sheet; never rewrite a typed number silently.
3. **Old Android (323) changing a card's percent is a no-op once a custom amount exists.** *Recommend:* accept; push the
   update to Play internal testing the same day.
4. **Drop `credit_alert_percent` in V36 a week after V35 ships?** *Recommend:* yes, with old Android builds updated first.
