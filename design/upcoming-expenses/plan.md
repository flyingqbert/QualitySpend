# Upcoming expenses from recurring costs: design plan (rev 2)

Status: plan, not built. Android first; notes for iOS and web. Source: TODO.md › Features. Mockups:
`design/upcoming-expenses/mockups.html`. That file has frames A–N: the card, screen and sheet in light, plus the card
and one sheet in dark, the card, screen and sheet at 150%, and the empty, loading and error states. The other
light/dark/150% combinations are snapshot-time checks (§9).

Rev 2 answers round 1. Fixes are marked **[R1-n]**. The coordinator's settled decisions are marked **[D]**.

## 0. Decision summary

- **Placement: an Overview card "Upcoming", plus a pushed Upcoming screen. Budgets › Bills is unchanged in v1.**
  - Overview is the quick-review surface. "What's about to come out" is about *today*, not a month you browse.
  - **Bills stays the hand-kept sheet** (bill types, withholding, balance before, Left). Upcoming is derived and
    dated: it says when, and about how much. Bills says what a month cost and what's left. Merging them would either
    put guessed dates into a sheet kept by hand, or put withholding into an automatic list.
  - A few merchants are in both (AT&T is a bill type and a series). They answer different questions. An optional
    later link is Q2.
- **Card position:** after Top categories, before Saving. Order: Re-auth → Spent → Top categories → **Upcoming** →
  Saving → Retirement → account card. Retirement stays directly above the account card.
- **Only on the current month.** When Overview is on a past month, the card is hidden.
- **Horizon: 30 days** on the card, up to 4 rows with at most 1 Late. The screen shows everything: Late, Next 30
  days, Later, Date unknown.
- **Tap a row → series sheet** (1 tap): when it's next, the usual amount, the last charges, and "Not recurring".
- **Privacy mode:** nothing is masked. Hide balances covers bank balances and retirement only, by Matt's decision.
- **[D] The server owns every date and status rule.** For the client's `today` it returns, per series: status,
  section, date bounds and kind, an `onCard` marker, and the 30-day total. It drops series that are gone.
  - Shared only turns that into words, dates and TalkBack text.
  - Web reads the same response; nothing is ported.

## 1. Goal and flows

Matt, or a family member, sees what's about to be charged: merchant, about when, about how much. Both roles see the
family's data and both can say "Not recurring" (labels and review are shared by both roles).

| Flow | Steps | Taps |
|---|---|---|
| See the next 30 days | Open app (Overview, current month) → read the Upcoming card | 0 |
| See one series (when, how much, last charges) | Tap a card row → series sheet | 1 |
| See everything (later, late, date unknown) | Card **See all** → Upcoming screen | 1 |
| Open one past charge | Series sheet → tap a charge → Transaction detail | 2 |
| Hide a false positive | Row → **Not recurring** (Undo in snackbar; no confirm, because it can be undone) | 2 |
| Undo | Snackbar **Undo** | 1 |
| Bring back a hidden merchant later | See all → "Not recurring · 2" (expands) → **Bring back** | 3 |
| Add a merchant the detector missed | Open its purchase → Labels → Recurring (existing flow) | existing |

## 2. Rules (all on the server, in `UpcomingPlanner`; shared only formats)

### 2.1 Which charges, which series [R1-5, R1-6, D]

- **Planner input:** `OVERVIEW_TRANSACTIONS` for the data owner, `NOT excluded`, `amount_cents > 0`, pending
  included. This drops hidden accounts and accounts with "Count in Overview" off. Purchases paid from savings stay in,
  because a bill paid from a goal is still a bill.
  - `/charges` uses the same filter, named explicitly (§7). **[D] Q2 is resolved.**
- **The tagger stays on `VISIBLE_TRANSACTIONS`** [D].
  - Labels describe a transaction wherever it's shown, including in Transactions for a card that isn't counted on
    Overview.
  - So a series charged only to a not-in-Overview card is labeled Recurring but does **not** appear in Upcoming. That
    is the same as such a card not counting anywhere on Overview. The planner never sees those charges, so they can't
    produce dates or amounts.
  - A merchant charged on both kinds of card is planned from its Overview charges only. If those alone don't show a
    cadence, the series is "Date unknown".
