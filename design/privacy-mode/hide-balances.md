# Hide balances (privacy mode): design plan (rev 2)

Status: plan, not built. Android first; notes for iOS and web. Matt's fixed decisions: per-device local pref (no backend),
masks **only** bank account balances and retirement amounts (spending, budgets, bills, transactions and savings goals'
saved amounts stay visible), tap to peek for a few seconds.

Rev 2 answers council round 1 (items marked **[R1-n]**).

## 1. Goal and flows

Someone looking at Matt's phone can't read what's in the bank or in retirement.

**One peek rule [R1-1, R1-3]:** every peek group has exactly one peek control, the **Eye button**: a 48dp `QsIconButton`
at the group's trailing edge, right beside its headline amount. Masked tokens themselves are plain text and belong to
whatever their row already does. So a row that opens something keeps opening it from anywhere except the Eye.

| Flow | Steps | Taps |
|---|---|---|
| Turn on / off | Accounts tab → **Hide balances** switch (Settings card, first row) | 2 |
| Open Account settings from a masked account row | Tap the row anywhere except the Eye (unchanged) | 1 |
| Peek an account row | Tap its Eye | 1 |
| Overview Retirement card → Retirement | Tap the card anywhere except the Eye (unchanged) | 1 |
| Peek the Overview Retirement card | Tap its Eye | 1 |
| Peek on Retirement (chart, person card, Together, dock) | Tap that group's Eye | 1 |
| Peek the Account settings breakdown | Tap its Eye | 1 |
| Hide a peek early | Tap the same Eye (now EyeOff) | 1 |
| Update a retirement balance while hidden | Retirement → person card "Balance today" row → type → Save (unchanged; editor shows the real value, §4) | 3 + typing |

No confirmation, no snackbar: the switch applies at once.

## 2. What is masked

Rule: **every dollar amount that is a bank balance or derived from one, and every dollar amount on Retirement**.
Percentages, ages, dates, counts, names, bars and the chart's shape stay. Full surface audit in §10.

- **Account row** (`AccountBalanceRow`): balance, the detail line (available, "available of" limit, over limit by, free to
  spend) and "set aside" on that row (set aside + free to spend adds up to the balance; goals keep their saved amounts on
  Budgets › Saving and Overview › Saving). Kept: credit-used bar, type line, "Not in Overview", "No balance" /
  "Balance not reported yet". Over limit / free to spend below $0 keep warning icon + words, amount masked.
- **Account settings sheet**: the `SetAsideBreakdownCard` (one group). Credit limit field and its helper: editor rule (§4).
- **Overview `RetirementCard`**: combined balance and "$12,751/mo" ("after tax starting in 2041" stays). The account card
  (`SyncCard`) shows connection status only.
- **Retirement**: chart readout ("peaks at"), scrub readouts, value-axis labels (gridlines stay, §9), "Show as table" cells
  incl. the Together column (Year stays), chart TalkBack summary; person card Balance today, At withdrawals, legend amounts;
  Together card amounts; all four dock income values; settings sheet "Balance today" and salary in "Pay". Parts bars stay.
- **Empty states**: Retirement empty and Overview "Add a person" have nothing to mask.

## 3. Mask format and words [R1-4]

- Visual token: **`$••••`** (U+2022 ×4), never sized to the amount, no sign, no cents; per month `$••••/mo`. Same style,
  weight and color as the real amount (tabular). Value-axis labels: empty string instead of the token.
