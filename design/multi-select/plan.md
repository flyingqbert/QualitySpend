# Multi-select on Transactions

Select several transactions, then give them all one category or one label. Android first, then iOS. The web already has this (`web/src/features/transactions/BulkActions.tsx`); mobile uses the same server calls and the same words (`shared` `BulkDisplay`). Mockups: `mockups.html` (frame letters below). Status: built (S1–S3, Dec 30, 2026). Rev 3, passed the design council (SE 9.5 / UX 9.5 / Arch 9; must-fix items marked [M-n]).

**Decisions in short**
- Enter with **Select** in the top bar, or by long-pressing a row (which also ticks it). Frame A.
- While selecting: count in the top bar, a checkbox on every row, two buttons at the bottom: **Set category**, **Labels**. Frames B, F.
- One tap on a category or label applies it, ends selecting, and shows one message with **Undo**. Frames C, D, E.
- Set category also marks the purchases reviewed (§3.4), and never touches split purchases (§3.5).
- One small server change (§7.1). No migration.

---

## 1. Goal and flows

Tap counts start on the Transactions list. N = how many purchases.

| Flow | Today | New | N = 5 |
|---|---|---|---|
| Same category on N rows, All view | 3N (open, category, back) | **N + 2** (long-press the first, tap the rest, Set category, category) | 15 → 7 |
| Same category on N rows, Needs review | 2N + 1 (open, then category + Mark reviewed each) | **N + 2** | 11 → 7 |
| Same label on N rows | 3N (open, label, back) | **N + 2** (…, Labels, label) | 15 → 7 |
| Everything a search or filter matches | 3N | **4** (Select, Select all, Set category, category) | 15 → 4 |
| Undo a change to N rows | N separate undos or edits | **1** | |
| Leave without changing anything | | **1** (×, Back, or Cancel on iOS) | |

Starting with **Select** instead of a long press costs one more tap. For a single purchase, open it as today (3 taps either way).

**Category:** long-press Chipotle → tap Amazon, Caribou Coffee → Set category → Dining out → "Filed 3 as Dining out. 3 marked reviewed." with Undo.
**Label:** same start → Labels → Reimbursable → "Added Reimbursable to 3." with Undo.
**Search first:** search "costco" → Select → Select all 4 shown → Set category → Groceries.

---

## 2. Screens and sheets

### 2.1 Entry (frame A)

```
QsTopBar "Transactions"                          [Select]   QsTextButton in the actions slot
QsSearchField · FilterChips · list · FilterTotalBar · tab bar   unchanged
```

- **Select** shows only when the list has rows (hidden while loading, empty or failed).
- **Long press** on any row: `haptics.confirm()`, selecting starts, that row is ticked. The list doesn't move (§2.2), so the row stays under the finger. Tap still opens the detail; swipe still marks reviewed.
- The Needs review intro names it, so it can be found: "…swipe left to mark it reviewed, or tap Select to file several at once."

### 2.2 Selecting, Android (frames B, G, I, N)

```
QsTopBar(onBack = cancel, backIcon = Close)   ×  3 selected
Select-all row, 56dp, in the search box's place    [Select all 13 shown]      Search: costco
FilterChips                                        same place, still work
─ list, same scroll position ─
  TransactionRow(selected = true)    [✓]  Chipotle                    $23.85
                                          (Dining out) (• Needs review)
QsBottomActionBar     [ Set category ]  [ ⌂ Labels ]    replaces FilterTotalBar
tab bar                                                 stays
```