- **Membership:** the series come from `RecurringDetector.series(...)` (§7, Phase 1), so detected and hand-taught
  merchants follow exactly the tagger's rules. Dates and amounts come from all of a series' charges. The Recurring
  label only decides **whether the series is listed**: it's listed when at least one of its charges in the planner
  input has the Recurring label, and the merchant isn't hidden.
- **Removing the Recurring label by hand** [R1-5]:
  - Once none of a merchant's charges carry the label, the series is no longer listed. This is **not** a dismissal:
    nothing is stored.
  - Charges the app labeled keep `recurring_tagged = true`, so the tagger won't re-label them. A *new* charge the
    detector finds will be labeled and the series returns.
  - To stop it for good, use **Not recurring**. The sheet's helper says so (§5).
  - Removing a hand label also un-teaches the merchant, as today.
- **Pending charges** [R1-6]:
  - Our sync folds a posted charge into its pending row: it inherits from the pending row, then the pending row is
    deleted. So one purchase is always one row and is never counted twice.
  - A pending charge **counts as this cycle's charge** for "charged this cycle".
  - It is **left out of spread and amount** (usual amount, varies, min/max). Its date is the authorization date and its
    amount may be reversed (TODO › Data checks). It joins those once it posts.
  - A series whose newest charge is pending reads "Charged Dec 11 · pending" on the sheet, and its next date is the
    following cycle.
- **Refunds** (`amount_cents ≤ 0`) are ignored, as the detector already does. A refund doesn't undo "charged this
  cycle": we can't tell a refund from a cancellation, and the series drops by itself if no charge comes next cycle.

### 2.2 Next date [R1-1]

Cadences come in two step types:

- **Calendar cadences** (Monthly, Quarterly, Yearly) are anchored on a **usual day**.
- **Day-step cadences** (Weekly, Biweekly, and the 28-day case below) are anchored on the last charge's cycle.

Rules:

- **Usual day of the month:**
  - It is the median day of the month of the series' last 6 posted charges. With an even count, take the upper
    middle one, as the detector's `median` does.
  - A charge on a month's last day counts as day 31, so "the last day of the month" stays the last day.
  - The usual day is recomputed on every read. One late charge doesn't move it; it moves only when most of the last 6
    move.
- **Month-end clamping:** each cycle's date is `min(usualDay, lengthOfMonth)`, always computed from the usual day,
  never from the previous clamped date. Jan 31 → Feb 28 (Feb 29 in a leap year) → Mar 31.