- Not color-only and not text-only: masked groups show **Eye**, peeked groups show **EyeOff** (icon + its label change).
- Spoken: every masked amount is the word **"hidden"** in the existing sentence; no spoken string contains "•". Examples:
  "BCU Visa Signature ••4417, credit card, balance hidden, available hidden" (the account mask "••4417" already exists and
  is TalkBack's today; unchanged); "Retirement savings today hidden, income hidden a month after tax, starting in 2041".
- Visible switch description is one plain sentence with no bullets (§6).

## 4. Peek, editors, switch

**Groups** (one Eye each, placement chosen so nothing grows where it matters):

| Group | Eye placement | Height change |
|---|---|---|
| Account row | Trailing, before the chevron; row is ≥ 72dp, so 48dp fits | none (text column loses 48dp width; title already ellipsizes) |
| Account settings breakdown | Trailing on the Balance line | ≤ 16dp on that line |
| Overview `RetirementCard` | Trailing on the balance line (`detailTitle`) | ~ 12dp |
| Chart card | Trailing on the readout line | ~ 28dp |
| Person card | Header row, left of the existing Settings button (header is already 48dp) | none |
| Together card | Trailing on the title row | ~ 24dp |
| Dock **[R1-2]** | Trailing end of the `TaxLine` row (prefix, tax link, `Spacer(weight)`, Eye). That row is already 48dp (the tax link is a 48dp `QsTextButton`), so the dock doesn't grow at 1× or 1.5×. It sits above the divider, away from the sliders' drag area and the 1.5× "Returns" row | none |

**Compose structure for rows that already open something [R1-1]** (account row, Overview card):
```
Row(Modifier.clickable(role = Button, onClick = openSettings)          // parent: whole row
          .clearAndSetSemantics { contentDescription = label; role = Button
                                  onClick(label = "Account settings") { … }
                                  customActions = [ "Show balance" | "Hide balance" ] }) {
    Box(Modifier.weight(1f)) { … masked text … }                      // plain text, no clickable
    PeekButton(visible = hidden, onClick = { onAction(TogglePeek(group)) })   // child QsIconButton 48dp
    Icon(ChevronRight)
}
```
The child's `clickable` consumes its own pointer events, so the parent doesn't fire for taps on the Eye; taps anywhere
else reach the parent. `clearAndSetSemantics` on the parent removes the child from the TalkBack tree, and TalkBack users
get the same toggle as the custom action. Overview card: same, with the custom action on the `QsCard` semantics (its inner
column is already `clearAndSetSemantics {}`). Groups with no parent action (chart, person card, Together, breakdown,
dock) expose the Eye as a normal button: "Show amounts" / "Hide amounts" (account row: "Show balance for {account}").

**Behavior** (constants in shared, §9 **[R1-10]**):
- Shows for `HiddenAmounts.PEEK_MILLIS` = 5 000 ms, scaled by `calculateRecommendedTimeoutMillis(PEEK_MILLIS,
  containsText = true)` (Android "Time to take action"). The composable computes the duration and sends it in the action.
- One group at a time per screen; tapping the shown group's Eye masks it now.
- On peek, the group's description becomes the real sentence and is announced once (polite live region). Masking again is
  silent. The dock's live region while masked announces slider values only.
- No count-up on peek; 150 ms crossfade, instant under `reduceMotion()`.

**Lifecycle [R1-7]:** peek state lives in the VM (`AmountPeekController`, `feature/common`), never in `SavedStateHandle`.
The Route observes its `NavBackStackEntry` lifecycle and sends `MaskAll` on `ON_STOP`. So: app to background → masked;
**rotation** → masked (config change passes `ON_STOP`); navigating forward (back stack entry goes to CREATED) → masked, and
coming back shows it masked; process death → masked. **Clock injection point:** the controller runs its timeout with
`delay()` in the VM's `viewModelScope`; tests construct the VM with a `TestScope` / `StandardTestDispatcher` (as the
existing VM tests do) and advance virtual time.

**Editors show real values.** Opening an editor is a deliberate reveal: retirement Balance sheet (prefilled, keypad up),
Pay editor and its live sum, credit limit field and helper, and the whole Add person wizard incl. its review.

**Switch placement:** Accounts › Settings card, first row (the card shows in every Accounts state).
```
┌ QsListCard ─────────────────────────────────────────┐
│ [EyeOff] Hide balances                        (○──) │  QsLabeledSwitch(icon = QsIcons.EyeOff)
│          Bank balances and retirement amounts stay  │
│          hidden on this device until you tap the eye│
├─────────────────────────────────────────────────────┤
│ [Rules]  Rules                                 3  › │  NavigationRow (unchanged)
└─────────────────────────────────────────────────────┘
```
Masked account row:
```
│ BCU Visa Signature ••4417        $••••   [Eye]  › │
│ ████████░░░░░░░░░░ (credit-used bar, kept)        │
│ Credit card     $•••• available of $••••          │
```

## 5. States and data flow [R1-5, R1-6]

