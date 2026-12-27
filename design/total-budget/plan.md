# Total budget on Budgets: design plan (rev 2)

Mockups: `design/total-budget/mockups.html` (light, dark, 150%, over budget, nothing spent yet, a category without a budget, no budgets, Overview after).

Rev 2 (review council must-fix list): §3a pins what "left", "shown" and N mean, including rollover and $0 budgets; §7 states that
the model reuses `summary(today)` and lists the exact golden keys and cases; §9 is additive (T1 adds, T2–T4 move, T5 deletes),
and each phase updates `shared/CONTRACT.md`; the mockup bar is 10px, to match the 10dp in the plan.

## 1. Goal and flows

Matt's request: the month's total budget bar and its amounts leave Overview's Spent card and sit on Budgets › Spending,
directly beneath the colored spending bar, labeled clearly as all category budgets added up.

**Change (Dec 27, Matt):** the two cards are flipped: Total budget sits first, directly under the month switcher,
and the spending bar card follows it. Wherever this plan says the card is under or after the spending bar, read above it.

Why it reads better there: Budgets is where the per-category bars are, so the total sits right above the rows it
sums. Overview's Spent card goes back to one job (what went out this month: total, graph, review link).

| Flow | Before | After |
|---|---|---|
| "How are we doing against the month's budget?" | 0 taps (Overview) | 1 tap (Budgets tab), lands on Spending, which is the default view |
| Same for a past month | Overview month picker: 2 taps | Budgets › ‹: 2 taps (tab + ‹) |
| Find which category put us over | Overview → Budgets: 1 tap, then scan | 1 tap: total and the over rows are on one screen |

The one regression is the 0 → 1 tap check from Overview. It's the trade Matt asked for. Overview's Top categories rows
still show their own Over by text, so being over budget is still visible there (see Q1).

## 2. Screens

### 2a. Budgets › Spending (Android `feature/budgets/BudgetsScreen.kt`; iOS `Features/Budgets/BudgetsScreen.swift`; web `features/budgets/BudgetsScreen.tsx`)

```
[ Spending | Saving | Bills ]                      QsSegmentedControl (unchanged)
‹   November 2026   ›                              MonthSwitcher: subtitle is now just "2 days left" (current month)
    2 days left                                     and nothing for past months (was "$2,184.37 of $2,800 · 78% · 2 days left")
(InlineErrorBanner when stale)                     unchanged
┌ QsCard: TotalBudgetCard (new, ~25 lines) ───────┐ only when content.totalBudget != null (§3a)
│ Total budget                                    │ captionMedium, muted, heading()
│ ██████████████████████░░░░░░░                   │ BudgetProgressBar, height 10dp (same as Overview had)
│ $2,184.37 of $2,800 · 78%         $615.63 left  │ small: spent SemiBold ink + " of … · 78%" muted | left muted
│ Sum of all 7 category budgets                   │ caption, muted, wraps (no maxLines)
└─────────────────────────────────────────────────┘
┌ QsCard: SpendingBar ─────────────────────── (i) ┐ unchanged
│ $2,184.37  spent in November 2026               │
│ ███████████████▓▓▓▓▓▒▒▒▒░░░                     │
│ Tap a color to find its category                │
└─────────────────────────────────────────────────┘
┌ Uncategorized · $34.99            Review › ┐      unchanged (dashed QsCard)
[ category rows: BudgetProgressRow / track-only ]  unchanged
[ Manage categories › ]                            unchanged
```

Decisions:
- **Its own card, not inside the SpendingBar card.** The two measure different things: the colored bar is everything
  spent in categories, the total budget is only budgeted categories against their budgets. Two cards keep the two
  headline numbers from looking like they should match. The SpendingBar card is also hidden when nothing has been spent
  (the 1st of the month), and that is when "$0.00 of $2,800" matters most. The own card can show anyway.