- **Yearly** uses the usual month (the newest charge's month) and the usual day.
  - Usual day Feb 29: Feb 28 in common years, Feb 29 in leap years.
- **Quarterly** uses the usual day, every 3 months from the cycle month of the last charge.
- **Cycle of a charge:** a charge belongs to the cycle whose predicted date is nearest to it, with ties going to the
  earlier cycle. Next date = the predicted date of the **following** cycle. Examples:
  - **Late charge:** usual day 3, charged Dec 6 → it's December's charge → next is **Jan 3**. It keeps the usual day,
    not Jan 6.
  - **Early charge:** usual day 1, charged Nov 29 → it's December's charge → next is **Jan 1**.
- **28-day vs calendar monthly** (both fall inside Monthly's 26..35 days):
  - If the last 6 posted charges' days of the month each sit within ±3 of the usual day (counting around the month
    end, so day 30 and day 1 are 2 apart), the series is **calendar monthly**.
  - Otherwise it is **day-step**: step = the median gap (for example 28), with next = last charge + step. The words
    are "Every 28 days".
  - In the API this is `cadence: "monthly"` with `stepDays: 28`. `stepDays` is null for calendar monthly.
- **Weekly / Biweekly:**
  - The usual weekday is the most common weekday of the last 6 posted charges; on a tie, the newest charge's weekday.
  - A charge's cycle is the usual-weekday date nearest to it.
  - Next = that date + 7 or 14 days.

### 2.3 Spread and how the date reads [R1-2]

- **Predicted date of a past charge:** the date the §2.2 rules give for its cycle.
  - Calendar cadences: the usual day in its cycle month.
  - Weekly / biweekly: the usual weekday in its cycle.
  - Day-step: the previous charge + step.
- **Deviation** = actual − predicted, in days (negative means early). These are computed over the last 6 posted
  charges, after the first one for day-step.
- **Bounds:** `earliest = expectedOn + min(deviation)` and `latest = expectedOn + max(deviation)`, with each side
  capped at 7 days. `expectedOn` is the next cycle's predicted date.
- **Date kind**, using spread = `latest − earliest`:

| | `single` | `range` | `around` |
|---|---|---|---|
| Monthly / Quarterly / Yearly / day-step | spread ≤ 1 **and** ≥ 3 posted charges | 2–4 | > 4, or fewer than 3 posted charges |
| Weekly / Biweekly | spread = 0 **and** ≥ 4 posted charges | 1–2 | > 2, or fewer than 4 posted charges |

  - So a yearly series with exactly 2 charges always reads "Around Mar 2". A single date needs a track record.
  - `single` shows `expectedOn`; `range` shows "Dec 16–19"; `around` shows "Around Dec 18".
- **Today inside the range** (`earliest ≤ today ≤ latest`): kind `by`, "By Dec 19". This avoids showing a date
  that has already passed.
- **Yearly needs two charges** a year apart (350–380 days): the detector's rule. One yearly charge labeled by hand
  is `unknown`.
- **Hand-labeled, no cadence:** `unknown` ("Date unknown"), never guessed.

### 2.4 Amount [D: Q1]

- **`RecurringDetector.usualAmount(series)`** is one function, used by both the planner and the tagger.
  - If the series' **last two posted charges** are within **max(1% of the newer, $0.50)** of each other, usual =
    the newer amount. That covers a price change: $15.49 → $17.99 → $17.99 reads $17.99.
  - Otherwise, usual = the median of the series' similar charges.
  - Series membership keeps the detector's existing near-amount window, `max(usual/4, $3)`. The tagger uses the
    new `usualAmount` as `usual` in that window, so after a price change new charges stay in the series.
- **Varies:** the max − min of the last 6 posted charges is more than max(10% of usual, $2). Varying amounts show in
  whole dollars as "about $84". Otherwise the amount is exact ("$15.49").

### 2.5 Status, sections, card, total [D]

- **`today`** is the client's local date, sent as `?today=YYYY-MM-DD`.
  - The server uses it if it parses and is within ±2 days of the server's UTC date. Otherwise it uses its own UTC
    date.
  - The response echoes the `today` it used.
- **Status and section**, decided on the server:

| Status | When | Section |
|---|---|---|
| `upcoming` | `today ≤ latest` | `next30` if `earliest ≤ today + 29`, else `later` |
| `late` | `today > latest` and no charge in that cycle | `late` |
| `unknown` | no cadence | `unknown` |
| gone (not sent) | `today > dropAfter` | none |

- **`dropAfter`** = `latest + min(gap, 45 days)`.
  - Weekly: Late for 7 days, then gone.
  - Monthly: about a month. Quarterly and yearly: 45 days.
  - A new charge brings a gone series back by itself.
- **`onCard`:** at most 1 `late` (the most recent `latest`), then `next30` by `expectedOn`, capped at 4 rows in
  total. Weekly series are one row each (their next charge).
- **Total:** the sum of every expected charge in `[today, today + 29]`.
  - A weekly series is counted each time it falls in the window, using its predicted dates.
  - Late and unknown series are not counted.
  - `totalApprox` is true when any counted amount varies or any counted date isn't `single`.

### 2.6 Stale lists on the client [D]

- The repository keeps the response's `today`. When the local date ≠ `list.today`, the list is **stale**. It is
  checked on:
  - app foreground (ON_START);
  - Overview and Upcoming resume;
  - a shared `LocalDateTicker` that emits at local midnight while the app is open.
- Stale → refetch at once.
- **Until a refetch succeeds, a stale list never shows relative words or totals:**
  - **Card:** the rows are hidden. It shows the error line `AppError.readMessage` + "Try again" (§4).
  - **Screen:** `InlineErrorBanner(readMessage, "Try again")` above the cached rows. Rows use absolute dates only
    ("Fri, Dec 11", never "Today"), there's no section total, and the sections are as the server sent them.
  - Shared formatting takes `fresh: Boolean` for this.

## 3. Screens and sheets

### 3.1 Overview › Upcoming card (`UpcomingCard`, in `OverviewCards.kt`) [R1-9]

```
QsListCard
├─ Header row (same pattern as SavingCard)
│   Text "Upcoming" (cardTitle, heading())         QsTextButton "See all"
│   Text "About $2,356 in the next 30 days" (small, muted, tabular)
├─ NavigationRow(amount)  Spotify                         $11.99  ›   ← Late first (at most 1)
│     subtitle "Late · expected Dec 3"
├─ QsDivider
├─ NavigationRow(amount)  Little Sprouts Daycare         $310.00  ›
│     subtitle "Tomorrow · Weekly"
├─ QsDivider
├─ NavigationRow(amount)  Netflix                         $15.49  ›
│     subtitle "Mon, Dec 14 · Monthly"
├─ QsDivider
└─ NavigationRow(amount)  Xcel Energy                  about $84  ›
      subtitle "Dec 16–19 · Monthly"
```
- The rows are exactly the items with `onCard`, in the server's order. "See all" always shows.
- Nothing due in 30 days (but series exist): the header plus one muted line, "Nothing due in the next 30 days."
- No series at all: the card is hidden (Q1).

### 3.2 Upcoming screen (`UpcomingRoute`, `feature/upcoming/`)

Pushed from "See all". The tab bar stays. Pull-to-refresh = Sync now (`SyncRefreshBox`), which is followed by a refetch.
```
QsTopBar "Upcoming"  (back)
SyncRefreshBox / LazyColumn
├─ SectionHeader "Late"
│  QsListCard: NavigationRow(amount)  Spotify · "Expected Dec 3 · Monthly"   $11.99 ›
├─ SectionHeader "Next 30 days · about $2,356"
│  QsListCard: rows by date ("Tomorrow · Weekly", "Mon, Dec 14 · Monthly", "Dec 16–19 · Monthly",
│             "Around Dec 22 · Monthly", "Sun, Jan 3 · Every 3 months")
├─ SectionHeader "Later"
│  QsListCard: "Around Mar 2 · Yearly" (Amazon Prime, $139.00)
├─ SectionHeader "Date unknown"
│  QsListCard: Costco Membership · "Last charged Feb 9 · labeled Recurring"   $65.00 ›
├─ ExpandableNavigationRow "Not recurring" trailing "2"   (only when any are hidden)
│     rows: NavigationRow(title merchant, trailing "Bring back", showChevron = false)
└─ InfoNote(icon = Tag) "Found from charges that repeat. Label a purchase Recurring to add its merchant."
```
Empty sections are left out.

### 3.3 Series sheet (`UpcomingSeriesSheet`, `FeatureSheet`)

Opened from a card row or a screen row. Tapping a charge goes to the detail screen, and the sheet closes.
```
FeatureSheet title "Xcel Energy"
QsCard  (summary, one TalkBack node; at 1.5× each label stacks over its value)
│  "Next charge"  "Dec 16–19"    "Usually"  "about $84"    "How often"  "Monthly"
│  HelperText "Between $71.40 and $97.12 over the last 6 charges."      (varies only)
│  Late:     InfoNote(Clock) "Expected Dec 3, no charge yet. It leaves this list if nothing comes by Jan 2."
│  Unknown:  InfoNote(Calendar) "Not enough charges yet to tell when it repeats."
│  Pending:  HelperText "Charged Dec 11 · pending"
SectionHeader "Recent charges"
QsListCard(TransactionRow × up to 6, newest first; onClick → TransactionDetailRoute)
QsListCard: NavigationRow(icon = Close, "Not recurring",
            subtitle "Stop showing it here and stop labeling new charges Recurring", showChevron = false,
            onClickLabel = "Mark not recurring")
```
- "Not recurring" is not `destructive`: it can be undone, so danger red is not allowed. It's an ink row.
- On tap: the sheet closes, the row collapses out (`AnimatedRows`), and a snackbar says "Xcel Energy won't show as
  upcoming." with **Undo**.

### 3.4 Components

- **Extend `NavigationRow` with `amount: String? = null`.** It renders with `MoneyText` (ink, tabular) before the
  chevron. At `isLargeFontScale()` the amount moves under the subtitle, left-aligned.
  - Why nothing existing fits: `trailing` is caption/muted, which is wrong for money. `TransactionRow` needs a
    `TransactionRowModel` and draws category chips. `BudgetProgressRow` draws a bar.
  - Add it to the catalog and to `DesignSystemSnapshotTest`. iOS gets the same parameter.
- Everything else already exists: `QsListCard`, `QsDivider`, `QsTextButton`, `SectionHeader`,
  `ExpandableNavigationRow`, `FeatureSheet`, `TransactionRow`, `InfoNote`, `HelperText`, `EmptyState`, `SkeletonList`,
  `SkeletonBlock`, `ErrorState`, `InlineErrorBanner`, `SyncRefreshBox`, `AnimatedRows`.
- Not used, on purpose: `PendingChip` (it means the *bank* has a charge pending, and Late is not that), and any
  warning style.

## 4. States [R1-10]

| State | Card | Screen | Sheet |
|---|---|---|---|
| Loading, nothing cached | Hidden until loaded, like Retirement; Overview's skeleton covers the first load | `SkeletonList(rows = 6)` | Summary from the list; "Recent charges" shows 3 `SkeletonBlock` rows |
| Load error, nothing cached | Header + `AppError.readMessage` + `QsTextButton` "Try again" | `ErrorState(readMessage)` with "Try again" | Summary shown; charges area: readMessage + "Try again" |
| Refresh error, cache from **today** (offline) | Cached rows, **no banner and no Try again on the card** (Overview's own `InlineErrorBanner` covers sync errors) | `InlineErrorBanner(readMessage)` with "Try again" above the cached list | Cached |
| Cache from an **earlier day**, refetch failing (§2.6) | Rows hidden; header + readMessage + "Try again" | Banner + cached rows with absolute dates, no totals | Absolute dates |
| Empty (no series) | Hidden | `EmptyState(icon = Calendar, "No recurring charges yet", body)` | n/a |
| Nothing in 30 days | "Nothing due in the next 30 days." | "Next 30 days" section left out | n/a |
| Not recurring / Bring back fails | n/a | Optimistic: the row returns (rollback); snackbar `AppError.message` | same |
| Past month on Overview | Hidden | n/a | n/a |
| Member vs owner | Same everywhere; both can hide and bring back | | |
| Hide balances on | No change | | |
| 150% font | Header stacks: title, total, then "See all" (SavingCard's pattern); the amount goes under the subtitle | Same rows; subtitles wrap ("Late · expected Dec 3 · Monthly" goes to 2 lines) | Labels stack over values |

Empty body: "Subscriptions and bills show up here after they've been charged a few times. To add one now, label a
purchase Recurring."

The repository reloads after a sync, a label change on a transaction, Run all rules, and a date change (§2.6).

## 5. Copy (Android `strings_upcoming.xml`; words shared with iOS come from shared `UpcomingDisplay`)

| Where | Text |
|---|---|
| Card title / screen title | Upcoming |
| Card button | See all |
| Card total | About $2,356 in the next 30 days / $1,612.49 in the next 30 days |
| Card empty | Nothing due in the next 30 days. |
| Sections | Late · Next 30 days · about $2,356 · Later · Date unknown · Not recurring |
| Date words | Today / Tomorrow / Mon, Dec 14 (within 6 days: weekday; otherwise "Dec 14"; another year: "Mar 2, 2028") / Dec 16–19 / Dec 30–Jan 2 / Around Dec 22 / By Dec 19 |
| Cadence | Weekly · Every 2 weeks · Every 28 days · Monthly · Every 3 months · Yearly |
| Row subtitle | "{date} · {cadence}" |
| Late subtitle | Card: "Late · expected Dec 3"; screen: "Expected Dec 3 · Monthly" (under the Late header) |
| Unknown subtitle | Last charged Feb 9 · labeled Recurring |
| Amount | $15.49 / about $84 |
| Sheet labels | Next charge · Usually · How often · Recent charges |
| Sheet values | "Date unknown"; "Late" |
| Sheet notes | Between $71.40 and $97.12 over the last 6 charges. / Expected Dec 3, no charge yet. It leaves this list if nothing comes by Jan 2. / Not enough charges yet to tell when it repeats. / Charged Dec 11 · pending |
| Hide row | Not recurring / Stop showing it here and stop labeling new charges Recurring |
| Snackbars | Xcel Energy won't show as upcoming. [Undo] · Xcel Energy is back in Upcoming. |
| Bring back | Bring back |
| Info note | Found from charges that repeat. Label a purchase Recurring to add its merchant. |
| Errors | `AppError.readMessage` (loads), `AppError.message` (Not recurring / Bring back) |
| Retry, everywhere | Try again |

## 6. Color and accessibility

- **Colors:**
  - ink: merchant, amount, sheet values;
  - muted: subtitles, totals, notes;
  - hairline: dividers;
  - accent: only the text buttons ("See all", "Bring back", "Undo", "Try again").
- **No warning for Late:** the word "Late" leads (no color at all). No success, danger or series colors. Dark uses the
  `QsColors` dark tokens: ink and muted on surface are already ≥ 4.5:1.
- **TalkBack:**
  - Each row is one node (`NavigationRow` merges) with onClickLabel "Show details". The spoken text is shared
    `accessibilityText`: dates spelled out, "about" kept.
  - Examples:
    - "Xcel Energy, about 84 dollars, expected between December 16 and 19, monthly"
    - "Spotify, late, expected December 3, $11.99, monthly"
    - "Costco Membership, $65.00, date unknown, last charged February 9"
  - "See all" says "See all upcoming charges". The sheet summary is one node.
  - Undo can be reached from the snackbar.
- **Touch targets:** rows ≥ 48dp (56dp with a subtitle); `QsTextButton` is 48dp.
- **Motion:** `AnimatedRows` collapses the row (respects `reduceMotion()`); the `tick()` haptic plays on Not recurring.

## 7. Data needs (none of this exists yet)

### Backend

- **Phase 1 refactor [R1-7]:**
  - `RecurringDetector.series(charges, markedByHand): List<Series>` with
    `Series(key, merchant, charges /*the series' charges, newest first*/, cadence: Cadence?, gapDays: Int?, taught: Boolean)`.
  - `recurringIds` becomes `series(...).flatMap { it.charges.map(Charge::id) }`.
  - `usualAmount(series)` (§2.4).
  - `Charge` gains `pending: Boolean`.
  - `PaycheckDetector` keeps `cadenceDays`.
  - The tagger and the planner both call `series`, so they can't drift.

**`GET /v1/upcoming?today=2026-12-11`**
- It is computed for the **data owner** (a family member reads the owner's data, as every user-owned route does), over
  `OVERVIEW_TRANSACTIONS`.
- Response:
```json
{ "today": "2026-12-11", "horizonDays": 30, "totalCents": 235649, "totalApprox": true,
  "items": [ {
    "id": "s_9f2c…", "merchant": "Xcel Energy",
    "status": "upcoming", "section": "next30", "onCard": true,
    "cadence": "monthly", "stepDays": null,
    "expectedOn": "2026-12-17", "earliest": "2026-12-16", "latest": "2026-12-19",
    "dateKind": "range",                 // single | range | around | by | unknown
    "dropAfter": "2027-01-18",
    "usualCents": 8400, "amountVaries": true, "minCents": 7140, "maxCents": 9712,
    "lastChargedOn": "2026-11-17", "lastCents": 9112, "lastPending": false,
    "source": "detected" } ],            // detected | labeled
  "dismissed": [ { "id": "s_…", "merchant": "Venmo" } ] }
```
- Items come in section order (late, next30, later, unknown), and by date within a section.

**`GET /v1/upcoming/{id}/charges?today=` [R1-3]**
- The server **recomputes the series list for the data owner** (same filter, `OVERVIEW_TRANSACTIONS`) and looks up
  `id` in it.
- It returns that series' newest 6 charges as `TransactionDto`s.
- An unknown id, an id from another owner, or a gone series → **404**.
- Hidden merchants are found too (the Bring back list doesn't open the sheet in v1, but the route behaves the same).

**`POST /v1/upcoming/{id}/dismiss` and `POST /v1/upcoming/{id}/restore` [D]**
- Both are idempotent and return `{ id, dismissed: Boolean }`.
- The id must match a current series or a stored dismissal of this owner; otherwise 404.
- Dismiss is a **hide flag only**: labels are untouched. The tagger skips hidden merchant keys for new charges.
- Restore deletes the flag. Charges that arrived while the merchant was hidden are labeled on the next tagger run (at
  the next sync, or right away: restore runs the tagger for that owner).
- **Races between family members:** last write wins. Undo is just restore, so an Undo after someone else has already
  restored is a no-op that returns 200. A second dismiss is also a no-op.
- Labeling a hidden merchant's charge Recurring by hand (in `PATCH /v1/transactions/{id}` and bulk add-label) removes
  its dismissal, because that teaches the merchant as today.

**Migration `V__recurring_dismissals` [R1-4]**
```sql
CREATE TABLE recurring_dismissals (
  owner_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,   -- the family's data owner, never the acting member
  merchant_key text NOT NULL,                                          -- RecurringDetector.merchantKey
  merchant     text NOT NULL,                                          -- display name (newest spelling when hidden)
  key_version  int  NOT NULL DEFAULT 1,
  dismissed_by uuid REFERENCES users(id) ON DELETE SET NULL,          -- who tapped it (audit only)
  created_at   timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (owner_id, merchant_key)
);
```
- **Series id** = `"s_" + base64url(sha256(owner_id + ":" + merchant_key))[0..16]`. It's opaque and never parsed.
- **If `merchantKey` normalization changes later:** bump `MERCHANT_KEY_VERSION`.
  - A startup step re-keys rows with an older `key_version` from their stored `merchant`, using the new function.
    If two rows collapse into one, the older `created_at` is kept.
  - Ids change with the key. A client holding an old id gets 404, refetches, and the series reappears with its new id.
  - Test: every stored row's `merchant_key == merchantKey(merchant)` at the current version.

### Shared

- `api/Dtos`: `UpcomingListDto`, `UpcomingItemDto`.
- `model/Upcoming.kt`: `UpcomingList(today, items, total, totalApprox, dismissed)` and
  `UpcomingCharge(id, merchant, status, section, onCard, cadence, stepDays?, expectedOn?, earliest?, latest?, dateKind,
  usual, amountVaries, min?, max?, lastChargedOn, last, lastPending, source)`.
  - Unknown wire values read as `unknown` / `later`.
- `display/UpcomingDisplay.kt` does **words only**, no rules:
  - `dateText(item, today, fresh)`, `cadenceText`, `amountText`, `subtitle(item, today, fresh, onCard)`,
    `totalText(list, fresh)` (null when stale), `accessibilityText`, `sheetModel`, title constants.
- `repo/UpcomingRepository`:
  - `list: StateFlow<Loadable<UpcomingList>>`, `isStale(localToday)`, `refresh()`, `charges(id)` (not cached),
    `dismiss(id)` / `restore(id)` (optimistic, with rollback).
  - It reloads on data changes and when `LocalDateTicker` emits.
- `FakeQualitySpendData.upcoming` holds the mockup's examples.
- Docs: a `CONTRACT.md` section and the README API rows.

## 8. Platforms

- **Android (first):**
  - `feature/upcoming/` (`UpcomingUiState`, `UpcomingViewModel`, `UpcomingScreen`, `UpcomingSheet`).
  - `UpcomingCard` in `OverviewCards.kt`; `OverviewViewModel` reads `UpcomingRepository` the way it reads Retirement,
    and hosts the sheet.
  - `UpcomingRoute` in `Routes.kt`.
- **iOS:** the same card; `UpcomingView` pushed in the Overview stack; the sheet uses
  `.presentationDetents([.medium, .large])`; its row gets the amount parameter. All words come from shared. The date
  check runs on `scenePhase == .active` and on `NSCalendarDayChanged`.
- **Web:**
  - It consumes the response as-is: no rule port, only a small word formatter (`upcomingWords.ts`) that mirrors shared
    `UpcomingDisplay`'s strings. Its tests use the same fixtures and expected strings.
  - Desktop: the card in Overview's column at the same position; `/upcoming` as a single column (max 720px); the series
    in a right-hand side panel.
  - Phone web: the sheet becomes a bottom dialog.
  - The date check runs on `visibilitychange` and on a midnight timer.

## 9. Tests and checks [R1-8]

**Backend, `UpcomingPlannerTest` (pure):**
- next date per cadence;
- clamping Jan 31 → Feb 28 → Mar 31, and a **leap day** (usual Feb 29 → Feb 28, 2027; Feb 29, 2028);
- the **28-day cadence** gives day-step "Every 28 days", while a calendar series with weekend slides stays calendar;
- a **late charge keeps the usual day** (Dec 6 → next Jan 3), and an early charge (Nov 29 → Jan 1);
- the usual day moves only when most of the last 6 move;
- spread → single / range / around / by, with separate weekly thresholds;
- **exactly 2 charges** (yearly → "around"; monthly → not a series);
- labeled with no cadence → unknown;
- price change → latest amount; varies → about;
- **pending as the last charge** (counts for the cycle, not for spread or amount);
- **a refund** (ignored; doesn't undo the cycle);
- **a Late weekly series** (late for 7 days, then gone); late → gone at `dropAfter`;
- `onCard` cap 4 with ≤ 1 late;
- a weekly series counted ×N in the total; `totalApprox`.

**Backend, `RecurringDetectorTest`:**
- **regression:** for the existing fixtures plus generated histories, `recurringIds` from the refactored `series` is
  identical to the old output;
- `usualAmount`.

**Backend, `UpcomingRoutesTest`:**
- `OVERVIEW_TRANSACTIONS` on `/upcoming` and `/charges`: a hidden account and an account with Count in Overview off
  are left out, and excluded rows are ignored;
- a family member gets the owner's list and can hide; another user gets 404 on charges, dismiss and restore;
- an unknown id → 404;
- **`today` validation** (bad format and ±3 days both fall back to the server date; the echo tells which);
- dismiss and restore are idempotent, and Undo after another member's restore is a no-op;
- the tagger skips a hidden merchant, and labels the charges it missed after restore;
- **a hidden merchant labeled again by hand comes back**;
- removing every Recurring label by hand drops the series without a dismissal;
- re-keying after a version bump.

**Shared:**
- `UpcomingDisplayTest`: every string in §5; Today / Tomorrow / weekday / year; ranges across a month; `fresh = false`
  gives no relative words and no total; spoken text.
- `UpcomingRepositoryTest`: optimistic dismiss and restore with rollback; stale on a date change → refetch.

**Android Paparazzi** (light, dark, font150 each):
- `UpcomingCardSnapshotTest`: default with a Late row; nothing in 30 days; load error; stale.
- `UpcomingScreenSnapshotTest`: full; empty; loading; error; offline banner.
- `UpcomingSheetSnapshotTest`: varies; late; date unknown; pending last.
- `DesignSystemSnapshotTest`: `NavigationRow` with an amount.
- Re-record `OverviewSnapshotTest`, and check that Retirement still sits on the account card.
- Then the emulator screenshot check.

**iOS snapshots:** the same groups (light, dark, accessibility XL).

**Web e2e goldens:**
- Overview (desktop and phone) with the card; `/upcoming` (desktop and phone); the series panel and sheet; empty;
  error.
- All run against **a fixed `today` (2026-12-11)**: a mocked API fixture plus a frozen browser clock, so the goldens
  never change with the date.

## 10. Phased build

1. **Backend:**
   - Refactor `RecurringDetector.series` + `usualAmount`, with the regression test first.
   - `UpcomingPlanner` + tests.
   - Migration; the tagger skips hidden merchants; the hand label clears a dismissal.
   - Routes + tests; README rows.
2. **Shared:** DTOs, model, `UpcomingDisplay` + tests, the repository + `LocalDateTicker` + tests, fakes,
   CONTRACT.md.
3. **Android:** `NavigationRow(amount)` + catalog; card; screen; sheet; hide and undo; snapshots; emulator check.
4. **iOS:** card, screen, sheet; snapshots; `ios/PLAN.md` status.
5. **Web:** card, page, panel and sheet; word formatter tests; goldens; `web/PLAN.md` status.

## 11. Open questions for Matt

These questions were settled by the coordinator in round 1: price changes use the latest amount (§2.4); the series
filter is `OVERVIEW_TRANSACTIONS` (§2.1); dismiss keeps labels (§7).

1. **Card when nothing is recurring.** I recommend hiding it: Overview stays short for new users, and the card
   appears by itself after a few charges. The alternative is an always-on card with the empty sentence.
2. **Link to Bills.** Show "Next: about Dec 22" on a Bills card whose label matches a series? I recommend not in v1.
   Revisit after a month of use.
3. **Late grace.** I recommend `min(gap, 45 days)` past the latest expected date. After that the series counts as
   cancelled and leaves the list.