| Part | While selecting |
|---|---|
| Top bar | Title is the count, "0 selected" at none. × cancels. |
| Search | The select-all row takes its exact height, so nothing below moves; an active search shows as a muted caption at the row's end. At 150% the search box stays instead (§3.9). |
| Chips | Stay and work. A different filter starts the selection over (web's rule); going back to the earlier filter before ticking anything brings the ticks back, at the same depth (§6.3) [M-13]. |
| Rows | Whole row toggles, `haptics.tick()`. Checkbox leads, chevron goes, chips stay. No detail, no swipe. |
| Needs review intro | It describes tapping and swiping, which are off, so the slot reads "Tap purchases to select them." and keeps the intro's measured height: rows don't shift [M-10]. Frame G. The All view has no intro, so there's no such slot (frames I, J). |
| Total bar | Replaced by the action bar (one pinned bar, never two). Back when selecting ends. Frames H, I. |
| Tab bar | Stays. Leaving the tab and coming back keeps the selection. |
| Pull to sync | Off: an overshot scroll while ticking shouldn't start a bank sync. Reloads that happen anyway keep the ticks (§3.6). |
| Paging | Goes on. New rows arrive unticked, or ticked when all matching is selected. |

- **Buttons:** `QsPrimaryButton("Set category")` and `QsSecondaryButton("Labels", icon = QsIcons.Tag)`, equal widths. Both disabled at 0 selected.
- **Unticking the last row** stays in selecting, with "0 selected".
- **Cancel** (×, system Back through `BackHandler`) drops the ticks without asking: nothing was changed.

### 2.3 Select all (frames I, J, O)

One text button; what it offers (`SelectAllOffer`, §6.2):

| List | Offer | After the tap |
|---|---|---|
| Every match is loaded | Select all 13 shown | 13 ids; the button becomes **Clear** |
| More to load, 1,000 or fewer match | Select all 214 matching | Title "214 selected"; button becomes **Clear**, caption "All matching" |
| More to load, count not known (loading, failed) | Select all 50 shown | 50 ids |
| Over 1,000 match | Select all 50 shown, then the note "1,214 match. Narrow the filters to change up to 1,000 at once." | |

- The title is always the short "214 selected": the long phrase would be cut in the top bar. The sheets say "All 214 matching selected".
- Web needs two taps for "all matching" (shown, then matching); mobile goes straight there.
- **The count [M-5]** is the raw `summary(filter).count`, every match. Not the total bar's number, which leaves out card payments and income and would be refused every time. It's asked for while selecting with more pages to load, and again whenever the filter or the rows change; an answer for another filter is ignored. The last count for the same filter stays until the new one arrives. If the first ask fails, the button offers the loaded rows.
- Unticking one row while all 214 are selected leaves the loaded rows minus that one (web's rule; the server has no "all except"). It's said at once: "Only the 49 loaded rows are selected now."

### 2.4 Set category sheet (frame C)

```
FeatureSheet "Set category"
  subtitle: 3 selected. Marks 1 reviewed. 1 split purchase keeps its split.
CategoryPickerList: active categories in his order, none checked       tap = apply and close
  + New category                                                       → NewCategorySheet
```

Same `CategoryPickerList` as the detail's All categories. No Uncategorized (the bulk call can't clear a category). New category swaps to the detail's sheet with its button "Create and assign"; it creates, then files the selection.

### 2.5 Labels sheet (frame D)

```
FeatureSheet "Labels"        subtitle: 3 selected
SectionHeader "Add a label"
  QsListCard: NavigationRow(icon Tag, no chevron) per label, read "Add label Kids" · NavigationRow "New label" (Plus)
SectionHeader "Remove a label"           only when a selected row has one
  QsListCard: NavigationRow(icon Close, no chevron) per label the rows carry, read "Remove label Kids"
```

A label that every selected row already has is listed only under Remove. With all matching selected, both lists show every label (unloaded rows may have any). **Remove is included**: the server, the words and the web have it, and without it a wrong bulk label is N single fixes once Undo has gone. The spoken labels keep the two lists apart, since a label can be in both [M-12]. New label swaps to `NewLabelSheet`; "Add label" creates it and adds it.

### 2.6 Result (frames E, H)

The sheet closes, selecting ends, rows change at once, and one snackbar follows the server's answer, with **Undo** (Android's Long duration, iOS 8 seconds). Rows that no longer match the filter animate out as today. The snackbar sits above the total bar when there is one.