- **Heading "Total budget"** plus the caption **"Sum of all 7 category budgets"**: the heading names it, and the caption says
  what it is, which is what Matt asked for. With one budget: "Only Groceries has a budget". Exact rules: §3a.
- When budgeted categories aren't the whole picture (a category without a budget has spending), the caption adds a
  second sentence: **"Spending in categories without a budget isn't counted."** This explains why $2,184.37 here can
  be less than the bar card's total. Uncategorized needs no note, because the card right below already says "Not in any budget".
- The amount row is the same content and styling as the Overview row it replaces (`spentText` + `ofText`, then
  `leftText` or `OverByText`), so there's nothing new to learn and no new strings for the money.
- It isn't tappable. It's a summary, and the rows below are the drill-down. Edit budgets stays top right.
- The amounts follow the selected month, past months included. A past month reads "$61.20 left" or "Over by $39.40", as Overview's month picker did.
- **Month switcher subtitle drops the money.** It repeated the card ("$2,184.37 of $2,800 · 78%"). It keeps days left,
  which answers "how much month is left" next to the month name. This also fixes Android/iOS showing "$0.00 of $0 · 0%"
  there when no budgets exist (web already hid it).

No new design-system component. `TotalBudgetCard` is a feature composable in `feature/budgets/` (beside
`SpendingBar.kt`) built from `QsCard`, `BudgetProgressBar`, `OverByText`, `MoneyText`/`Text`. It's the block cut out of
`SummaryCard` (`OverviewCards.kt:101-121`), so neither `BudgetProgressRow` (a category row with swatch/chevron/rollover)
nor a new component fits better.

### 2b. Overview Spent card (`feature/overview/OverviewCards.kt` `SummaryCard`; iOS `OverviewScreen.swift`; web `MonthSpentCard`)

```
┌ QsCard ─────────────────────────────────────────┐
│ Spent in November          2 days left    (gear)│
│ $2,219.36  total, incl. $34.99 uncategorized    │
│ [SpentGraph: accent line / bars]                │
│ ✓ 3 transactions need review                    │
└─────────────────────────────────────────────────┘
```
The bar and the "of / left" row are removed outright. The card's 12dp spacing closes the gap, so there's nothing to replace them.
Web's `MonthSpentCard` `budget` prop goes away. If nothing else passes it, remove the prop (Category month uses its own card, check at build time).

### 2c. Not shown
Saving view (goals aren't monthly budgets) and Bills view (Free to spend and bills have their own month math there, and
mixing a category-budget total into it would blur two different "left" numbers). Free to spend stays on Accounts/Bills, unchanged.

## 3. States

### 3a. Definitions (one rule set, in shared; every app reads the result)

