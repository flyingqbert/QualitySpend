# 529 projection: design plan (rev 2)

Status: plan, not built. Android + web first, iOS later from `shared`. Matt's fixed decisions (not reopened here):
inputs are annual growth % (slider), optional monthly contribution (default $0, until draws begin), draw start
(month/year) and years of draws (default 4); draws are even and take the balance to $0; saved per account on the server
and synced to every device and family member; owner edits, members see it read-only; only accounts whose
`Account.group == AccountGroup.Plans529` (subtype "529").

Settled by the coordinator in round 1: draws come out at the **start** of each draw year (annuity-due); **no Undo**
snackbar for draw start (tapping saves; changing it again is 2 taps).

Rev 2 answers round 1 must-fixes (marked **[R1-n]**).

Mockups: [`mockups.html`](mockups.html) (light, phone width): A saved plan, B before setup, C draw start picker,
D member view, E inputs at 150%.

## 1. Goal and flows

Matt opens a 529 account and sees, without leaving the sheet he already uses, how the balance grows until college and
what it pays out each year until it reaches $0. Kelly (member) sees the same chart and can't change it.

**Sheet, not a screen.** The projection lives inside the existing Account settings sheet for 529 accounts (a new
"Projection" section on top). A separate screen would add a tap to every look and a back step; the content is one chart
plus four inputs, which fits a scrolling sheet (the sheet already scrolls under a pinned footer). The draw start editor
opens inside the same sheet, the way Retirement's person settings swap to an editor and back (`RetirementSheetState`).

| Flow | Steps | Taps |
|---|---|---|
| See the projection (owner or member) | Accounts › tap the 529 row | 1 |
| First setup (not saved yet) | Tap row (example chart already drawn) → **Pick when draws start** → year stepper as needed → tap a month (saves the plan with defaults) | 3 (+ year taps) |
| Change growth | Drag the Growth slider; chart moves live; saves on release | 1 drag |
| Change years of draws | Tap − / + on the stepper (each tap saves) | 1 per year |
| Change draw start | Tap **Draws start** row → tap a month (saves, returns to the sheet) | 2 |
| Set a monthly contribution **[R1-1]** | Tap the field → type → keyboard Done, or tap anywhere else (blur) | 1 + typing |
| Read the numbers as a list | Tap **Table** under the chart | 1 |
| Peek with Hide balances on | Tap the chart card's Eye | 1 |

No Save or Done inside the projection: every control saves on its own. The sheet's existing footer **Done** stays (it is
the sheet's close, as today).

## 2. Screens and sheets

### 2.1 Accounts list (unchanged except tappability)
The 529 row is `AccountBalanceRow` in the "529 plans" group, as today. Change: for **members**, rows in the 529 group
become tappable (chevron shown, `onOpenAccount` non-null) and open the read-only sheet (§2.4). Members' other rows stay
non-tappable. No new row content.

### 2.2 Account settings sheet, 529 account, owner, plan saved (Android `AccountSettingsSheet`)
```
FeatureSheet  title "Kids 529 ••5521"   subtitle "529 plan"
│
├─ SectionLabel "Projection"                       (QsTheme.type.label, muted, heading())
├─ QsCard  ── Plan529ChartCard ───────────────────────────────────────────
│   Row: readout (caption, ink, tabular) ........................ [PeekButton]*
│        "Peaks at $84.2K in Aug 2031"   (scrub: "Aug 2033 · $45.1K")
│   BalanceAreaChart  (120dp; new DS component, §2.6)
│        accent line 2dp + accent-soft area; hollow dot "Today", filled dot "Draws start"; ends at $0
│   Row: KeyItem(hollow) "Today"  KeyItem(filled) "Draws start" ......... QsTextButton "Table"
│   [table when open: Year | Added | Drawn | End balance]
├─ QsCard  ── summary (one TalkBack stop) ─────────────────────────────────
│   bodyStrong  "$21,880 a year"                     (MoneyText, tabular)
│   body muted  "for 4 years, Aug 2031 – Jul 2035"
│   caption muted "Based on today's balance of $32,410"
├─ QsListCard ── inputs ───────────────────────────────────────────────────
│   NavigationRow  "Draws start"            value "Aug 2031"            → month editor (§2.3)
│   QsDivider
│   Row: label "Years of draws" ........ QsStepper( − "4" + )            1–10, each tap saves
│   QsDivider
│   QsSlider  label "Growth"  valueText "6%"   start "0%" end "12%"      step 0.5%, saves on release
│   QsDivider
│   QsTextField  label "Added each month"  prefix "$"  numeric  placeholder "0"   imeAction Done
│   HelperText "Until draws start. Leave empty if you don't add money."
│
├─ QsListCard  QsLabeledSwitch "Count in Overview & budgets"            (unchanged)
└─ footer: QsPrimaryButton "Done"                                         (unchanged)
```
`*` PeekButton only while Hide balances is on (§3). Order: the answer (chart + yearly draw) first, the knobs directly
under it so a slider drag is watched on the chart, the bookkeeping switch last. Non-529 accounts render as today.