**Undo ends at the next edit [M-9].** `/restore` puts back category, review state and labels together, so a late Undo would wipe a newer edit. As soon as any of those purchases is edited again (here, on the detail, in another bulk change), a rule runs over past purchases, or categories are merged, Undo closes and its message goes away. Shared decides (§6.3); a later edit that fails doesn't reopen it. Edits on another device in those few seconds can't be seen and would still be overwritten, as on the web.

### 2.7 New or changed components

| Component | Change | Why |
|---|---|---|
| `TransactionRow` (both apps) | `selected: Boolean? = null`, `onLongClick: (() -> Unit)? = null` | `QsCheckboxRow` has one text line and no chips; a look-alike would drift. null = today's row. |
| `transactionDays` / `TransactionDays` | optional `selection` (ticked ids, onToggle, onLongPress), default none | Shared with a category's month, which stays as it is. |
| `SyncRefreshBox` | `enabled: Boolean = true` | Pull off without losing the scroll position; also drops the "Sync now" TalkBack action. |
| `NewCategorySheet` (detail) | stateless overload in `feature/common`, as `NewLabelSheet` has | Used by two screens. |
| `UiMessage` / `MessageEffect`; iOS `ToastCenter.show` | optional "until" signal that dismisses the message | Closing Undo while another screen is showing [M-9]. |
| iOS `QsTopBar` | `stacksActions = false` | Android's bar already puts actions on a second row at large text; needed for §3.9 on iOS. |

No new design-system component.

---

## 3. States and rules

**3.1 Nothing selected** (frames N, Q3): "0 selected", buttons disabled. **Loading, empty or failed list:** Select is hidden. **While selecting [M-8]:** a loading, failed or empty list keeps selecting on, with the usual state in the list and the buttons disabled, so a chip or search that finds nothing isn't a dead end. Selecting ends by itself only when the list he was selecting in (same filter, loaded, no error, had rows) becomes empty.

**3.2 Saving:** optimistic, no spinner. **Failed** (frame K): rows go back, the selection comes back as it was, minus rows that are really gone (§3.6) (unless he has started another or changed the filter), and a snackbar shows `AppError.message`, without Undo:

| Failure | Message | Also |
|---|---|---|
| Offline | You're offline. Changes weren't saved. | |
| Count changed (all matching) [M-6] | The server's: "The list changed: 215 transactions match now, not 214. Check it and try again." | `AppError.CountChanged`: list reloads, count is dropped and asked again; title "All matching", buttons wait for it |
| A row is gone (400 on `ids`) | Some of these are no longer there. Check the list and try again. | List reloads to the same depth, gone rows lose their tick, a retry works |

The last one matters: the server refuses the whole request for one unknown id, and its text ("Unknown transaction in ids") isn't fit to show.

**3.3 Offline:** as everywhere, edits need a connection; no queue. Failed Undo: the change stays, `.message` shows.

**3.4 Reviewed:** Set category sends `markReviewed`. On the detail, tapping a category only files, because Mark reviewed is the next button and moves on; a bulk pick has no such next step, and leaving the rows in Needs review would mean selecting them all again. The sheet says it before the tap, the message after, and Undo restores it. Labels never mark reviewed. **No bulk Mark reviewed button:** not asked for; the server and words are ready if it's wanted later.

**3.5 Which rows can be selected: all of them.**

| Row | Set category | Labels |
|---|---|---|
| Pending | Files it, like the detail does | Yes |
| Not spending (card payment, transfer, income) | Files it; still not in budgets | Yes |
| Paid from savings | Files it; still paid from savings | Yes |
| **Split** | **Skipped**: lines, category and Needs review stay | Yes |