- **Shown when** `BudgetMonth.hasBudgets` (`totalBudget.cents > 0`, `BudgetDisplay.kt:157`). Otherwise
  `BudgetsContent.totalBudget` is null and no app draws the card. All lines budgeted at $0 means `totalBudget` is 0, so the card is hidden
  (the rows still show "of $0"). Web's port also needs the server's figures (`spentInBudgetedCents`/`leftCents`/`percent`
  non-null, as web's `budgetSummary().hasBudgets` already does), because web never works them out (`no-money-math.test.ts`).
  The current server always sends them, so in practice the apps agree.
- **Total** = `totalBudget` = the server's `totalBudgetCents` = the sum of the lines' `budget` for the month
  (`BudgetService.kt:94`). It does **not** include rollover carry-in. That is what the caption says ("Sum of all N category
  budgets"), and it matches Edit budgets' typed total.
- **Spent** = `spentInBudgeted` (`spentInBudgetedCents`): spending in every line with `budget != null`, including lines budgeted at $0.
- **Left** = `summary(today).leftText` / `.over`, from `left = server?.left ?: (totalBudget − spent)` (`BudgetDisplay.kt:128`).
  The server's `leftCents` is the same formula (`withFigures`, `DerivedValuesMapping.kt:80`). So the left has no carry-in either.
- **Card left vs the rows below.** Each row's remainder is `budget + carryIn − spent` (`BudgetLine.remaining`,
  `Models.kt:278-280`, `BudgetService.kt:85`), and carry-in can be negative (overspending carries forward, `BudgetMath`).
  So **Σ row remainders = card left + Σ carryIn** over budgeted lines. They're equal only when nothing carries in.
  Example: Groceries carries in +$120 and Household carries in −$40, so the rows add up to $80 more than the card's "$615.63 left".
  This is on purpose: the card is this month's budgets, and the rows say what each category has to spend. See Q5.
- **N (the count in the caption)** = budgeted lines with `budget.cents > 0`. A $0 budget adds nothing to the sum, so it isn't
  counted in N. Its spending still counts in Spent and Left (it's in `spentInBudgeted`), and it doesn't trigger the suffix.
- **Caption:**
  - N ≥ 2: `"Sum of all $N category budgets"`.
  - N = 1: `"Only ${name} has a budget"`, where `name` is that one line's `categoryName` as stored.
  - N = 0 can't happen while the card is shown, because `totalBudget > 0` implies N ≥ 1.
- **Suffix:** `". Spending in categories without a budget isn't counted."` is appended when
  `lines.any { it.budget == null && it.spent.cents > 0 }`. Uncategorized isn't a line, so it never triggers the suffix.
  For example: "Only Groceries has a budget. Spending in categories without a budget isn't counted."
- **Names are plain text.** Shared builds the caption by string concatenation, never through a format string. Android sets it with
  `Text(String)`, not `stringResource` with args, so `%`, `$` and `&` in a name are safe. iOS uses `Text(verbatim:)`, so
  "*Fun*" isn't read as Markdown. React renders it as a text node. Long names wrap, with no ellipsis.

### 3b. Screen states

| State | Budgets › Spending |
|---|---|
| Loading | `SkeletonList(rows = 7)` as today (card included in the skeleton area; no separate placeholder) |
| Load error | full `ErrorState` with `AppError.readMessage`, as today |
| Stale (refresh failed) | `InlineErrorBanner` on top, card shows the cached month |
| No budgets set (or all $0) | card hidden. The existing empty state ("Edit budgets") covers it, and the month subtitle shows only days left |
| Budgets, nothing spent yet | SpendingBar card hidden (as today), Total budget card shows "$0.00 of $2,800 · 0%", "$2,800.00 left" |
| Over | bar fill warning `#A9480A`, right side `OverByText` (warning icon + "Over by $12.00"), never color alone |
| Rollover carry-in | card unchanged (no carry-in, §3a); rows show their own remainders with carry-in, as today |
| Budgets just edited | Edit budgets → back reloads; `BudgetProgressBar` already animates the fill (snapshots static) |
| Changing month | card updates with the month; hidden for a month with no budgets |
| Member vs owner | same for everyone in the family (budgets are shared); no role difference |
| 150% font | amount row stacks (`isLargeFontScale()` on Android; `ViewThatFits` on iOS as the Overview row did): "$2,184.37 of $2,800 · 78%" on one line, "$615.63 left" under it, left-aligned. Caption wraps |

No saves happen on this card, so there's no `.message` path and no optimistic rollback.

## 4. Copy

| Where | Text |
|---|---|
| Card heading | Total budget |
| Caption (N ≥ 2) | Sum of all 7 category budgets |
| Caption (N = 1) | Only Groceries has a budget |
| Caption suffix (no-budget category has spending) | `. Spending in categories without a budget isn't counted.` appended to either caption |
| Amount row | **$2,184.37** of $2,800 · 78%  /  $615.63 left  or  Over by $12.00 (existing `summary()` text) |
| Month subtitle | 2 days left / Last day / (none for past months) (existing `daysLeftText`) |
| Bar a11y label | Total budget, November 2026 |
| Bar a11y state | 78% of budget used, $615.63 left (existing `budgetBarState` wording) |
| Merged a11y text | $2,184.37 of $2,800, 78%, $615.63 left. Sum of all 7 category budgets. |

## 5. Color and accessibility

- Colors: bar track hairline, fill accent, and warning only when over (the CLAUDE.md rule). Text ink and muted. No series colors: this
  card must not look like part of the colored chart, which is another reason it's a separate card.
- Over is always the warning icon plus "Over by …" text as well as the fill color.
- TalkBack/VoiceOver: heading "Total budget" (`heading()` / `.isHeader`). The bar exposes `progressBarRangeInfo` with
  `barLabel`/`barState` (as today). The amount row and caption merge into one node with `accessibilityText`
  (Android `mergeDescendants`; iOS `.accessibilityElement(children: .combine)`; web a
  `<section aria-labelledby>` with `role="progressbar"` + `aria-valuenow`/`aria-valuetext`, as `MonthSpentCard` has now).
- No touch targets (not interactive). Contrast: the same tokens as Overview's row, so ≥ 4.5:1 in both themes is already met.

## 6. Platforms

- **Android:** new `TotalBudgetCard` in `SpendingBar.kt` (or its own file). Its strings come from `TotalBudgetModel`
  (`barLabel`, `barState`, `caption`, `accessibilityText`), so there's one source and the golden covers it. `R.string.overview_budget_bar` /
  `overview_budget_state` are deleted with the Overview block (T2), and only the heading "Total budget" is a new
  resource (`budgets_total_title`). `SummaryCard` loses lines 101-121.
- **iOS:** same card in `BudgetsScreen.swift` before `SpendingBarCard`, reading the same model. Remove the bar/`budgetLine`/`left`
  block from the Overview card (`OverviewScreen.swift:266-277`).
- **Web (desktop and phone):** replace the `<p className={styles.summary}>` line (`BudgetsScreen.tsx:203`) with the card above
  `SpendingBar`, in the left column on desktop (the table/detail split is unchanged). Drop `budget` from the Overview
  `MonthSpentCard` (`OverviewScreen.tsx:236-241`, and the `overviewBudgetBar*` imports on line 15-16). Web ports
  `totalBudget` into `web/src/display/budgets.ts` (§7). It builds on the existing `budgetSummary` (server figures only) and is checked against the golden.
- **shared:** see §7. All the copy and the counting come from shared, so the three apps can't drift apart.

## 7. Data

There are no new endpoints or fields. `GET /v1/budgets/{month}` already returns `totalBudgetCents`, `spentInBudgetedCents`,
`leftCents`, `percent`, `daysLeft`, and lines with `budget`, `carryIn`, `remaining`.

**Shared model (`display/BudgetsRows.kt`/`BudgetDisplay.kt`).** `TotalBudgetModel` reuses `summary(today)` and adds no new
client math. Every money and percent field is copied from `BudgetMonthSummary`. The only new logic is counting lines
for the caption, which isn't money math.
```
data class TotalBudgetModel(
    spentText,          // summary.spentText        "$2,184.37"
    ofText,             // summary.ofText           "of $2,800 · 78%"
    leftText,           // summary.leftText         "$615.63 left" | "Over by $12.00"
    over, progress, percent,   // summary.over / .progress / .percent
    caption,            // §3a: "Sum of all 7 category budgets" | "Only Groceries has a budget" (+ suffix)
    barLabel,           // "Total budget, November 2026"
    barState,           // "78% of budget used, $615.63 left"
    accessibilityText,  // "$2,184.37 of $2,800, 78%, $615.63 left. <caption>."
)
BudgetsContent.totalBudget: TotalBudgetModel?   // null when !hasBudgets
BudgetsContent.daysLeftText: String?           // summary.daysLeftText
```
`totalBudgetCaption(lines)` is a public top-level function so the golden and tests can call it directly.

**Golden (`WebGolden.kt` budgetsDisplay → `web/test/golden/budgets.json`).** Each `months[]` entry gains two keys:
- `"daysLeftText"`: string or null.
- `"totalBudget"`: null, or `{ "spentText", "ofText", "leftText", "over", "percent", "progress", "caption", "barLabel", "barState", "accessibilityText" }`.

The `months` cases (all built in the existing loop, so they also carry segments/lines):

| name | Shape | Covers |
|---|---|---|
| `november` | as sent | normal, 7 budgets, "$615.63 left" |
| `shapes` | existing (Gifts no budget with spending, pets $50, Travel no budget, $0 spent) | suffix; Travel alone doesn't trigger it |
| `empty` | existing, nothing spent | "$0.00 of $2,800 · 0%", "$2,800.00 left" |
| `over` (new) | Dining out spent raised so total > budget | `over: true`, "Over by …" |
| `single` (new) | only Groceries budgeted, rest `budget = null`, no spending in them | "Only Groceries has a budget" |
| `singleSuffix` (new) | `single` + a no-budget line with spending, name "Kids & \"school\" 100%" | name passed through verbatim, plus the suffix |
| `zeroBudget` (new) | November + "Coffee" budget $0 with $12 spent | N stays 7, spent includes $12, no suffix |
| `allZero` (new) | every budget $0 | `totalBudget: null` |
| `rollover` (new) | Groceries carryIn +$120, Household −$40 | card `leftText` = "$615.63 left", unchanged; rows' remainders include carry-in |
| `noBudgets` (new) | every `budget = null` | `totalBudget: null`, `daysLeftText` still set |
| `pastMonth` (new) | November with today = 2026-12-01 | `daysLeftText: null`, card set |

`web/test/golden-budgets.test.ts` gets, inside the `describe.each(golden.months)`, `it("total budget card", () =>
expect(totalBudget(m.budget)).toEqual(m.totalBudget))` and `it("days left", …)`. So the count, the $0 rule, the suffix,
the one-name caption and the a11y strings are all checked against shared. Web ports the rules 1:1 and never decides them
on its own. `summaryLine` stays in the golden until T5.

**Shared tests (`BudgetsRowsTest`/`DisplayTest`):**
- Rollover: card `leftText` equals `summary(today).leftText`, and Σ `remaining` of the budgeted lines − card left = Σ `carryIn` (+$80 in the example).
- $0 budget: N excludes it, spent includes it, no suffix.
- All $0 and no budgets: `totalBudget == null`.
- One budget: caption with the name, the same with the suffix, and a name with `%`, `$`, `&`, quotes and 60+ characters passed through unchanged.
- Suffix on (no-budget line with spending) and off (no-budget line at $0, and Uncategorized only).
- `daysLeftText` for the current month, the last day, and a past month (null).

## 8. Snapshots and tests

- Android `BudgetsSnapshotTest`: re-record `budgets` (light/dark/150). Add `budgetsOver` (total over),
  `budgetsNothingSpent` (no bar, card at $0), `budgetsNoBudgets` (card hidden, subtitle days-left only) and
  `budgetsOneBudgetLongName` (caption wraps at 150%), all in light/dark/150.
- Android `OverviewSnapshotTest`: re-record every Overview image (Spent card is shorter). `mixedBudgets` and `noBudgets`
  now look alike at the card, so keep them for the Top categories rows. Also re-record the Family, ConnectedBanks and BankLogos Overview images.
- iOS: matching `BudgetsSnapshotTests` and `OverviewSnapshotTests` cases. Web: `BudgetsScreen.test.tsx` (card, hidden
  without budgets, over text, the caption variants) and the Overview test no longer finds the bar. Check the Playwright screenshots if any cover these.

## 9. Build phases (additive; each phase leaves every app building and its goldens green)

1. **T1 shared (adds only):** `TotalBudgetModel`, `totalBudgetCaption`, `BudgetsContent.totalBudget` and
   `BudgetsContent.daysLeftText`, the §7 shared tests, and the new golden keys and cases in `budgets.json`. **Keeps**
   `BudgetsContent.summaryLine`, `BudgetMonthSummary.line`, `MonthSummaryModel.budget*`/`hasBudget`, and
   `OverviewDisplay.budgetBarLabel/State`, plus their golden keys (`summaryLine`, `overview.json` as is), so no caller breaks.
   Web's existing golden tests ignore the new keys until T4.
   *CONTRACT.md:* add `TotalBudgetModel` and the §3a rules (shown, total/left without carry-in, N > 0, caption, suffix, verbatim names),
   `BudgetsContent.daysLeftText`, and the new `budgets.json` keys. Mark `summaryLine` and the Overview budget fields "removed in T5".
2. **T2 Android (one commit):** add `TotalBudgetCard`, switch the subtitle to `daysLeftText`, remove the Overview block
   (`OverviewCards.kt:101-121`, the `SummaryCard` that `OverviewCards.kt:76` declares) and the two `overview_budget_*` strings, snapshots,
   then check on the emulator. *CONTRACT.md:* in the Overview (Android and iOS) entry, note that Android no longer reads the budget fields.
3. **T3 iOS (one commit):** the same. Remove the `OverviewScreen.swift:270` bar block, add the card, snapshots.
   *CONTRACT.md:* the same note for iOS.
4. **T4 web (one commit):** port `totalBudget`/`totalBudgetCaption` to `web/src/display/budgets.ts`, add the
   golden-budgets checks (§7), add the card, remove the Overview `budget` prop and the `overviewBudgetBar*` imports
   (`OverviewScreen.tsx:15-16,236-241`), and run the tests. Deploy web. *CONTRACT.md:* add the web port to the parity list.
5. **T5 shared cleanup (after T2–T4):** delete `MonthSummaryModel.budgetSpent/budgetOf/left/over/progress/percent/hasBudget`,
   `BudgetsContent.summaryLine`, `BudgetMonthSummary.line`, `OverviewDisplay.budgetBarLabel/budgetBarState` (and web's
   `budgetSummaryLine` and `overviewBudgetBarLabel/State`). Delete the `summaryLine` golden key and the Overview `summaries` budget keys,
   then re-record `overview.json` and `budgets.json`. *CONTRACT.md:* the Overview model without budget fields, and drop the
   `summary(today)` "…· 2 days left" line example. Update the `OverviewDisplay` KDoc string list.

Each platform moves the bar in a single commit, so no build ever shows it in both places or in neither.

## 10. Open questions for Matt

1. **Leave anything on Overview?** Recommend no. Top categories rows already flag Over by, and a second total line would
   bring back what you asked to move. (Option: a one-line "Over budget by $12.00 · Budgets ›" only when over.)
2. **Heading copy:** "Total budget" + "Sum of all 7 category budgets" (recommended) vs your "All budgets combined" as
   the heading with no caption. The recommended pair says both what it is and what's in it, so it explains itself.
3. **Month subtitle:** drop the money and keep days left (recommended), or keep it as is (repeats the card)?
4. **The "isn't counted" sentence** when a no-budget category has spending: keep it (recommended; it explains why the
   card's amount and the bar card's amount differ) or drop it for a shorter card?
5. **Rollover in the total:** the card's total and left are this month's budgets only, the server's `totalBudgetCents`/`leftCents`,
   as Overview showed them. Rows include carry-in, so with rollover the rows' "left" amounts don't add up to the card's.
   Recommend keeping it, because it's what "Sum of all N category budgets" literally says, it needs no server change, and it matches Edit budgets.
   The alternative is total = Σ (budget + carryIn), which needs new server figures and a caption like "…, plus $80 carried over".
