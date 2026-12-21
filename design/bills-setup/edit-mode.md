# Bills edit mode: design plan

Status: decided, being built (E-1 first). **Mockups: [`design/bills-setup/edit-mode-mockups.html`](edit-mode-mockups.html)** (frames E1–E10).
Changes parts of [`plan.md`](plan.md), listed in §9; the rest of it stands.

## 1. Decisions

1. **Cards only by default [E1].** Bills and Withholding each get an **Edit** button that shows that section's tools:
   suggestions, Hide all and Add a bill, or Add withholding.
2. **A section with no cards shows its tools without being asked [E4],** with no Edit button. The walkthrough opens over Add
   buttons that are really there.
3. **Adding keeps the section open [E5].** The other suggestions stay, and the button shows as **Done**. People set up several
   bills in one go; closing after each would cost a tap every time.
4. **Tools open under the header, above the cards [E2, E6].** Today they sit below. With eleven cards that's off screen, so
   Edit would seem to do nothing. A new card then lands below the tools, so the page scrolls to it (§4).
5. **Edit and Done are one button in one place,** at the end of the header after the total, away from ⓘ.
6. **Done is optional.** Changing month, leaving Bills (Spending, Saving or another tab) and locking also end editing. Sheets,
   refreshing, rotating and switching apps don't. It isn't saved.
7. **Both sections can be open.** If opening one closed the other, the page would jump under the person's finger.
8. **A card always opens its sheet.** Rename and Remove stay there, with the text saying what Remove does. People expect Edit
   to cover this, so a line above the cards says so.
9. **No backend or API change.** The rule, the mode's transitions and the copy go in `shared`.

## 2. Flows

| Flow | Taps before | After |
|---|---|---|
| Open a card, type its amount, Save | 2 + typing | **2 + typing** |
| Rename · Remove | 3 + typing · 2 | **the same** |
| Add a suggested bill, no cards yet | 2 | **2** |
| Add a suggested bill, has cards | 2 | **3**, then 2 for each one after |
| Add a custom bill, has cards | 3 + typing | **4 + typing** |
| Add withholding: none yet · has some | 2 + typing | **2 · 3**, + typing |
| Hide one · Hide all, has cards | 1 | **2** |
| Show suggestions, has cards | 2 (ⓘ) | **2** (Edit, or ⓘ) |

Setup costs one more tap per visit. Monthly use costs none, and scrolls less.

## 3. What shows

**Order, top to bottom:** header · Suggested with Hide all · suggestions · Add button · Show suggestions · "Tap a card…" ·
cards · lock (past months, under Bills). Withholding: header · what it is · Add button · "Tap a card…" · items.

**Cards** counts the month's cards of that kind, pending ones included. The first row that fits wins; "any" doesn't matter.

**Bills**

| | Loaded | Locked | Cards | Suggestions | Can restore | Editing | Button | Suggestions + Hide all | Add a bill | Show suggestions | EmptyState | "Tap a card…" |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| B1 | no | any | any | any | any | any | – | – | – | – | – | – |
| B2 | yes | yes | 0 | any | any | any | – | – | – | – | yes | – |
| B3 | yes | yes | 1+ | any | any | any | – | – | – | – | – | – |
| B4 | yes | no | 0 | some | any | any | – | yes | yes | – | – | – |
| B5 | yes | no | 0 | none | yes | any | – | – | inside | inside | yes | – |
| B6 | yes | no | 0 | none | no | any | – | – | inside | – | yes | – |
| B7 | yes | no | 1+ | any | any | no | Edit | – | – | – | – | – |
| B8 | yes | no | 1+ | some | any | yes | Done | yes | yes | – | – | yes |
| B9 | yes | no | 1+ | none | yes | yes | Done | – | yes | yes | – | yes |
| B10 | yes | no | 1+ | none | no | yes | Done | – | yes | – | – | yes |

**Withholding** (no suggestions, never an EmptyState)

| | Loaded | Locked | Items | Editing | Button | What it is | Add withholding | "Tap a card…" |
|---|---|---|---|---|---|---|---|---|
| W1 | no | any | any | any | – | – | – | – |
| W2 | yes | yes | 0 | any | the whole section is hidden, as today ||||
| W3 | yes | yes | 1+ | any | – | – | – | – |
| W4 | yes | no | 0 | any | – | yes | yes | – |
| W5 | yes | no | 1+ | no | Edit | – | – | – |
| W6 | yes | no | 1+ | yes | Done | – | yes | yes |

- **Items** counts pending ones too. Adding needs an unlocked month; a card still pending when the month is locked shows as B3
  or W3 until its answer.
- **Hide all** leads from B8 to B9 [E6], or from B4 to B5 [E7]. "Inside" means the `EmptyState`'s own buttons.
- **An unlocked past month, and months after next,** have no suggestions and can't restore any: B6, B7 or B10. Unlocking
  doesn't start editing, since it's mostly for fixing an amount.
- **When some are showing and others hidden,** ⓘ › Show suggestions still brings those back.
- **Loading (B1):** the skeleton or `ErrorState`, with no headers or tools, so tools never flash before the first answer. A
  failed refresh keeps the cached cards and the mode.