**Split purchases, verified:** the suspicion is right. `setManualCategory` changes `category_id` and leaves the `splits` rows, so budgets still count the lines, the server's answer includes the row as filed, and a category filter then finds the purchase under a category it isn't counted in. Shared's `bulkUpdate` meanwhile shows it un-split until the next load. The single-purchase screen never offers a category for a split purchase (`DetailBody` shows `SplitSummary` instead), so bulk does the same: **the server skips them and says how many.** Un-splitting was rejected: it destroys typed amounts, and `previous` doesn't carry splits, so Undo couldn't bring them back. Undo therefore never deals with splits. Only split purchases ticked: Set category doesn't open the sheet; it says "Split purchases keep their splits. Open one to change it." With all matching selected the app can't know (unloaded rows), so the sheet opens; if the server then files nothing but kept splits, the same sentence is the result, without Undo [M-3].

**3.6 Reloads and rows that leave [M-7].** The list also reloads without a pull: a sync or rule run elsewhere, Retry, a refused save. Today that brings back page one only. While selecting, **a reload goes as deep as the list was** (§6.3) and swaps in at once, so ticks and scroll position stay; if a page fails, the old list stays with the usual banner. Ticked rows missing after a complete reload are really gone or no longer match (a pending charge that posted under a new id, reviewed on another device): they lose the tick and it's said, "1 selected purchase is no longer in this list."

**3.7 Rotation:** kept (ViewModel). **Process death:** dropped, together with the search and filters, which aren't restored today either; restoring ticks for a list he can't see would be worse.

**3.8 Tapped from elsewhere** (a notification, "See all to review"): a new hand-off with other filters ends selecting.

**3.9 Large text (150%, frames P, Q1–Q3) [M-11].** `QsTopBar` puts its actions on a second row, so entry has Select there. While selecting, **that same row holds the select-all button** (and "All matching" when it applies), and **the search box stays in place and works like the chips**. Every row above the list keeps its height, so a long press doesn't move the list. The titles fit one line. The two bottom buttons stack, Set category first; the checkbox aligns with the merchant line. iOS at accessibility sizes does the same with `stacksActions`; Cancel sits beside the title.

---

## 4. Copy

Existing (`BulkDisplay`, used as is): `Set category`, `Labels`, `Clear`, `Add a label`, `Remove a label`, `3 selected`, `Select all 13 shown`, `Select all 214 matching`, `All 214 matching selected`, `1,214 match. Narrow the filters to change up to 1,000 at once.`, `Added Kids to 3.`, `Removed Kids from 3.`, `Nothing to change. The list may have changed.`, `Put 3 back.` (and its "couldn't be" endings).

New in `BulkDisplay`:

| Where | Text |
|---|---|
| Entry button; TalkBack / VoiceOver row action | Select |
| Title at 0 | 0 selected (existing `selectedCount(0)`) |
| Title, all matching, count being asked again | All matching |
| Needs review intro's slot while selecting | Tap purchases to select them. |
| × label (Android) / button (iOS) | Cancel selection / Cancel |
| Select-all row caption | Search: costco. With all matching selected: All matching, or All matching “costco” |
| Category sheet, sentences after the count, each only when true | Marks 1 reviewed. · 1 split purchase keeps its split. / 2 split purchases keep their splits. |
| Category sheet, all matching | All 214 matching selected. Marks them reviewed. Split purchases keep their splits. |
| Filed | Filed 2 as Groceries. + 1 marked reviewed. + 1 split purchase kept its split. / 2 split purchases kept their splits. |
| Only split purchases (before the tap, or as the result) | Split purchases keep their splits. Open one to change it. |
| Unticked one of all matching | Only the 49 loaded rows are selected now. |
| More than 1,000 ticked by hand (buttons disabled) | Select up to 1,000 at once. |
| Rows gone | Some of these are no longer there. Check the list and try again. |
| Ticks lost after a reload | 1 selected purchase is no longer in this list. / 2 selected purchases are no longer in this list. |
| Undo tapped just as it closed | These changed since, so there's nothing to undo. |
| Label rows, spoken | Add label Kids / Remove label Kids |