- **No real strings while masked.** Each group's model is mapped with `AmountVisibility.Hidden` unless it's the peeking
  group; the real model for a group is mapped only when the VM's `peeking == group`. UiState never holds a hidden group's
  real text (previews, snapshots, logs and heap included). Android wraps it in `Hideable<T>(value: T, hidden: Boolean)` in
  `feature/common` (app only; `hidden` picks Eye vs EyeOff).
- **Pref not read yet** (`hideBalances: Boolean? = null`): the mapper treats null as hidden and maps masked models only;
  real strings are never computed. No flash on cold start.
- **Pref flips during a peek:** the controller clears `peeking` on any pref change (on → off shows everything; off → on
  masks everything, no lingering peek).
- Loading / error (`AppError.readMessage`) / empty: unchanged. Stale (`InlineErrorBanner` over cached data): cached data
  is masked like fresh data. The switch works in every Accounts state. The pref write is local; no rollback path.
- Family roles: none; per device.
- **150% font:** the token is shorter than any real amount; peeked = today's verified layouts. The Eye is a fixed 48dp
  sibling in rows that already stack via `isLargeFontScale()`; the dock row is unchanged in height (§4). Switch
  description wraps under its label.

## 6. Copy

| Where | Text |
|---|---|
| Switch label | Hide balances |
| Switch description (visible and spoken) | Bank balances and retirement amounts stay hidden on this device until you tap the eye. |
| Eye (masked) | Show balance for {account} · Show amounts |
| Eye (peeked) | Hide balance for {account} · Hide amounts |
| Spoken mask | hidden |
| Masked lines (shared) | $•••• available · $•••• available of $•••• · Over limit by $•••• · $•••• free to spend · More set aside than in the account · $•••• set aside |

## 7. Color and accessibility

No new colors: tokens use the amount's own color; Eye uses `muted` like the chevron; warning only for over limit / free to
spend below $0, with icon + words. Contrast as today in light and dark. Targets ≥ 48dp. Never color or text alone.

## 8. Design system

- **`QsIcons.Eye` / `QsIcons.EyeOff`** (new; none exists). Stroke style.
- **`QsLabeledSwitch(icon: ImageVector? = null)`** (extended) to line up with `NavigationRow` icons.
- **`PeekButton(hidden, label, onClick)`** (new, thin wrapper over `QsIconButton`: Eye/EyeOff + Show/Hide label). Catalog.
- Peek state is not a design-system concern (it lives in the VM, §4).

## 9. Shared and platforms [R1-8, R1-9, R1-10, R1-11]

- `shared/display/HiddenAmounts.kt` (new): `enum class AmountVisibility { Shown, Hidden }`; `HiddenAmounts.TEXT = "$••••"`,
  `PER_MONTH`, `SPOKEN = "hidden"`, `PEEK_MILLIS = 5_000L`; the peek rules (one group at a time, mask on background,
  mask on pref change) documented on the object and recorded in `shared/CONTRACT.md` › Display logic.