- **Components:** all exist. `SectionTotal` gains an optional `QsTextButton`, 48dp tall and always as wide as the wider word,
  so the total doesn't move. Its text and Hide all's line up with the cards' right edge (on Android, Hide all moves 12dp).
- **150% [E9]:** one card per row. If a header doesn't fit on one line, the total and button share a second one.

## 4. The mode

**In `shared`, beside the rule:** `BillsEditing(month, sections: Set<BillKind>)` and a pure `BillsEditing.on(event)`. Clients
only hold the value. **Every event comes from a tap or from navigation, never from a server answer.**

| Event | Sent when | Result |
|---|---|---|
| `Toggled(kind)` | Edit or Done | That section flips |
| `AddStarted(kind, month)` | see below | Section on |
| `SuggestionsShown(month)` | Show suggestions, anywhere | Bills on |
| `HideUndone(month)` | Undo of × or Hide all; `month` is where it was hidden (the client's Undo keeps it) | Bills on, so Undo shows its result even after Done |
| `MonthChanged(month)` | the switcher | All off, new month; the same month changes nothing |
| `Locked` | locking a past month | All off |
| `LeftBills` | leaving Bills | All off |

**An event for another month changes nothing.** A late answer sends no event, so it can't either.

**When adding turns it on:** always before the card can appear, so the tools never blink away.

| | Suggestion's Add | Add a bill, Add withholding |
|---|---|---|
| Turns on | On the tap, before the pending card is listed | On Save, once the fields are valid, before the request. Not on opening the sheet |
| Cancelled | "Not now" and × keep the card and the mode | Before Save: nothing changed. While saving: stays on |
| Fails, had cards | Card goes, suggestion returns; still B8 | Form stays open with its error; still on |
| Fails, had none | Count returns to 0: back to B4, tools in place | Form stays open; behind it still B4–B6 or W4 |

A failure leaves the section on in the value. With no cards that doesn't show; the next card appears with Done.

- **Only card pending:** it counts, so B8 shows with Done. If Done was tapped before the failure, the tools return anyway,
  because the count is 0.
- **Last card removed:** the tools show. Undo brings the card back in the mode the section had.
- **Hide all, then a month change before the answer:** the snackbar still shows there. Its Undo restores the suggestions but
  doesn't start editing. A failed Hide all rolls back without changing the mode.
- **Someone else's first card** arrives on a refresh as B7.

**After an add:** the page scrolls just far enough to show the whole new card, clear of the bottom bar and any snackbar, and
screen-reader focus moves to it. If the card is already in view, only focus moves. No highlight.

- **One-shot request.** The client's local state gets `revealCard: String?`, the card's id. It's set only when a sheet or form
  that an add opened closes with its card on the page, and cleared once used, and on a month change or leaving Bills. Closing
  a card's sheet later, Rename, Remove, Undo, a refresh or a month change closing the sheet never set it.
- **Closed while the add is pending:** it reveals the pending card. When the real id replaces `pending-…`, an unused request
  switches to it through the client's existing map of adds; the page doesn't scroll twice, and focus stays on the card.
- **The add fails before the sheet closes:** nothing is set. **After the scroll:** the card goes, the page doesn't scroll, and
  focus moves to that suggestion's Add, or to Add a bill if it isn't there.

**Motion:** tools fade and expand in 200 ms and the header never moves. With reduced motion, tools and scrolling switch at once.
On web, only the scroll animates.

**Offline:** Edit and Done always work. Failed writes roll back with `.message`, as today; a failed Show suggestions
leaves Bills open with its button still there. **Family:** the mode is each person's own;
cards and hidden suggestions are the household's. Both roles can edit.

## 5. Copy

| Where | Text |
|---|---|
| Header button | Edit · Done |
| Spoken | Edit bills · Done editing bills · Edit withholding · Done editing withholding |
| Announced on iOS and web | Editing bills · Finished editing bills · Editing withholding · Finished editing withholding |
| Above the cards | Tap a card to rename or remove it. |
| Walkthrough, page 1 | **Add your bills.** Add a suggested bill, or one of your own. Its card stays every month until you remove it. Once you have cards, tap Edit next to Bills to add more. |
| Bill cards hint, new fourth paragraph | Tap Edit to add a bill or see suggestions. |
| Withholding hint, new last paragraph | Tap Edit to add more. Tap a card to change its amount, or to rename or remove it. |

"Tap Add on a suggestion" goes, because someone with cards wouldn't see one. All other copy stays, including Hide all.

## 6. Accessibility and color

- The button is accent text. The mode shows in the word Done and the tools, never color alone. No new colors; ≥ 4.5:1 in both
  themes. Targets ≥ 48dp (web: 40px with a mouse, 48px on touch).
- **On Edit or Done, focus stays on the button.** On Android it's a polite live region, so TalkBack reads its new name. iOS
  posts the announcement; web puts it in a hidden status region.
- Show suggestions draws nothing until the month refetches, as today; then focus moves to the "Suggested" heading. After hiding, it's as today: the next suggestion, or Add a bill.

## 7. Platforms

- **Shared:** the rule takes §3's inputs and returns its outputs. It calls `billsCanAdd(locked)` itself, and reads
  suggestions and can-restore from the loaded `BillMonth`, so no client works them out. One more output, `hintShowSuggestions`: whether ⓘ offers Show
  suggestions (can restore, not locked; whatever the mode). The golden `bills-setup.json` gets
  every row, and event sequences with the mode after each step.
- **Android:** `BillsLocal` holds the value. The view model is Budgets', shared with Spending and Saving, so it outlives
  leaving Bills. `BudgetsRoute` sends `LeftBills` when the Bills content is disposed, unless the activity is changing
  configuration. `setMonth` and `ToggleLock` send theirs. The scroll state is already `billsScroll` in
  `BudgetsScreen`, on the column around Bills. Each card gets a `BringIntoViewRequester`, as Spending's rows have, so Bills
  needs no scroll state passed in.
- **iOS:** `BillsModel`'s `setMonth` and `toggleLock` send theirs. `stop()` sends `LeftBills`, as does Budgets' view switch,
  which doesn't call `stop()`. Cards get an id, and the `ScrollViewReader` proxy
  `BudgetsScreen` gives Spending goes to Bills too.
- **Web, B4 [E10]:** build this directly, never the always-open tools. TypeScript ports of the rule and reducer are checked
  against the golden. The value is component state, not in the URL; changing view unmounts it. Esc closes sheets, not
  editing.
- **Process death or a reload** resets the mode; nothing persists it.

## 8. Tests and snapshots

- **Shared:** one table-driven test over every row of §3, expanding each "any"; one test per event, with same and other months.
- **View models, Android and iOS:** add failure with and without cards, for a suggestion, a custom bill and withholding; no
  state without tools between Save and the card; a late add, Hide all or Undo after a month change; each place that ends
  editing; a failed first load and a failed refresh.
- **UI:** focus and names; scrolling to an off-screen card, once, also at 150% and above a snackbar; none for a visible card, a
  failure, Rename, Remove or a month change; a pending id that becomes real before and after the scroll. `BillsSemanticsTest`'s two suggestion tests start in edit mode.

| Snapshot (light, dark, 150%) | Change |
|---|---|
| `bills_some_added`, `bills_whole`, `bills_nine_and_suggestions`, Android's `bills`, `bills_unlocked`, iOS's `testBills` | Re-record: cards only, with Edit |
| `bills_guide_1`, `bills_hint_cards`, `bills_hint_withholding` | Re-record: copy (other guide pages only if page 1 becomes the tallest) |
| Android's `bills_first_visit`, `bills_first_visit_whole`, `bills_suggestions_small` | Re-record: Hide all moves |
| New: `bills_editing`, `bills_editing_withholding`, `bills_editing_all_hidden`, `bills_editing_small` (360dp, long totals) | E2, E3, E6 |
| `bills_locked`, `bills_past_empty`, `bills_all_hidden`, card sheets | Must not change |

## 9. What this replaces in plan.md

Each place has a one-line note there.

| Section | Change |
|---|---|
| §0, §1 | Suggestions and add buttons are behind Edit once there are cards; taps |
| §2.7 | Clients draw the suggestions only in B4 and B8. The server's rules stand |
| §3.1 | Header, order, when tools show |
| §3.2, §3.6, §5 | Page 1's text; hints; Show suggestions starts editing |
| §4 | "Some added", Hide, unlocked past month |
| §6 | Focus and scroll after Add; the new button |
| §7, §9, §10 | Web layout, tests, and what B4 builds |

## 10. Build phases

1. **E-1, shared and Android.** Docs in the same change: `shared/CONTRACT.md` (Bills display entries), the Bills row in
   `android/ARCHITECTURE.md`, `web/PLAN.md`'s Bills note (B4 builds this) and CLAUDE.md's open items.
2. **E-2, iOS.** Ship with E-1: the shared copy mentions Edit. Update CLAUDE.md's open items and `ios/README.md`'s
   Bills entry.
3. **Web,** in B4.

## 11. Decided by Matt, Dec 21 2026: yes to both

The "if no" notes are kept for the record only.

1. **Should an empty Withholding section keep its Add withholding button?** *Recommend: yes.* "Edit" over nothing is a poor
   clue, and hiding it costs a tap. *If no:* W4 splits like W5 and W6: Edit alone, then Done with what it is and Add
   withholding. In §2, the first withholding takes 3 taps instead of 2. Frames E4, E5 and E7 and the first-visit snapshots
   change; copy doesn't.
2. **Your household's suggestions start hidden, by your earlier decision. Is one tap on Show suggestions, inside Edit, right?**
   *Recommend: yes.* It offers only bills you don't have a card for. *If no:* it stays only in ⓘ, as today. B9 loses its Show
   suggestions button and equals B10; B5's `EmptyState` keeps its own. §2's last row becomes "2 (ⓘ)". Frame E6 and
   `bills_editing_all_hidden` change; copy doesn't.