Changed in both apps (`txns_review_intro`): "New or uncategorized. Open one to confirm its category (the next one opens after it), swipe left to mark it reviewed, or tap Select to file several at once."

---

## 5. Color and accessibility

- Ticked checkbox: accent with an onAccent check; unticked: muted outline (`QsCheckboxRow`'s colors). State is the check itself plus the count, not color. **No row tint:** the Needs review chip is accent-soft and would vanish on an accent-soft row.
- Set category is the accent primary; Labels is surface with a hairline and ink text. No warning, success or danger: everything has Undo.
- Contrast uses existing pairs: ink and muted on ground/surface, onAccent on accent (≥ 4.5:1 in light and dark).
- Targets: row ≥ 56dp (all of it toggles), × 48dp, text buttons 48dp, bar buttons ≥ 48dp.
- **TalkBack:** outside selecting, rows get the long-click label and a custom action, both "Select" (next to "Mark reviewed"). While selecting a row is one stop with `Role.Checkbox`: "Chipotle, Dining out, Needs review, $23.85, checkbox, checked". The title is a polite live region ("3 selected"). Focus goes to the title on entry (`rememberTalkBackFocus`) and back to the row or Select on Cancel.
- **VoiceOver:** "Select" custom action; `.isToggle` and `.isSelected` on rows; the count is announced; the escape gesture cancels.
- Checkbox and bar fade in 150 ms; none with reduced motion.

---

## 6. Platforms and shared logic

### 6.1 iOS and web
- **iOS** (frame F): same screen and rules. Idiom: the title "3 selected" with **Cancel** as the trailing text button, no ×. The tab bar stays; the action bar is the `safeAreaInset` that holds the total bar, with `.qsToastsStayAbove()`. While selecting, rows are plain buttons (not `NavigationLink`) and `.refreshable` returns at once. Long press must not also open the link or block scrolling and the swipe; if it can't be made reliable, ship iOS with Select only (N + 3) and keep the VoiceOver action.
- **Web:** small changes, needed because the server's answer and rule change under it: (1) the message comes from the ported `resultMessage` (split purchases, reviewed, the only-splits result without Undo) and `applyBulkChange` skips split rows; (2) Set category sends `markReviewed`, so one action doesn't mean two things. No layout change.
- **A category's month** (`CategoryTransactionsScreen`): not now. Its rows are mostly filed right, and its split rows can't be refiled. The optional `selection` parameter makes it cheap later.

### 6.2 `shared/`: selection (new `display/TransactionSelection.kt`, pure; port of web's `selection.ts`)

```kotlin
/** null in the app's state = not selecting. Ticks count only under the [filters] they were made with. [shownFor]: the last filter whose list had rows. */
data class TransactionSelection(
    val filters: TxnFilters, val ids: Set<String> = emptySet(), val allMatching: Boolean = false, val shownFor: TxnFilters? = null,
) {
    fun toggle(id: String, filters: TxnFilters, loaded: List<String>): SelectionToggle
    fun apply(offer: SelectAllOffer, filters: TxnFilters, loaded: List<String>): TransactionSelection
    /** On every list change, with that list's own filter. null = end selecting (§3.1). Drops ticks missing from a loaded, error-free list and says so (§3.6), but never when [filters] differs from the selection's. */
    fun settled(filters: TxnFilters, paged: PagedState): SelectionToggle?
}
data class SelectionToggle(val selection: TransactionSelection, val message: String?)   // "Only the 49 loaded rows…"

sealed interface SelectAllOffer {
    data class Shown(val text: String) : SelectAllOffer
    data class Matching(val text: String) : SelectAllOffer
    data class Clear(val text: String) : SelectAllOffer
    data class Note(val text: String) : SelectAllOffer          // over 1,000: text, not a button
}

/** The server's count for one filter; ignored under any other. */
data class MatchingCount(val filters: TxnFilters, val count: Int)

/** Everything the selecting screen and its two sheets draw. [onlySplits] is always false with all matching selected. */
data class SelectionView(
    val title: String, val ticked: Set<String>, val count: Int, val canAct: Boolean, val offer: SelectAllOffer,
    val caption: String?, val categorySubtitle: String, val labelsSubtitle: String,
    val onlySplits: Boolean, val addLabels: List<Label>, val removeLabels: List<Label>, val target: BulkTarget?,
)
/** `canAct` is false at 0 selected, over 1,000, while [paged] is loading, failed or empty, and for all matching without a count. */
fun TransactionSelection.view(filters: TxnFilters, paged: PagedState, matching: MatchingCount?, labels: List<Label>): SelectionView
```

`BulkDisplay` gains the §4 strings and one result for every platform, golden-tested [M-3]: `resultMessage(change, name, updated, reviewed, splitsKept): BulkMessage(text, canUndo)`. For a category: `updated > 0` → "Filed 2 as Groceries. …"; `updated = 0, splitsKept > 0` → the only-splits sentence, no Undo; both 0 → "Nothing to change…", no Undo. The sheet's "Marks 1 reviewed" is a preview from the ticked rows; the result uses the server's number.

### 6.3 `shared/`: repository (replaces `bulkUpdate`, which has no callers)

```kotlin
sealed interface BulkTarget {
    data class Rows(val ids: List<String>) : BulkTarget
    /** [loadedIds]: that list's loaded rows, the only ones changed before the server answers. */
    data class Matching(val filter: TransactionFilter, val expectedCount: Int, val loadedIds: List<String>) : BulkTarget
}
sealed interface BulkChange {
    data class SetCategory(val categoryId: String) : BulkChange      // also marks reviewed; skips split purchases
    data class AddLabel(val labelId: String) : BulkChange
    data class RemoveLabel(val labelId: String) : BulkChange
}
data class BulkOutcome(val updated: Int, val reviewed: Int, val splitsKept: Int, val undo: BulkUndo?)
class BulkUndo internal constructor(internal val previous: List<TransactionSnapshotDto>, internal val reload: Boolean)   // compared by identity
data class BulkUndone(val restored: Int, val skipped: Int)

suspend fun bulkUpdate(target: BulkTarget, change: BulkChange): ApiResult<BulkOutcome>
suspend fun undoBulk(undo: BulkUndo): ApiResult<BulkUndone>
val openBulkUndo: StateFlow<BulkUndo?>          // null once it can't be undone any more

// TransactionPager
var keepDepth: Boolean                          // reloads go as deep as the list was
// AppError
data class CountChanged(override val message: String) : AppError     // 409 count_changed
```

- **Optimistic [M-2]:** changes the ticked rows, or for Matching only `loadedIds` (as web does). Not "cached rows that match": the cache is shared by every list, and `TransactionFilter.matches` doesn't check account or search, so it would change rows the server won't. Split rows are left alone for a category. On success the change is applied once more to the cached rows named in `previous`, since a reload may have put old ones back; then `dataChanged()`. On failure each row still equal to the guess goes back.
- **Matching** also calls `store.markStale()` after success and after Undo: rows never loaded changed too.
- **Undo:** old rows back at once, `POST /restore`, then the returned `items` replace them. If `previous` holds rows a list no longer has, `markStale()`.
- `updated`, `reviewed` and `splitsKept` are the server's numbers, passed through [M-4]. `undo` is null when `previous` is empty.
- **Closing Undo [M-9]:** `TransactionStore` holds the open `BulkUndo`. `mutate` (every single edit) and `bulkUpdate` clear it when they touch one of its ids; `RulesRepository.pastChanged()`, category merge and the store's `clear()` always do. A plain sync doesn't: it never changes hand-picked categories. `undoBulk` with a closed one sends nothing and returns `NotFound` with the §4 sentence.
- **Edits during the save [M-14]:** from the moment the bulk call starts, the store records the ids edited by anything else, and any past-rule run or merge. If one of those ids is in `previous`, or a rule run or merge happened, `undo` is null, and the "applied once more" step skips the edited rows. The message keeps its text ("Filed 3 as Groceries.") without the Undo button: the app offers it only when `canUndo` is true and `undo` isn't null.
- **`keepDepth` [M-7]:** a refresh follows the cursor (200 a page) until it passes the oldest row loaded before, or the end, and replaces the list once. The apps set it when selecting starts and clear it when selecting has ended and no bulk save is running, so a refused save's reload is covered.
- **One pager per selection [M-13]:** `pager(filter)` makes a new pager on every call, so a filter round trip would come back with page one only. While selecting, both apps hold on to the pager for `selection.filters`; going back to that filter reuses it and refreshes it with `keepDepth`. Ticking under another filter moves the selection, and the held pager, to that one.
- **`count_changed` [M-6]** maps to `AppError.CountChanged` instead of `Validation` (web's own code already tells it apart) and calls `markStale()`.
- 400 with `field = "ids"` becomes `AppError.NotFound(BulkDisplay.ROWS_GONE)` and `markStale()`.
- `FakeTransactionsRepository` gets the same behavior, split rows and Undo included.

### 6.4 In the apps
ViewModel / model holds `selection: TransactionSelection?`, `matching: MatchingCount?`, and `bulkSheet: Category | Labels | NewCategory | NewLabel`. New actions: `StartSelecting(id?)`, `ToggleRow(id)`, `SelectAll`, `CancelSelecting`, `OpenBulkSheet`, `ApplyBulk(change)`, `Undo(BulkUndo)`. Each list state goes through `settled` together with its own pager's filter. The count is asked with the total bar's pattern (150 ms debounce, latest wins). With a Date filter one `summary` answer feeds both: `count` for `MatchingCount`, `count − excludedCount` for the total bar. On `CountChanged` the app sets `matching` to null and asks again.

---

## 7. Data needs

**7.1 Server (new, small) [M-1, M-4].** `POST /v1/transactions/bulk` with `categoryId`: on split purchases, the category **and** `reviewed` / `markReviewed` are skipped; labels and `excluded` in the same request still apply. Without `categoryId` nothing changes: marking reviewed reaches split purchases as today.

| Response | Exactly |
|---|---|
| `updated` | Rows at least one part of the request was applied to = `previous.size`. All targeted rows, except split ones when the request has only a category (with or without reviewed). A row counts even if the value was already the same, as today. |
| `previous` | One snapshot for each of those rows |
| `splitsKept` (new, default 0) | Targeted split purchases whose category was skipped; 0 without `categoryId`. In a mixed request they're also in `updated`. |
| `reviewed` (new, default 0) | Rows this request moved out of Needs review |

No app sends a mixed request, so "Filed {updated}" is right for all of them. `expectedCount` is still compared with every match, split ones included, because that's the number shown. Additive for older clients.

**7.2 Exists already:** `filter` + `expectedCount`, `addLabelIds`, `removeLabelIds`, `markReviewed`, `previous`, `/restore`, `summary.count`, the 1,000 cap.

**7.3 Docs to update when built:** `README.md` (bulk row), `shared/CONTRACT.md` (bulk, repository, `CountChanged`, pager; "Android has no bulk editing" in `BulkDisplay`), CLAUDE.md open items.

---

## 8. Tests and snapshots

**Backend** (`WebApiGapsTest`): category skips split purchases, with lines, category, review state and budget totals unchanged; only split rows → `updated` 0, `previous` empty; **mixed request** (category + label + excluded + reviewed over split and plain rows): labels and excluded reach the split row, category and review don't, `updated`, `previous`, `splitsKept` and `reviewed` as defined, and restore puts every row back; `reviewed` counts only rows that were in Needs review; no `categoryId` → as today; `expectedCount` includes split rows.

**Shared**
- `TransactionSelectionTest`: toggle; filter change starts over and returning restores; each offer in §2.3; unticking from all matching; `settled`: ticks survive loading and errors, missing ones are dropped and counted, another filter's empty list keeps selecting, its own list emptying ends it; a count for another filter is ignored; `onlySplits` false with all matching; over 1,000; label lists; subtitles; `target`.
- `RepositoryTest`: bulk is optimistic and rolls back; a split row is never un-split; a newer edit survives a rollback; Matching sends filter and count, changes only `loadedIds` (another account's and a non-matching search's cached rows stay), and reloads; `keepDepth` reloads three pages, also with new rows on top, and keeps the old list if page two fails; `count_changed` is typed and reloads; Undo closes on a single edit, a second bulk, a rule run and a merge, not on an unrelated edit or a sync; an edit, rule run or merge while the bulk call is in flight gives `undo = null` and the edit stays, an unrelated edit keeps Undo; Undo restores source, review and labels; skipped rows; `ids` 400 → rows gone.
- `BulkDisplayTest` and `web/test/golden/bulk.json`: new strings, singular and plural, every `resultMessage` case with `canUndo`. `DtoGoldenJsonTest`: `splitsKept`, `reviewed`. Error golden: `count_changed`. `FakeRepositoriesTest`: bulk and Undo.

**Android** `TransactionsViewModelTest`: long press starts with that row; apply ends selecting and offers Undo; failure brings the selection back; new category and new label apply to the selection; hand-off ends selecting; only split rows shows the message; no pull to sync while selecting; a tick on page three survives changing a chip and changing it back, with no "no longer in this list" message (iOS too); it also survives a rule run elsewhere and an `ids` 400; `expectedCount` is the raw count with a Date filter and card payments in it; a slow count for the old filter is ignored; `CountChanged` asks again; an edit on the detail dismisses Undo.

`TransactionsSnapshotTest`, each light, dark and font150: `transactions_selecting`, `transactions_selecting_none`, `transactions_selecting_review`, `transactions_selecting_all_matching`, `transactions_selecting_date` (action bar in the total bar's place), `transactions_bulk_category_sheet`, `transactions_bulk_labels_sheet`. Light and font150: `transactions_selecting_too_many`, `transactions_bulk_result`. Rows must sit at the same height in the entry and selecting shots, in all three looks. Re-record `transactions*` (Select button, intro).

**iOS** `ReviewLoopTests`: the same model cases. `ReviewLoopSnapshotTests` (light, dark, ax1): `transactions_selecting`, `transactions_selecting_all_matching`, `transactions_bulk_category`, `transactions_bulk_labels`; re-record `transactions_all`, `transactions_review`.

**Web:** `transactions.test` for `applyBulkChange` on a split row; golden messages, only-splits toast without Undo; `transactions-bulk-*` shots shouldn't change.

**By hand on a device:** long press while scrolling and next to the swipe; TalkBack entry, ticking and Cancel; Back; a real 200+ row "all matching".

---

## 9. Build phases (each ships alone)

| Phase | What | Visible |
|---|---|---|
| **S1** | Server split rule, `splitsKept`, `reviewed`; shared selection, repository, `keepDepth`, `CountChanged`, words, fakes, tests; web's changes. Deploy the backend before the web. | Web: clearer message |
| **S2** | Android: entry, selecting, both sheets, Undo, snapshots. Play internal. | Android |
| **S3** | iOS, same. | iOS |

---

## 10. Questions, answered by Matt Dec 30, 2026: yes to both

1. **Should Set category in bulk also mark the purchases reviewed?** Recommend **yes, on mobile and web**: it's a decision by hand, the sheet says so first, and Undo reverses it. If no, rows filed from Needs review stay there and need a second pass; I'd then add Mark reviewed as a third button.
2. **Split purchases in a selection: skip them and say so?** Recommend **yes**, matching the single-purchase screen. The alternative (replace the split with one category) needs splits added to the server's snapshots before Undo could be honest.