- `visibility: AmountVisibility = Shown` on: `Account.balanceDisplay`, `Account.setAsideBreakdown`, `overSetAsideText`,
  `RetirementDisplay.personCard`, `together`, `income`, `overview`, `chartReadout`, `chartScrubReadout`, `chartDescription`,
  `chartValueAxis`, `chartTable`, `payText`. Hidden: `chartValueAxis` returns the **same ticks** (same count and values, so
  gridlines don't move) with `label = ""`; scrub readouts, the table's Together column and "peaks at" use the same flag.
  Existing axis/display tests stay as they are (default `Shown`).
- App: `RetirementSheetState.settingsUi` formats `p.balance.format()` itself today; move it to a shared call with
  visibility so the rule has one home.
- App pref: `AppPreferences.hideBalances: Flow<Boolean?>` (null until read) + `setHideBalances`; constructor overload
  taking a `DataStore<Preferences>` for tests. Accounts, Overview and Retirement VMs combine it.
- iOS: `UserDefaults`; same shared functions and constants; VoiceOver custom action on merged rows.
- Web: `localStorage`. **SSR renders masked** (visibility unknown = Hidden) until hydration reads the pref; then real if
  off. Eye is a `<button>` (Enter/Space). `exportWebGolden` gains Hidden fixtures.

## 10. Surface audit [R1-9]

| Surface | Uses | Masked? |
|---|---|---|
| `AccountDisplay.balanceDisplay` (Accounts rows) | balance, available, limit, free, set aside | Yes |
| `SetAsideDisplay.setAsideBreakdown`, `overSetAsideText` (Account settings) | balance, pending, goals, free | Yes |
| `SetAsideDisplay.spendable` / `freeToSpend` / `setAsideIn` | numbers only, no text | n/a (feed the two above) |
| Goal sheets, `GoalPickerSheet` ("$1,700 saved", "covers $100 of $212.63"), Saving cards | goal saved amounts | No (Matt's scope) |
| `AccountsDisplay` summary / manage label, `connectionDetail`, Overview `SyncCard` | counts, sync times | Nothing to mask |
| `RetirementDisplay` personCard, together, income, overview, chart*, chartTable, payText | retirement amounts | Yes |
| `RetirementDisplay.paySummary`, `review` (wizard), wizard steps | typed inputs | No (editor rule) |
| `RetirementInput.kt` (parsing typed salary/balance) | input only | n/a |
| Retirement editors' prefill (Balance, Pay), credit limit field + helper | typed inputs | No (editor rule) |
| Overview Spent / Top categories / Budgets / Bills / Transactions / Split | spending | No (Matt's scope) |
| `ShareInvite` share text | invite code only | Nothing to mask |
| Notifications | none exist (push not started) | When built: no balances in notification text |

## 11. Tests [R1-12]

**Shared (`commonTest`, new `HiddenAmountsTest`):** for every function in §9 over fixtures (depository, credit with and
without limit, over limit, set aside, free below $0, no balance; one and two retirement people, past-stop edge): Hidden
output has no match for `\$\d` in any visible or spoken field and no "•" in spoken fields; `chartValueAxis(Hidden)` has
the same tick count and values as `Shown` with empty labels. The test keeps a list of the functions; CONTRACT says new
amount-bearing Account/Retirement display functions must take `AmountVisibility` and join that list.

**App unit:**
- `AmountPeekController`: one group at a time; same-group toggle hides; timeout (virtual time); `MaskAll`; pref change
  clears an active peek.
- Mappers: with pref `true` and `null`, no group except the peeking one holds `\$\d`; with `null`, the real mapping isn't
  called (counting fake); `false` → all real.
- TalkBack strings: every `contentDescription` / `accessibilityLabel` / custom-action / live-region string in the hidden
  Accounts, Overview and Retirement UiStates contains no "•" and no `\$\d`.
- Wizard: `AddRetirementPersonViewModel` with `hideBalances = true` still shows real review amounts.
- `AppPreferences.hideBalances`: default null before first read → false when unset; `setHideBalances(true)` persists
  across a new `AppPreferences` on the same file (`PreferenceDataStoreFactory` on a temp file).
- Nested tap and semantics on the real tree (Eye tap peeks and doesn't open settings; row tap opens settings; merged
  node has the custom action and no "•"): Compose UI test `AccountBalanceRowPeekTest`. Needs `ui-test-junit4` (from the
  pinned Compose BOM) + Robolectric, which the build doesn't have (see Q3).

**Paparazzi** (each in `_light`, `_dark`, `_font150`):
- `accounts_hidden` (fake data extended with an over-limit card and an account with set aside / free below $0),
  `accounts_hidden_peek` (one row peeked, EyeOff), `accounts_hidden_stale` (`InlineErrorBanner` over cached, masked),
  `account_settings_hidden`.
- `overview_retirement_hidden`.
- `retirement_two_people_hidden`, `retirement_table_hidden`, `retirement_settings_sheet_hidden`,
  `retirement_dock_hidden` (and `retirement_returns_expanded_hidden_font150` for the 1.5× dock with the Eye).
- `DesignSystemControlsSnapshotTest`: switch with icon, `PeekButton` both states.

## 12. Open questions for Matt

1. **Quick toggle outside Accounts** (Eye in Retirement's top bar)? *Recommend: not now.*
2. **Over limit / below $0 warnings while hidden**: keep (state, no amount)? *Recommend: keep.*
3. **Add Robolectric + `ui-test-junit4`** (test-only; no version upgrades) for the nested-tap/semantics test? *Recommend:
   yes; otherwise that test falls back to the string-level checks above and a manual TalkBack pass.*
4. **Editors show real values** (planned) vs an empty Balance field? *Recommend: real values.*
5. **Salary in Retirement › Pay row** masked? *Recommend: yes.*