**Contribution field saves [R1-1, R1-8]:** on keyboard Done and on focus loss (blur), when the text parses and differs
from the saved value. No Save button: nothing here needs the credit limit's exception (that field has a Remove action and
a bank-reported placeholder; this one doesn't). Closing the sheet blurs the field, so a valid typed value saves; an
invalid one is dropped and the field shows the saved value next time. The chart redraws on each valid keystroke (preview,
not saved) so the effect is visible while typing. Rules (shared `Plan529Input.parseContribution`, built on
`RetirementInput.parseAmount`):
- Accepted: $0.00 to $100,000.00, up to 2 decimals, commas allowed ("1,250.50").
- Empty or only spaces = $0 (saves $0 if the saved value wasn't $0).
- Not a number, more than 2 decimals, or negative → inline `error` "Enter an amount like 250 or 250.00."
- Over $100,000 → inline `error` "Enter an amount up to $100,000."
- While an error shows, nothing saves and the chart shows the saved value.

### 2.3 Draw start editor (inside the same sheet)
`MonthGridPicker` (year stepper over the 4 × 3 grid), title "Draws start", sheet back arrow returns to §2.2. Tap a month
= save + return (no Done, no Undo). Allowed range (`isEnabled`, from shared `Plan529Math.drawStartRange(today)`
**[R1-7]**): 120 months before this month through 480 months after (10 years back, 40 ahead). Past months are allowed so a
plan already paying out can be entered (§3). Opens on the saved year; before setup, on the example's year (§2.5) with the
example month outlined as a hint, not selected.

### 2.4 Member view (read-only)
```
FeatureSheet  title "Kids 529 ••5521"  subtitle "529 plan"
├─ SectionLabel "Projection"
├─ Plan529ChartCard      (same; scrub, Table and Eye work)
├─ summary card          (same)
├─ QsListCard  read-only value rows (label left, value right, no chevron, not clickable):
│     "Draws start" Aug 2031 · "Years of draws" 4 · "Growth" 6% a year · "Added each month" $250
└─ HelperText "Only Matt can change this plan."      (owner's name from Family; "Only the family owner…" if unknown)
footer: QsPrimaryButton "Done"
```
No switches (not even disabled ones: a member can never change "Show in QualitySpend" or "Count in Overview & budgets", §9.4), no credit limit. The set-aside breakdown still shows if goals sit on the account (read-only data). Value
rows reuse `NavigationRow` if it has a static (no `onClick`) mode; otherwise a plain label/value `Row` (check before
building; no new component for this).

### 2.5 Not saved yet (owner) [R1-2]
```
├─ SectionLabel "Projection"
├─ Plan529ChartCard   drawn from the defaults + example start; readout prefixed "Example: "
│     "Example: peaks at $61.0K in Aug 2036"
├─ summary card        "$16,640 a year" / "for 4 years, Aug 2036 – Jul 2040" / "Example with 6% growth"
├─ QsPrimaryButton "Pick when draws start" (Medium, full width)   → §2.3
├─ QsListCard  Count in Overview & budgets
```
The example uses growth 6%, $0/month, 4 years and an example start of **August, 10 years after this month's year**
(`Plan529Math.exampleDrawStart(today)`; open question 1). Growth, years and contribution controls are hidden until the
plan exists: the one input we can't guess is the date, so it is the one ask. Picking a month sends the **full plan with
defaults** (§7, **[R1-6]**) and the sheet switches to §2.2.
With **no balance** (`balance == null`) the example card shows the no-balance message instead of a chart (§3); the
button stays and setup works the same (the plan saves; the chart appears once a balance is reported).

### 2.6 Components
Existing: `FeatureSheet`, `QsCard`, `QsListCard`, `QsDivider`, `NavigationRow`, `QsStepper`, `QsSlider`
(+ `sliderSteps`), `MonthGridPicker`, `QsTextField`, `HelperText`, `QsPrimaryButton`, `QsTextButton`,
`PeekButton` / `AmountsPeekButton`, `MoneyText`, `QsLabeledSwitch`, `MarkerDot`, Retirement's table row style.

**New: `BalanceAreaChart` (ui/designsystem/components).** Retirement's `RetirementBalanceChart` is feature-private and
bound to `RetirementChartModel`. Extract its drawing (axes from shared ticks, area + top line, markers, drag-to-scrub
reporting an index, 11sp axis labels, `xTicksLarge` at 1.5×) into `BalanceAreaChart(series: List<BalanceSeries>,
markers, yTicks, xTicks, xTicksLarge, scrub, onScrub)` where each series carries its own fill/line colors.
**[R1-14]** The extraction is its **own first commit**, a pure refactor: Retirement calls it with person colors and
`RetirementSnapshotTest`, `RetirementHiddenSnapshotTest` and `OverviewSnapshotTest` must pass `verifyPaparazziDebug`
**byte-identical, with no re-record**; on web the same for `RetirementChart.tsx` → `ui/BalanceAreaChart` against the
existing `e2e/retirement.spec.ts` screenshots. 529 work starts only after that commit lands. The chart card itself is
feature code (`feature/accounts/Plan529Card.kt`).

## 3. States

| State | What shows |
|---|---|
| **Loading** | None of its own: the plan rides on the account in `/v1/connections` (§7), so the sheet opens with data. |
| **Not saved yet, owner** | §2.5 (example chart). |
| **Not saved yet, member** | Card: "No projection yet. Matt can set one up on this account." No chart, no button. |
| **No balance** (`balance == null`, "Balance not reported yet") | Inputs show and save normally; chart card replaced by body muted "The projection starts once the bank reports a balance." Summary hidden. A reported $0 is a real balance. A negative balance (shouldn't happen on a 529) projects from $0. |
| **$0 balance, $0 contribution** | Chart flat at $0; summary: "Nothing to draw yet. Add money each month to see a payout." |
| **Saving** | All controls optimistic, no spinners: the chart already shows the new value. |
| **Save failed / offline [R1-5]** | The repository rolls back to the **last confirmed** plan (unless a newer save is still pending, §7); snackbar `AppError.message`. The contribution field keeps the typed text and shows the same message as its `error` until edited. |
| **Field invalid** | §2.2 rules and copy. |
| **Refresh failed** | Accounts' existing `AppError.readMessage` banner; the sheet keeps the cached plan. |
| **Draw start in the past, draws still running** | Phase `Drawing`: projection starts from today's balance; remaining draws resized so it still ends at $0 (§7 math). Summary: "$24,600 a year for the 2 draws left, last in Aug 2027". Chart: no growth phase; "Draws start" dot omitted (off the left edge); key shows only "Today". |
| **Draws already ended** (no draw month ≥ this month) | Phase `Ended`: chart and summary replaced by one card: "The last draw was in Aug 2026." + "Pick a new start" (`QsTextButton`, owner only) → §2.3. Inputs still show. |
| **Draw start this month** | Phase `Drawing` with the first draw this month; no growth phase. |
| **Month rolls over while open** | Model rebuilds on the next state emission with the new `AppClock` month (§7); a plan can move Growing → Drawing → Ended. |
| **Hide balances on** | Masked (`$••••`, spoken "hidden"): readout, scrub readouts, y-axis labels (empty, gridlines stay), table Added / Drawn / End balance cells (Year stays), summary amount ("$•••• a year"), "Based on today's balance of $••••". Not masked: dates, years, growth %, chart shape, and the contribution field (an editor: always real, per `design/privacy-mode/hide-balances.md` §4). One peek group (`AccountsPeek.Projection(accountId)`): chart + summary share one Eye on the readout line. Members' read-only "Added each month" value is masked. |
| **Account hidden while sheet open** | As today; projection stays visible for that visit. |
| **Account no longer a 529** | Section disappears; saved row stays, unused. |
| **150% font** (`isLargeFontScale()`) | Readout wraps to 2 lines (Eye trailing, top-aligned). Chart uses `xTicksLarge`. Key + Table: FlowRow wraps, Table drops under the key. Summary lines wrap (no `maxLines`). "Years of draws" stacks: label above, stepper below. Slider drops its 0%/12% row (value text says it, as Retirement's dock). Draw start `NavigationRow` stacks value under label. Table: 4 columns, Year narrow; at 1.5× on 320dp the amounts use compact ("$21.9K"). |
| **Narrow phone (320dp)** | Chart fills width; y labels compact ("$80K") so the plot keeps ≥ 220dp. Stepper (48 + 56 + 48dp) fits beside a 2-line label at 1×; stacks at 1.5×. |

## 4. Copy

| Where | String |
|---|---|
| Section heading | Projection |
| Example readout prefix | Example: peaks at {$61.0K} in {Aug 2036} |
| Example summary basis | Example with {6%} growth |
| Setup button | Pick when draws start |
| Not saved (member) | No projection yet. {Owner} can set one up on this account. |
| Readout | Peaks at {$84.2K} in {Aug 2031} |
| Readout, no growth phase | {$45.1K} today |
| Scrub readout | {Aug 2033} · {$45.1K} |
| Key | Today · Draws start |
| Table toggle | Table / Hide table (TalkBack: "Show as table" / "Hide table") |
| Table headers | Year · Added · Drawn · End balance (empty cell "–") |
| Summary amount | {$21,880} a year |
| Summary detail | for {4} years, {Aug 2031} – {Jul 2035} (1: "for 1 year, Aug 2031 – Jul 2032") |
| Summary detail, running | for the {2} draws left, last in {Aug 2027} (1: "for the last draw, in Aug 2027") |
| Summary basis | Based on today's balance of {$32,410} |
| Nothing to draw | Nothing to draw yet. Add money each month to see a payout. |
| No balance | The projection starts once the bank reports a balance. |
| Ended | The last draw was in {Aug 2026}. |
| Ended action | Pick a new start |
| Row | Draws start |
| Stepper label | Years of draws |
| Slider | Growth · {6%} · range 0% / 12% |
| Field | Added each month |
| Field helper | Until draws start. Leave empty if you don't add money. |
| Field errors | Enter an amount like 250 or 250.00. · Enter an amount up to $100,000. |
| Member note | Only {Matt} can change this plan. |
| Member values | Growth: {6%} a year |
| Editor title | Draws start |
| Save error | `AppError.message` |

The last draw can differ from the others by a few cents (§7); the summary shows the even amount, the table the exact
per-year amounts.

## 5. Color and accessibility

- **Chart color: accent [R1-3].** One series: accent `#2153C4` for the 2dp line and markers, accent-soft `#E6ECFA`
  (dark theme's accent-soft token) for the area. This is outside today's chart-color allowlist, so the build **adds this
  to CLAUDE.md › Design rules**, as a new sentence right after the `chart colors (QsColors.series …)` sentence:
  > The 529 projection chart uses accent only: accent `#2153C4` for its line and markers, accent-soft `#E6ECFA` for its
  > area (one series; never `QsColors.series`).

  The same line goes into `android/ARCHITECTURE.md` › colors next to the person-colors rule. Gridlines hairline, axis
  labels muted. No warning color (a projection can't be "over"). Growth vs draw phase is told apart by the filled "Draws
  start" dot + key label + slope, never color alone.
- Contrast: accent on surface ≥ 4.5:1 in light and the dark accent token in dark (already verified for links); the area
  carries no text.
- **Chart text alternative** (one TalkBack stop, from shared): "Projected balance. {$32,410} today, grows to {$84,210}
  by {August 2031}, then pays {$21,880} a year for {4} years, reaching $0 in {August 2034}." Example: starts "Example
  projection." Hidden: amounts read "hidden". Scrub announces "{August 2033}, {$45,100}" politely. The table is the full
  answer.
- Summary card: one stop, "{$21,880} a year for 4 years, August 2031 to July 2035, based on today's balance of {$32,410}".
- Slider: `QsSlider` single stop, `accessibilityValue` "6% a year growth", note "of 12%"; volume keys step 0.5%.
- Stepper: "Fewer, Years of draws" / "More, Years of draws"; value "4 years" (live region). Ends disable and dim.
- Draw start row: "Draws start, August 2031, button". Month grid uses `MonthGridPicker`'s labels.
- Contribution field: label "Added each month, dollars"; its error is announced (existing `QsTextField` error semantics).
- Eye: "Show amounts" / "Hide amounts" (existing `peek_*` strings). Member value rows: merged stops, no button role.
- Targets ≥ 48dp: stepper buttons, Eye, Table, row, setup button already are.

## 6. Platforms

- **Android:** as above. Feature code in `feature/accounts/` (`Plan529Card.kt`, model building in
  `AccountsUiState.kt`, `AccountsAction`: `OpenDrawStart`, `PickDrawStart(month)`, `StepDrawYears(±1)`,
  `DragGrowth(bp)`, `ReleaseGrowth`, `EditContribution(text)`, `CommitContribution` (IME Done or blur),
  `TogglePlanTable`). The VM gates edits on `FamilyCapabilities.canEditAccountSettings` and lets members open 529 rows
  read-only. "Today" comes from the injected `AppClock` (§7).
- **Web:** same content in `AccountSettingsSheet` (right-side panel from 640px; bottom sheet on phone web). Chart:
  `ui/BalanceAreaChart` (extracted first, §2.6). Slider = the range control `RetirementDock` uses; draw start opens the
  month grid the retirement editors use; stepper = existing. Contribution saves on Enter and on blur. Desktop: hover
  scrubs; Left/Right on the focused chart moves the scrub. Members: 529 rows become buttons opening the read-only panel.
  "Today" = the browser's local month.
- **iOS (later):** SwiftUI over `Plan529Display` / `Plan529Math` (SKIE); nothing re-implemented.

## 7. Data and math

### 7.1 Math (shared `Plan529Math`, the single source; exact) [R1-4]
Months are `YearMonth.index` (year × 12 + month − 1). Inputs: balance `B` (cents, clamped ≥ 0; null = no projection),
`growthBp` g, monthly contribution `C` (cents), draw start index `S`, draw years `N`, today `T`.

- **Monthly rate:** `r = (1 + g / 10_000)^(1/12) − 1` (the effective annual rate is exactly g, so "6% a year" means 6%
  over 12 months). g = 0 → r = 0. Compounding is monthly.
- **Draw months:** `S + 12k` for k = 0 … N − 1. Last draw month `L = S + 12(N − 1)`.
- **Phase:** `Ended` if `T > L`; `Drawing` if `S ≤ T ≤ L`; `Growing` if `T < S`.
- **Month step** (for each month m from T on, values in Double cents):
  1. if m is a draw month: draw first (start of the month), balance −= draw;
  2. then growth: balance ×= (1 + r);
  3. then, if m < S: balance += C (contribution at the end of the month).
  So contributions are made in months T … S − 1 (`S − T` of them, this month included); there are none once draws
  begin. A Growing plan's balance at the start of month S is `P = B(1+r)^(S−T) + C·((1+r)^(S−T) − 1)/r`
  (`C·(S−T)` when r = 0), the **peak**.
- **Draw size (annuity-due, start of each year)** with annual rate `R = g / 10_000` and n draws left, first one due w
  months from now, balance B′ at that moment:
  `D = B′ · R / ((1 − (1 + R)^−n) · (1 + R))` (R = 0: `D = B′ / n`), rounded **half-up to the cent**.
  - Growing: n = N, B′ = P.
  - Drawing: the next draw month `M = S + 12·ceil((T − S) / 12)` (T itself when T is a draw month; this month's draw
    counts as not yet taken), n = (L − M)/12 + 1, B′ = B(1+r)^(M−T) (no contributions in this phase). So a partial first
    year (start in the past, mid-year) still ends at $0.
- **Rounding and the end:** the simulation carries Double cents. Every draw except the last is exactly D. The **last
  draw takes the whole balance at that moment, rounded half-up to the cent**, and the balance is then set to exactly 0
  (so it absorbs the drift; it differs from D by a few cents at most). Chart points after the last draw month: none (the
  series ends at the last draw month at $0).
- **Outputs:** `Plan529Projection(phase, peak: Money?, peakMonth?, yearlyDraw: Money?, drawsLeft, firstDrawMonth?,
  lastDrawMonth, lastDraw: Money?, points: List<(monthIndex, Money)>` (month T, then each month to L, every value
  rounded half-up to the cent), `years: List<(year, added, drawn, endBalance)>` for the table (calendar years T.year …
  L.year)`. Display downsamples nothing; 120dp at most ~ 600 points is fine.
- **Validation** `Plan529Math.problem(plan, today): Plan529Problem?` (field + message, §7.3), and
  `drawStartRange(today) = (T − 120) .. (T + 480)`, `exampleDrawStart(today) = August of (T.year + 10)`.
- **"Today" [R1-7]:** apps: the injected shared `AppClock` (`SystemAppClock`, device local zone) → `YearMonth` of
  `today()`, read each time the model is built. Web: the browser's local date. Server: `userToday(userId, clock)` (as
  `ConnectionService` already uses), only for range validation; it allows **one extra month each side**
  (`T − 121 .. T + 481`) so a device on the other side of a month boundary from the server isn't rejected.

**Golden vectors** (`web/test/golden/plan529.json`, exported by `Plan529Golden` in `WebGolden.kt`; each has its
Shown and Hidden display output) **[R1-4, R1-13]:**

| # | Phase | B | g | C/mo | today | start | N | What it pins |
|---|---|---|---|---|---|---|---|---|
| G1 | Growing | $32,410.00 | 600 | $250 | 2026-12 | 2031-08 | 4 | typical case, Shown + Hidden |
| G2 | Growing | $10,000.00 | 0 | $0 | 2026-12 | 2027-09 | 4 | R = 0, D = $2,500 exactly |
| G3 | Growing | $10,000.00 | 0 | $0 | 2026-12 | 2027-09 | 3 | D = $3,333.33, last draw $3,333.34 |
| G4 | Growing | $25,000.00 | 700 | $0 | 2026-12 | 2027-08 | 1 | single draw = whole balance |
| G5 | Drawing | $25,000.00 | 600 | $0 | 2026-12 | 2026-12 | 4 | start this month, first draw now |
| G6 | Drawing (past start, mid-year) | $30,000.00 | 600 | $250 | 2026-12 | 2025-09 | 4 | M = 2027-09, n = 3, partial year, contribution ignored |
| G7 | Drawing (past start, on a draw month) | $30,000.00 | 600 | $0 | 2026-09 | 2025-09 | 4 | n = 3, draw now |
| G8 | Drawing (last draw) | $8,000.00 | 600 | $0 | 2028-09 | 2025-09 | 4 | T = L, draw = whole balance |
| G9 | Ended | $1,200.00 | 600 | $0 | 2026-12 | 2020-09 | 4 | no chart, "last draw was in Sep 2023" |
| G10 | Growing | $0.00 | 600 | $0 | 2026-12 | 2031-08 | 4 | flat, "Nothing to draw yet" |
| G11 | Growing | $0.00 | 600 | $250 | 2026-12 | 2031-08 | 4 | contributions only |
| G12 | Growing | $1,000,000.00 | 1200 | $100,000 | 2026-12 | 2066-12 | 10 | max values stay under `MAX_CENTS`, no overflow |
| G13 | Growing (month boundary) | $32,410.00 | 600 | $250 | 2027-01 | 2031-08 | 4 | G1 a month later: one fewer contribution |
| G14 | none | null | 600 | $0 | 2026-12 | 2031-08 | 4 | no-balance display |
| G15 | Example | $32,410.00 | 600 | $0 | 2026-12 | example (2036-08) | 4 | example readout/summary words |
| G16 | problems | — | 650 / 1250 / … | −$1 / $100,000.01 | 2026-12 | 2016-11 / 2066-12 / 2066-13 | 0 / 11 | each `problem` message, range edges (2016-12 and 2066-12 valid) |

The final-draw rule (last draw takes the remainder, half-up cents, balance exactly $0) is **pinned in
`shared/CONTRACT.md`** › Accounts › 529 projection, together with the start-of-month order (draw, growth, contribution).

### 7.2 Repository and save races [R1-5, R1-6]
- `AccountsRepository.setPlan529(accountId, plan: Plan529?)` (null = clear). **Every save sends the full plan**
  (`plan529` object with all four fields), including first setup: `{growthBp: 600, monthlyContributionCents: 0,
  drawStartMonth: "<picked>", drawYears: 4}`. First setup with a null balance is allowed and identical.
- Optimistic: the account's `plan529` updates in the flow at once.
- **Serialized, latest-wins** per account: one save in flight at a time (a per-account `Mutex`); edits made while one is
  in flight replace the single queued save (only the newest is sent next). Each edit gets a generation number.
- The repository keeps the **last confirmed** plan (from the last successful response or load). On failure: if a newer
  generation is queued or in flight, do nothing (it will settle the state); otherwise roll back to the last confirmed
  plan and surface `AppError.message`. Same rule as `RetirementRepositoryImpl` ("only if nothing newer replaced it").
- A refresh that lands while a save is pending doesn't overwrite the optimistic plan (existing repository behavior).
- `FakeBackend`: a 529 account "Kids 529 ••5521" with a saved plan (balance $32,410, Aug 2031, 4 years, 6%, $250/mo)
  and a second, "Sam 529 ••7710", without; `setPlan529` for states; a failure switch for tests.

### 7.3 Backend [R1-9 … R1-12]
- **The backend depends on `:shared`** (`implementation(project(":shared"))` in `backend/build.gradle.kts`), so it
  validates with the same `Plan529Math.problem(plan, today)`; `shared` is the single source of the rules.
- **Migration `V18__plan_529.sql`:**
  ```
  account_529_plans(
    account_id                 uuid PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,
    growth_bp                  int      NOT NULL CHECK (growth_bp BETWEEN 0 AND 1200 AND growth_bp % 50 = 0),
    monthly_contribution_cents bigint   NOT NULL CHECK (monthly_contribution_cents BETWEEN 0 AND 10000000),
    draw_start_month           char(7)  NOT NULL CHECK (draw_start_month ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
    draw_years                 smallint NOT NULL CHECK (draw_years BETWEEN 1 AND 10),
    updated_at                 timestamptz NOT NULL DEFAULT now())
  ```
  The draw start **range** (relative to today) can't be a CHECK (time-dependent); it's service-level only. Upsert on
  write (`INSERT … ON CONFLICT (account_id) DO UPDATE`).
- **PATCH convention [R1-11]:** the existing `PATCH /v1/accounts/{id}` clears with a flag (`clearCreditLimit`, see
  `ConnectionService.updateAccount`), because the DTO can't tell an omitted field from `null`. So this follows it:
  `plan529` (full object) sets, omitted = unchanged, `clearPlan529: true` clears; both at once is 400. Apps don't clear
  in this design (kept for completeness and tests; account delete cascades).
- **Writes:** the route is already owner-only (403 `owner_only` for members) and `updateAccount` starts with
  `requireOwned(Owned.ACCOUNT, accountId, userId)` (404 for other people's accounts). Then: not a 529 (shared
  `Account.group` on the row's type/subtype) → 400.
- **Reads [R1-10]:** no new GET. The plan is a `LEFT JOIN account_529_plans` added to the same account select
  (`ACCOUNT_COLUMNS` in `Accounts.kt`) that `/v1/connections`, Overview's connections and the PATCH answer already use,
  so it inherits their ownership and family scoping (members read the owner's accounts there) and visibility unchanged.
  Account DTO gains `plan529: Plan529Dto?`. No server-side projection: nothing server-side shows these numbers and the
  device recomputes on every slider frame.
- **400 messages** (code `invalid`, with `field`, from `Plan529Math.problem` except the last two):
  | field | message |
  |---|---|
  | `growthBp` | Growth must be 0% to 12% in 0.5% steps. |
  | `monthlyContributionCents` | Monthly amount must be $0 to $100,000. |
  | `drawYears` | Years of draws must be 1 to 10. |
  | `drawStartMonth` (format) | Draw start must be a month like 2031-08. |
  | `drawStartMonth` (range) | Draw start must be within 10 years before and 40 years after this month. |
  | (code `not_529`) | Only 529 plans have a projection. |
  | `plan529` | Send a plan or clearPlan529, not both. |
- README API table: extend the `PATCH /v1/accounts/{id}` and `GET /v1/connections` rows.
- `shared/CONTRACT.md`: Accounts › 529 projection (DTO, PATCH semantics, owner-only write / member read, the math order
  and final-draw rule, `AppClock` month, golden file).

## 8. Tests and snapshots the build needs

Commit order: (1) `BalanceAreaChart` extraction, Android + web, snapshots byte-identical (§2.6); (2) shared math,
display, golden; (3) backend; (4) Android; (5) web.

- **Shared:** `Plan529MathTest` (every golden vector G1–G16; phase edges T = S − 1, S, L, L + 1; month boundary
  2026-12 → 2027-01 with a fake `AppClock`; last draw absorbs the remainder and the end is exactly 0; `problem` ranges and
  edges); `Plan529DisplayTest` (copy, singular forms, example, hidden variants, spoken strings); `Plan529InputTest`
  (empty = $0, commas, 2 decimals, 3 decimals, negative, letters, $100,000.00 vs $100,000.01); golden export test.
  Repository: two rapid saves where the first fails and the second succeeds (ends on the second, no rollback flash);
  the second fails after the first succeeded (rolls back to the first); both fail (rolls back to the original); each
  request carries the full plan.
- **Backend:** PATCH set / replace / clear, plan + clear together → 400, each range and format → 400 with the message,
  range check at a month boundary (fixed clock), non-529 → 400 `not_529`, member write → 403 `owner_only`, member
  `/v1/connections` read sees the owner's plan, another family's account → 404, DTO carries `plan529` (null when unset),
  CHECK constraints reject a direct bad insert, cascade on account delete.
- **Android unit:** VM: member opens a 529 row read-only and can't open other rows; slider saves on release only;
  contribution saves on IME Done and on blur, not on keystrokes, and not when invalid; first pick sends the full
  default plan; two rapid stepper taps with the first save failing end on the second value; rollback shows `.message`.
- **Paparazzi** (`AccountsPlan529SnapshotTest`, light / dark / font150 each): owner saved; owner not saved (example
  chart); owner not saved, no balance; member saved; member not saved; no balance; draws running (past start); draws
  ended; table open; contribution error; draw start editor. Add the 529 sheet to `AccountsHiddenSnapshotTest` (masked
  and peeked). Check the 320dp font150 PNGs for the stepper row and the table.
- **Web:** Vitest for `display/plan529.ts` against the golden; component tests (owner, example, member, hidden, Enter
  and blur save); Playwright screenshots of the panel (desktop) and phone sheet.

## 9. Decisions (Matt, 2026-12-06: all recommendations accepted)

1. **Example draw start before setup:** August, 10 years after this month's year, labeled "Example" everywhere until a
   month is picked.
2. **Default growth:** 6% (slider 0–12% in 0.5% steps).
3. **Draw shown per year** ("$21,880 a year"), matching how college is billed.
4. **Members open only 529 rows, read-only.** Explicitly: a non-owner can **never** change "Show in QualitySpend" or
   "Count in Overview & budgets" (or any plan input). The member sheet (§2.4) renders **no switches at all**, not
   disabled ones; the Manage Plaid accounts sheet stays owner-only as today; and the server keeps rejecting every member
   write to `PATCH /v1/accounts/{id}` (`shown`, `inOverview`, credit limit, `plan529`) with 403 `owner_only`. Tests: a
   member's 529 sheet snapshot has no switch; a backend test sends each of those fields as a member and gets 403 with
   nothing changed; the Android VM ignores toggle actions when `canEditAccountSettings` is false.
5. **Years of draws:** 1–10.
