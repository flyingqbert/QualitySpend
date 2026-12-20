# Bills setup: design plan

Status: plan, not built. **Mockups: [`design/bills-setup/mockups.html`](mockups.html)** (frames 1–23, cited as [F1]).
Frames: §2.2 [F9] · §2.4 [F4, F23] · §3.1 [F2, F8, F21] · §3.2 [F1, F22] · §3.3 [F3] · §3.4 [F10, F11] · §3.5 [F6, F7] ·
§3.6 [F12] · §4 [F5, F13–F15] · dark [F16, F17] · 150% [F18, F19, F22] · web, §7 [F20].
Android first, then iOS and web. Today in examples = Sun, Dec 20, 2026. **[D]** = Matt's decision.

## 0. Decisions

- **[D]** Bills starts empty, with eight suggested cards in dashed boxes. **Add** puts the card on the screen and opens its
  sheet, where you create or pick a label.
- **Suggestions stay until each is added or hidden, or "Hide all" is tapped.** Vanishing after the first visit would lose
  them for someone who opened Bills by accident (Q1).
- **Added cards are permanent** until someone removes them. A removed card stays closed: adding its name again makes a new
  card.
- **Matt's imported cards:** the ones showing in the month this ships become permanent; old, finished ones stay hidden
  (§2.2). His household gets no suggestions, since it already has cards (Q2).
- **[D]** Custom bills and withholding items each get an add button. Withholding has no suggestions.
- **One label fills one card.** Two cards on one label would count the same money twice (Q3).
- **Rename and remove are in scope.** Remove has Undo, so it's not a "can't be undone" action: no danger color.
- **Amount rules don't change:** imported, then posted labeled transactions, then typed.
- **No month before M changes** when a card is removed, added again or brought back by Undo, or when a label moves off an old
  card. Nothing is written into those months.
- **Scope of state:** cards, suggestions and hidden suggestions belong to the **household**. "Walkthrough seen" belongs to
  the **person**. Both roles can do everything here (CONTRACT.md: bills are in "both roles do"), so nothing is read-only.
- No push, and no "due" wording: bill cards have no dates.

## 1. Flows

| Flow | Steps | Taps |
|---|---|---|
| First visit | Walkthrough opens by itself › **Got it** | **1** |
| Add a suggested bill with a new label | **Add** › **Create "Bill: Electricity"** (saves and closes) | **2** |
| Add a suggested bill with an existing label | **Add** › tap the label (saves and closes) | **2** |
| Add a suggested bill, no label | **Add** › **Not now** | **2** |
| Hide one suggestion / all | **×** / **Hide all** | **1** |
| Add a custom bill with a new label | **Add a bill** › type › **Add bill** › **Create "Bill: …"** | **3** + typing |
| Add withholding | **Add withholding** › type name and amount › **Add** | **2** + typing (+1 to move to the amount field, or the keyboard's Next) |
| Type a bill's amount (unchanged) | Card › type › **Save** | **2** + typing |
| Rename | Card › **Name** › type › **Save** | **3** + typing |
| Remove / undo | Card › **Remove from December 2026 on** / **Undo** | **2** / **+1** |
| Section hint | **ⓘ** | **1** |
| Replay the walkthrough | Bill cards **ⓘ** › **How to use Bills** | **2** |

## 2. Rules

**What the user sees.** A bill you add stays on the screen every month, showing "—" until there's an amount. Give it a label
and posted transactions with that label fill it in. Remove it and it's gone from the month on screen and later ones; earlier
months keep it. Add it again later and you get a new card with a new chart. The rest of this section is how the server does
that.

### 2.1 Which cards a month shows

`bill_types` gains `start_month` and `end_month` (nullable, first of month, `CHECK (start_month < end_month)`). For month M,
`value` is today's lookup, with each kind's own meaning:

```
live(t, M)      = end_month IS NULL OR M < end_month
permanent(t, M) = start_month IS NOT NULL AND start_month <= M

bill:         value(t, M) = imported entry in M,
                            else posted sum in M of t's label, if label_from <= M (NULL = always),
                            else typed entry in M
withholding:  L(M)        = latest month <= M in which any withholding entry exists
              value(t, M) = t's entry in L(M), if any

shown(t, M)     = live(t, M) AND (permanent(t, M) OR value(t, M) exists OR value(t, M-1) exists)
```

- **In months where a card isn't live** it's out of the cards, the totals, Left and the chart, even if a labeled transaction
  arrives.
- `live` is checked for the month shown, not for the month a withholding set was carried from.

**Removing in month M** sets `end_month = M`. The card keeps its name, label, entries and amounts. After that only the
amounts in its own unlocked months can be edited. M can be at or before the card's own dates, so:
- If `start_month >= M`, `start_month` becomes NULL. Months before M still show the card where it has an amount.
- If `label_from >= M`, the label is cleared.

**Undo a remove** puts the card back as it was. Remove returns `previous: {startMonth, labelId, labelFrom}` (the repo's
pattern: `POST /v1/transactions/bulk` returns `previous` too) and `…/restore` takes it.
- **A repeated remove** (the card already ended at M) returns 200 with the month and no `previous`. The client keeps the
  first one; if that answer was lost, no Undo is offered. A remove for any other month is 409 `card_removed`.
- **The server checks `previous`**, since it comes from the client: `labelId` must be one of the owner's labels (else 404);
  `startMonth` and `labelFrom` must be null or the first of a month (else 400). They may be at or after the old `end_month`,
  because restore clears it.
- **Restore acts only while `end_month` is still the month sent.** If it's already empty (a repeated Undo), it returns 200
  and the month.

Otherwise Undo is refused with a 409: `undo_name_taken` (a new card has the name), `undo_label_taken` (another card has
picked the label since) or `undo_changed` (the card has a different `end_month` now). The card stays as it is, the month
refetches, and a snackbar says why (§5).

**Why not one `PATCH {endMonth}`:** removing also clears dates and returns `previous`, and Undo has its own refusals, so one
field would hide two different actions. Upcoming already pairs `dismiss` and `restore`.

### 2.2 Existing cards (migration)

Every type for which `shown` is true in the migration's month gets `start_month` = that month. With no dates set yet, that
means a value in that month or the one before. The rest stay NULL and hidden. Permanent cards without an amount add $0, so no
month's totals change. Nothing is deleted.

### 2.3 Adding or renaming to a name that exists

Names are compared without case and with spaces collapsed (`bill_name_key`, §8). Checked in this order for month M; a rename
leaves out the card itself. Copy in §5.

| The name belongs to | Add | Rename |
|---|---|---|
| a removed card whose `end_month` is after M | 409 `name_until` | 409 `name_until` |
| a card that isn't removed and is shown in M, or is of the other kind | 409 `duplicate_name` | 409 `duplicate_name` |
| a card that isn't removed and is hidden in M (an old import) | **That card becomes permanent:** `start_month = M`. It keeps its label, history and chart. `result: back` | 409 `duplicate_name`, with the older-card message |
| only removed cards, or nothing | **New card**, `start_month = M`, `position` = last + 1, empty chart. `result: again` after a removed card, else `new` | Renamed, in every month |

An old import that still has its label opens §3.4 instead of setup. Adding withholding then runs `setAmount` for M.

**Worked example, withholding.** January's set is Mortgage $850 and Minimum balance $200, and it carries. Mortgage is removed
from April; Minimum balance becomes $250 in June; Mortgage is added again in August at $900. Totals: $1,050 until March, $200
in April and May (January's set, filtered), $250 in June and July (June's own set), $1,150 from August (June's set copied,
plus the new card). The old $850 never returns.

### 2.4 Labels

A card has one label, in `bill_types.label_id`, as today. It counts from `label_from` (new; NULL = every month) until the
card's `end_month`.

**Picking label L for card B in month M** (the month on screen):
1. **In use:** another card that isn't removed holds L and is shown in M or a later month. 409 `label_in_use`.
2. **A hidden card that isn't removed holds L:** it gets `end_month = M`. If its own `label_from >= M`, it loses the label
   instead. Its `start_month` is always NULL here: a later one would mean it's shown later, so step 1 stops it.
3. **`label_from` for B:** if any card with an `end_month` holds L, whether someone removed it or step 2 just ended it, the
   later of M and the latest of their `end_month`s. If none does, NULL: B fills earlier months too, as today. "Removed card"
   in this plan means any card with an `end_month`, including one ended by step 2.

| Case | Result |
|---|---|
| L moves from old card A to B in M | A counts it until its `end_month`. B counts from M |
| M is an unlocked month before A's `end_month` | B counts from A's `end_month`. The snackbar names that month |
| A transaction posts late, or is relabeled to L, in a month A is live | It counts on A, never on B |
| The same, in a month after A ended and before B's `label_from` | It counts on neither, as before B picked L |
| **A ends in March holding L. C takes L in April, clears it in June. B picks L in July** | A counts L until March. C loses its amounts. B counts from July |

- **Changing or clearing the label of a card on screen changes its earlier months too, as today.** That's how a wrong label
  gets fixed, and the label picker says so. The new label follows step 3.
- Cards that already share a label keep counting it; only new picks are checked. Deleting a label removes it from every
  month, as today.
- **Create "Bill: {name}"** makes the label and ties it in one transaction, so a failure leaves no stray label. If that label
  exists and isn't in use, the button says **Use** instead of Create. If it's in use, the button isn't shown. The name is cut
  to the 40-character label limit.

### 2.5 Withholding and the carry rule

- An item is created **with its amount** (required, $0 allowed), in one transaction: insert the type, then run `setAmount`
  for M. If M still shows a carried set, `setAmount` first copies it into M, as it does today when one amount is edited: the
  other items keep their amounts and lose "From last month".
- The next month carries the set. If it already has its own, the item shows "—" there until it's typed.
- **`setAmount`'s copy changes:** when it copies a set into month M, it skips items with `end_month < M`. An item with
  `end_month = M` is copied but stays hidden. So Undo still finds its amount after another item is edited that month.

### 2.6 Writes: locking and retries

- **One lock for every Bills write.** Each transaction starts with `SELECT … FROM users WHERE id = {owner} FOR UPDATE`, the
  row family changes also lock first. It covers create, rename, label tie, `newLabelName`, clear, remove, restore,
  `setAmount` and `removeAmount`. Checks run after the lock.
- `newLabelName` inserts with `ON CONFLICT (user_id, lower(name)) DO NOTHING`, then reads the label `FOR UPDATE`, because
  `POST /v1/labels` and label deletes don't take the Bills lock.
- **Create is idempotent.** This pattern is new to the repo. The client sends a random `createId`, saved on the type and
  unique per `user_id`. That's the family's data owner, so it's unique per household.
  - Same `createId` again: 200 with the card and month as they are. Nothing is written again, amount included.
  - An old import made permanent stores the new `createId`, so its retry also gets 200.
- **Client retry:** Add is disabled while its request is in flight, so a double tap sends one. A failure with no answer is
  retried once with the same `createId`. If that fails too, the card rolls back, the month is refetched (which shows the card
  if the server did save it), and the next tap on that suggestion, or the still-open sheet, reuses the `createId`.
- **The card before the server answers** has the id `pending-{createId}`. Its sheet opens in setup and asks for no chart. A
  label tap waits under "Creating…"; when the reply comes, the sheet switches to the real id, then the label is sent.
- **A refetch during an add doesn't erase the card.** The repository keeps pending adds. On every month it loads from M on,
  it puts the card back and takes its `suggestionKey` out of `suggestions`, so both never show.
  - It skips the card if that month's list already has one with the same name (compared with a shared copy of
    `normalizeName`, ignoring case) whose `endMonth` is empty or after that month. If that card was removed for a later
    month, the server answers `name_until` and the add rolls back.
  - Web cancels the running Bills queries before it shows the card. Its query function puts pending adds back the same way,
    since a window focus can start a new query.
  - After the reply or the rollback, the pending add is dropped and the loaded Bills months refetch once.

### 2.7 Suggestions

- **The server owns the list, the matching and the months;** clients draw what it sends. In Matt's order: `electricity`
  Electricity, `water` Water/Sewer, `gas` Gas, `internet` Internet, `tv` TV, `phone` Phone, `trash` Trash, `insurance`
  Insurance.
- For this month and the next, `suggestions` holds those that aren't hidden and don't match a card that's live and permanent.
  **For any other month it's empty.** "This month" is the month of `today` (below).
- **One clock.** Bills uses the client's `today` if it parses and is within 2 days of the server's date in America/Chicago.
  If it's absent or rejected, Bills uses that Chicago date, and its month when `month` is absent. The migration uses the same
  date. Move `UpcomingService.today(param)` to a top-level `clientToday(param, clock, zone)`: Bills passes Chicago, and
  Upcoming keeps passing UTC, so it doesn't change.
- Match on whole words, ignoring case: electric, electricity · water, sewer · gas · internet, wifi · tv, cable · phone,
  mobile · trash, waste, garbage · insurance. So "Electric" already covers Electricity.
- Adding a suggestion also marks it hidden, so removing the card later doesn't bring the suggestion back.
- `canRestoreSuggestions` is true when some are hidden and don't match a card, and also only for this month and the next.
- **Undo** of × or "Hide all" shows again just the keys that were on screen, not ones hidden earlier.

## 3. Screens and sheets

Quoted text here only names an element. The exact copy is in §5.

### 3.1 Bills [F2, F5, F9]

```
Section header        Bills (ⓘ)                                  $2,615.60     (no total with no cards)
CardGrid              today's cards, unchanged, two across
Suggested row         SectionHeader "Suggested"    QsTextButton "Hide all" (accent, 48dp, at the far end)
Suggestion grid       dashed cards, two across
QsSecondaryButton     + Add a bill                      (full width)
LockButton            past months only, unchanged
Section header        Withholding (ⓘ)                            $1,500.00
CardGrid              today's cards
HelperText            what withholding is               (only with no items)
QsSecondaryButton     + Add withholding                 (full width)
Label row             Balance before (ⓘ)
QsTextField           showLabel = false; placeholder, helper and save behavior unchanged
MonthMath             unchanged
```

- **Section header:** `SectionTotal` gains a `QsIconButton(QsIcons.Info, tint = muted)`, a 48dp target. The title and total
  stay one merged TalkBack heading; the button is its own stop.
- **Suggested card:** `QsCard(dashed = true)`, the same width as a bill card, 104dp tall. Top row: the icon and name in
  today's style, 12dp in, and a 48dp `QsIconButton(QsIcons.Close, muted)` at the end. Below it, centered:
  `QsSecondaryButton("Add", icon = Plus, size = Small)`. It's taller than a bill card (83dp) so the two 48dp targets never
  overlap, even at 360dp wide.
- `iconFor` gains "tv" and "cable" → new `FeatureIcons.Tv`. Web cards have no icons today and stay that way.
- **"Hide all"** is accent text with a 48dp target, at the opposite end from the muted heading. The two are separate TalkBack
  stops. At 150% it moves under the heading, and the row gets 16dp above it [F18].
- **A bill's second line with no amount [F5, F21]** says whether it has a label. The words tell the states apart, not color.
- **Undo snackbars** use each app's shared one, above the bottom bar and any sheet, and are announced. Android shows them for
  10 seconds (`SnackbarDuration.Long`, longer when the user's accessibility settings ask) and web for 8, as today. iOS shows
  6 today, so Bills passes 8.
- **No cards and no suggestions [F8]:** `EmptyState("No bills yet", …, actionLabel = "Add a bill")` replaces the grid and the
  add button. Under its button, a `QsTextButton` "Show suggestions" when `canRestoreSuggestions`: 48dp target, one tap, the
  same call as "Show suggestions again". Withholding and Balance before still show below.

### 3.2 Walkthrough [F1, F22]

`FeatureSheet` "How to use Bills": one scrollable sheet with four steps, so it's one tap to finish. Each step is an
`IconTile` (Plus, Tag, Note, Savings), a title and one or two lines. `QsPrimaryButton` "Got it" is in the sheet's pinned
`footer`; the steps scroll above it at any text size. **When more steps are below [F22],** the footer's existing hairline
gets a line above the button: "Scroll for more", muted, with `QsIcons.ChevronDown`. It's blank at the end of the scroll but
keeps its space, so the button doesn't move. Screen readers skip it.

- Opens over the real screen once the Bills month has loaded, `me.seenGuides` has loaded without `bills`, and no other sheet
  is open. Until then the skeleton or the load error shows, with no sheet.
- Got it, ×, swipe and Back all mark it seen: locally at once, then `PUT /v1/me/guides/bills`. If that fails, the sheet stays
  closed and the save is retried once, on the next Bills load. If that fails too, the walkthrough may show once more in a
  later session. No error is shown. Existing users see it once too.

### 3.3 Card sheet, just added [F3, F4]

The same `BillSheet`, in a setup state used only right after Add. The keyboard stays down.

```
FeatureSheet          title: the card's name; subtitle "Added to your bills", or the one for `back` / `again`
Text (small)          why to pick a label
QsPrimaryButton       Create "Bill: …", or Use "Bill: …"  (loadingText)
HelperText            the label exists already            (only with Use) [F4]
SectionHeader         Or use a label you have             (only if there are labels)
PickerList            labels; one in use is disabled, with a subtitle, a lock icon and "In use"  [F4]
                      one from an old card has a subtitle  [F23]
  footer              NavigationRow(accent, Plus) "New label…"
footer                QsSecondaryButton "Not now"
```

- Choosing a label saves it and closes the sheet, with a snackbar [F5]. To type an amount, tap the card: today's sheet.
- **New label…** opens the existing new-label sheet (name field, "Add label"), prefilled with "Bill: Electricity".
- In `LabelPickerSheet`, a card that has a label gets a `HelperText` on top.
- The label list is one composable, `BillLabelChoices`. `LabelPickerSheet` uses it too, with "None" first, so the Label row
  on any card gets Create and the in-use rows.

### 3.4 Card sheet, later [F10]

Today's sheet, with these changes:
- The Label card becomes a `QsListCard` of two rows: **Name** (trailing "Electricity") and **Label** (as today), with the
  label help under it. Withholding has Name only.
- **Remove is last, in a `QsListCard` of its own** 24dp below: title, subtitle, `QsIcons.Trash`, ink, no chevron. It closes
  the sheet and shows the Undo snackbar [F11], with no confirm dialog.
- A removed card, opened from one of its months, has no Name, Label or Remove. Its subtitle is "On your bills until December
  2026", which is also true of a card that ended because its label moved.
- With no amount in any of the 12 months, "No amounts yet" replaces the empty chart and stats.
- **Name** opens a sheet "Rename Electricity": `QsTextField` prefilled, `QsPrimaryButton` "Save". The label isn't renamed.

### 3.5 Add a bill, Add withholding [F6, F7]

- **Add a bill:** `QsTextField` "Bill name" (focused), footer `QsPrimaryButton`. On success the sheet becomes §3.3 for the
  new card. The add call doesn't take a label: a suggestion's label isn't known yet, and for a custom bill it would save one
  tap but mix name errors with label errors in one sheet.
- **Add withholding:** `QsTextField` "Name" (focused, IME Next), `QsTextField` for the month's amount ($, numeric) with a
  helper, footer `QsPrimaryButton`. Closes on success.

### 3.6 Hints [F12]

`FeatureSheet` with short `Text` paragraphs. The Bill cards hint ends with a `QsListCard` of two `NavigationRow`s: **How to
use Bills** (`QsIcons.Note`, chevron: opens the walkthrough) and, when `canRestoreSuggestions`, **Show suggestions again**
(`QsIcons.Eye`, no chevron: acts at once and closes the hint).

### 3.7 Components

No new components. Small additions: an optional second, text-button action on `EmptyState`, `OptionRow(enabled = false,
trailing = "In use")` (muted text at full opacity with `QsIcons.Lock`, no click, TalkBack "dimmed") and the `Tv` icon.

## 4. States

| State | What happens |
|---|---|
| Loading / load error | Unchanged: `SkeletonList`; `ErrorState` with `AppError.readMessage` |
| Some added [F5] | Real cards first in the order added, then the remaining suggestions |
| Add from a suggestion | **Optimistic:** the card appears and the sheet opens at once. Details in §2.6 |
| Add fails or offline [F13] | After the one retry: the card goes, the suggestion comes back, the sheet closes, snackbar `.message` |
| Already added by family | 409 `duplicate_name`: same rollback and snackbar, then refetch |
| Typed adds and rename | Not optimistic: the button shows "Adding…" or "Saving…". 409 shows under the field [F6]; other errors are a snackbar, and the text stays |
| Label step fails after the card was added [F14] | The card stays. The sheet stays open with the button ready again; snackbar `.message`. Closing is safe: the card's Label row offers the same choices |
| Label taken meanwhile | The race gets 409 and a snackbar, and the list refetches |
| Hide / Hide all / Remove | Optimistic with Undo; roll back with `.message` on failure |
| Past month, locked [F15] | No suggestions, add buttons, Remove or amount fields. Name, Label and the chart stay, as Label does today. ⓘ stays on the two sections; Balance before's field and its ⓘ are hidden, as the field is today |
| Past month, unlocked | Add buttons and Remove appear, and act from that month on. Still no suggestions |
| Past month with no cards | `EmptyState` "No bills in October 2026", no action, then the lock |
| 150% text [F18, F19] | One card per row, as today. The section total moves under its title when they don't fit on one line. Buttons wrap their text; nothing is cut off |

## 5. Copy

Fixed strings go in `strings_bills.xml`, iOS and web `BILLS`. Text built from names, months or state goes in shared
`BillsDisplay`, ported to web. Names and months below are examples. Spoken labels are in §6.

| Where | Text |
|---|---|
| Section rows and buttons | Suggested · Hide all · Add · Add a bill · Add withholding |
| Withholding, no items | Money you set aside, like a mortgage or a minimum balance. |
| Empty | **No bills yet** / Add one to track what you pay each month. / Add a bill · Show suggestions · **No bills in October 2026** / Nothing was tracked that month. |
| Card's second line (bill) | No label yet (no amount, no label) · Nothing posted (no amount, has a label) · Not posted yet (typed amount, as today) |
| Setup sheet, subtitle | Added to your bills (`new`) · Back, with its earlier months (`back`) · New card. Earlier months stay on the old one. (`again`) |
| Setup sheet | Pick a label to track this bill. When a transaction with that label posts, its amount fills in the card. · Create "Bill: Electricity" · Use "Bill: Electricity" · You already have this label. (under Use) · Creating… · Or use a label you have · In use · Fills in Phone (under a label in use) · Was on Cable. Cable keeps its earlier months. (under a label from an old card) · New label… · Not now |
| Label picker, card has a label | Changing the label changes earlier months too. |
| Snackbar, label created | Electricity added. Now put "Bill: Electricity" on its transactions. |
| Snackbar, label picked | Electricity now fills in from "Utilities". · TV fills in from "Bill: Cable", starting December 2026. (taken from an old card) |
| Other snackbars (Undo) | TV suggestion hidden. · Suggestions hidden. · Electricity removed from December 2026 on. |
| Add a bill | Add a bill · Bill name · e.g. Lawn care · Add bill · Adding… |
| Add withholding | Add withholding · Name · e.g. Mortgage · Amount for December 2026 · Next month starts from this amount until you change it. · Add · Adding… |
| Card sheet | Name · Label · Remove from December 2026 on · Earlier months stay. Charges from December 2026 on won't count here. (bill) · Earlier months stay. (withholding) · On your bills until December 2026 (removed card) · No amounts yet (empty chart) |
| Rename | Rename Electricity · Name · Save · Saving… |
| Label help (replaces today's) | Posted transactions with this label fill in this card and replace an amount you typed. Imported amounts stay. |
| Field errors | Enter a name, up to 60 characters. · Enter an amount, like 835.19 |

| Server error | When | `message` |
|---|---|---|
| `duplicate_name` | Add or rename | You already have a card called Electricity. |
| `duplicate_name` | Rename, the name is on a hidden old import | An older card is called Electricity. Pick another name, or add Electricity to bring it back. |
| `name_until` | Add | Gas is on your bills until January 2027. Add it again from that month on. |
| `name_until` | Rename | Gas is on your bills until January 2027. Pick another name. |
| `label_in_use` | Pick or create a label | "Bill: Phone" already fills in Phone. Pick another label. |
| `card_removed` | Any change to a removed card | This card was removed, so it can't be changed. |
| `undo_name_taken` | Undo a remove | Can't undo. Electricity is on your bills again. |
| `undo_label_taken` | Undo a remove | Can't undo. "Bill: Electricity" now fills in Power. |
| `undo_changed` | Undo a remove | Can't undo. Electricity has changed since. |

**Walkthrough: How to use Bills**
1. **Add your bills.** Tap Add on a suggestion, or add your own. Each bill keeps its card every month until you remove it.
2. **Give each bill a label.** When a transaction with that label posts, its amount fills in the card. Add the label
   yourself, or make a rule that does it.
3. **Type an amount while you wait.** Tap a card and enter what you're paying. The posted transaction replaces it.
4. **See what's left.** Add money you set aside under Withholding, then enter your balance before bills. Left is the rest.

Then "For help later, tap the info button next to a section.", **Got it**, and "Scroll for more" while steps are below.

**Hints**
- **Bill cards.** A card shows one bill's amount for the month. It stays every month until you remove it. / When transactions
  with the card's label post, the card shows their total and a check. / Until then, you can type what you're paying. The
  posted amount replaces it. / Tap a card to see its last 12 months, or to rename or remove it. / If you add a removed bill
  again, it starts a new chart. Rows: How to use Bills · Show suggestions again.
- **Withholding.** Money you set aside from this account for later in the month, like a mortgage or a minimum balance. / You
  type each amount. Next month starts from the same amounts until you change them. / Labels and transactions never change
  withholding.
- **Balance before.** Your account balance before this month's bills come out. You type it; it isn't read from your bank. /
  Left is Balance before, minus Bills, minus Withholding. / Each month has its own. Clear it to hide the math.

## 6. Color and accessibility

- Ink and muted text, hairlines, accent for primary buttons and "New label…". Suggested = dashed border **and** the word
  "Suggested" **and** an Add button, never color alone. Warning stays on a Left below $0. No danger or success color.
- All targets ≥ 48dp, including ⓘ, ×, "Hide all" and "Show suggestions" (web: §7). All text pairs are existing tokens, ≥
  4.5:1 in both themes.
- **TalkBack / VoiceOver labels:** "Hide all suggestions" · "Show suggestions" · "About bill cards" · "About withholding" ·
  "About balance before" · in-use label: "Bill: Phone, in use, fills in Phone, dimmed".
- **Getting past the suggestions.** "Suggested" and "Withholding" are headings on every platform, and:
  - **Android:** each suggested card is one TalkBack stop, not three: "Electricity, suggested bill", double tap to add, with
    the custom action "Hide suggestion". The "Suggested" heading has the custom action "Skip suggestions", which moves focus
    to Add a bill.
  - **iOS:** the same, with `.accessibilityElement(children: .ignore)`, `.accessibilityAction(named:)` and
    `@AccessibilityFocusState`. The Headings rotor jumps from Suggested to Withholding.
  - **Web:** a "Skip suggestions" link before the grid, visible when focused, moves focus to Add a bill. The grid is a list
    named "Suggested bills", with buttons named "Add Electricity" and "Hide Electricity suggestion".
- Walkthrough steps read as one stop each, starting "Step 1 of 4". **Focus:** after Add, it moves to the sheet's title; when
  the sheet closes, to the new card. After hiding a suggestion, to the next one, else Add a bill. Snackbars are announced.

## 7. Platforms

- **Android:** as above. **iOS:** the same layout with its design-system twins, one sheet swapping its content (no sheet over
  a sheet), and Dynamic Type AX sizes stack as at 150%.
- **Web [F20]:** the suggestions use the same auto-fill grid, so desktop shows five across. Sheets are the existing `Sheet`
  (dialog on desktop). In the card `<li>`, Add and × are sibling buttons. Add buttons are content-width on desktop. Enter
  submits the add forms; Esc closes and counts as "seen" for the walkthrough.
- **Web targets and focus:** Hide all, Show suggestions, Add, × and ⓘ use `Button` and `IconButton`, so they're 40px with a
  mouse and 48px on touch (`--control-h`), never smaller. Each shows the shared `:focus-visible` ring (2px accent, 2px
  offset); [F20] shows it on Hide all. The suggested card must not clip its children, so the ring on × stays whole.

**Where logic lives**

| Place | What |
|---|---|
| Backend | Visibility, adding a name again, which months a label counts for, the suggestion list with its matching and months, totals |
| Shared | Suggestion key to icon, suggested label name, card second lines, snackbar and month strings, whether add and remove show for a lock, walkthrough trigger, `createId` and its retry |
| Web | TS port of the shared display logic, checked against `golden/bills.json`. The Bills rules stay on the server; only the test fake ports them |

## 8. Data, API, migration

**`V31__bills_setup.sql`** (V30 is the highest today)
- `bill_types`: add nullable `start_month`, `end_month`, `label_from` (first of month) and `create_id uuid`, with `CHECK
  (start_month < end_month)` and `CHECK (label_from < end_month)`. A `label_from` left behind when a label is deleted means
  nothing, and the next pick sets it.
- `UNIQUE INDEX … (user_id, create_id) WHERE create_id IS NOT NULL`.
- `bill_name_key(text)`, immutable, and **never used in an index** (an ICU upgrade could change its results): turns runs of whitespace, non-breaking spaces included, into one space, trims, then
  lowercases with `COLLATE "und-x-icu"`, so the database's own locale doesn't matter (its `lower()` gets İ wrong). **This
  function is the rule:** the server and the import script compare names only with it. `normalizeName` only cleans the text
  that's stored. The clients' copy (§2.6) decides nothing; if it ever differs, a card shows twice until the reply.
- **Names:** replace V13's `UNIQUE (user_id, name)` with `UNIQUE INDEX … (user_id, name) WHERE end_month IS NULL`. Old
  imports may already differ only by case, so the check with `bill_name_key` runs under the lock instead (§2.6).
- **No label backfill:** `label_from` starts NULL, so every label counts exactly as today. `label_id` keeps its meaning, so
  the old server revision keeps working during the deploy.
- Backfill `start_month` with §2.1's rule for the migration's month and the one before. Bills: an entry, or a posted labeled
  transaction on a shown account. Withholding: an entry in L(M) or L(M-1).
- The migration's month is `coalesce(nullif(current_setting('qualityspend.migration_today', true), '')::date, (now() AT TIME
  ZONE 'America/Chicago')::date)`, so a test can pin it. Production never sets it.
- `bill_suggestion_dismissals (owner_id → users ON DELETE CASCADE, suggestion_key text, created_at, PRIMARY KEY (owner_id,
  suggestion_key))`. Insert all eight keys for every user who has any `bill_types`.
- `person_guides (person_id → users ON DELETE CASCADE, guide text, seen_at, PRIMARY KEY (person_id, guide))`.
- **Joining a family** deletes the joiner's own rows (`FamilyService.join`), so no name or key can collide. Add
  `bill_suggestion_dismissals` to `JOINER_TABLES` and `OWNER_KEYED`. `person_guides` survives joining and leaving.
  `FamilyTest`'s list of user-keyed columns gets both tables.

| Endpoint | Change |
|---|---|
| `GET /v1/bills/{month}?today=` | Adds `suggestions: [{key, name}]`, `canRestoreSuggestions`, `labelUse: [{labelId, typeId, cardName, inUse}]` (`inUse` false = on an old card) and, per card, `endMonth`. All defaulted in the DTO. `today` is optional, also on the writes that return a month |
| `POST /v1/bills/{month}/types` | New. `{createId, kind, name, suggestionKey?, amountCents?}`; the amount is required for withholding and 400 for a bill. 201, or 200 for a repeated `createId`. Returns `{typeId, result: new / again / back, month: BillMonthDto}` (`result` picks the subtitle; the DTO reads it as a string and treats an unknown value as `new`). 409 `duplicate_name`, `name_until` |
| `PATCH /v1/bill-types/{id}` | Adds `name`, `newLabelName` (create or reuse, then tie) and `month` (M in §2.4; absent from old apps: §2.7's clock). 409 `duplicate_name` and `name_until` (§2.3), `label_in_use`, `card_removed`. `labelId` and `clearLabel` unchanged |
| `POST /v1/bill-types/{id}/remove` `{month}` / `…/restore` `{month, previous}` | New. Both return the month; the first remove adds `previous`, and restore checks it (§2.1: 404, 400). Both are safe to repeat. Restore: 409 `undo_name_taken`, `undo_label_taken`, `undo_changed`. (`DELETE /v1/bills/{month}/types/{id}` already means "remove the typed amount".) |
| `POST /v1/bill-suggestions/dismiss` / `…/restore` | New. Body `{keys: […]}` or `{all: true}`. Neither, both, an empty list or an unknown key is 400. Named as on Upcoming. Idempotent; `restore` with the hidden keys is Undo |
| `GET /v1/me` | Adds `seenGuides: [String]?` (null from an older server: don't show the walkthrough) |
| `PUT /v1/me/guides/{guide}` | New. Idempotent. `guide` is an openapi enum, today `[bills]`; anything else is 400. To add one, add its name to that enum; the column is text, so there's no migration. Keyed by `ctx.personId` |

Amount writes to a removed card, for a month it isn't live in, return 404. Every new route checks ownership (404). Update
`ApiSpec`, `api/openapi.yaml`, `schema.d.ts`, and the README table.

**Error codes:** `AppError.fromCode` turns an unknown code into a generic message and drops the server's sentence. Add every
new 409 here to it, and to web's copy, as `Validation` with the server's `message`. `name_until` also sends `field = "name"`.

**CONTRACT.md, Bills part:** the new "a card shows…" rule, the repository's new calls, and **`today`**: clients send their
local date (`YYYY-MM-DD`) on every Bills call that returns a month. It only picks which months get `suggestions` (§2.7).

**`import-bills.py` must change.** It upserts with `ON CONFLICT (user_id, name)`, then finds types by name to tie labels and
write entries. Instead, for each name:

| Cards with that name | What it does |
|---|---|
| None | Inserts one, ties its label and writes every month, as today |
| One live card | Updates its kind and order and writes every month, as today |
| Only removed ones | Adds no card. Each month goes to the one that ends soonest after it; months after the last end are listed as skipped. Labels stay as they are |
| Removed and live | Each month goes to the removed card that ends soonest after it, else to the live card. Order is updated on the live card only |

- **Lookups:** one `DO $import$` block per name. It finds the owner's cards with `bill_name_key(name) = bill_name_key(…)`,
  picks the row of the table above, and writes by id. Of two live cards that differ only by case or spaces, the exact name
  wins, then the lowest `position`.
- **Labels:** today every run ties the label again. Now it ties one to a live card only if the card has none and no other
  card holds that label. Otherwise a re-run would undo a label picked in the app, or put one label on two cards.

**Nothing else relied on unique names** (grepped for `bill_types`, the constraint and `ON CONFLICT`): `BillsService`'s `ON
CONFLICT`s are on entries and months, `BillsTest` and `DerivedValuesTest` use plain `INSERT`s with different names,
`FakeBills` is keyed by id, and no other script in `backend/dev` or `deploy` touches `bill_types`.

**Fakes follow the server.** `BillsRulesGoldenTest` in the backend runs a list of cases (starting cards, labeled sums, calls
with their month and `today`) and writes each expected status, code and month to `web/test/golden/bills-rules.json`. It fails
when the checked-in file is out of date. `FakeBillsRepository` (`:shared:jvmTest`) and the web fake (vitest) replay it.
Cases: each cell of §2.3's table, §2.4, remove and Undo, and suggestions.

**Old apps on the new server** keep working: permanent cards arrive as normal cards with no amount, which they already draw
as "—". They see no suggestions or add buttons, and show their generic save error for `label_in_use`, because they don't know
the code. **New apps on the old server** would show Add buttons that 404, so the backend ships first. No minimum-version
bump.

## 9. Tests and snapshots

**Backend**
- **Visibility:** §2.1 for both kinds before, at and after start and end, including withholding added in November seen from
  October's own set, and an end inside a carried set. Totals after a removal.
- **Migration:** run V31 over seeded V30 data with the month pinned, on the last day of a month and the first of the next.
  (1) The rows it makes permanent equal those a Kotlin `shown` picks. (2) Both totals and Left are identical before and
  after, for every month from the first entry to a year ahead. Seeds: active, finished, label-only, hidden-account, carried
  withholding, and an item missing from the latest set.
- **The invariant:** after a move, a remove, adding the name again and Undo, every month before M returns the same cards,
  amounts, totals and Left. Again with a transaction that posts late before M and one relabeled there. From M on, no
  transaction counts on two cards in a month. Also with M as an unlocked past month.
- **Labels:** A ends holding L, C takes L, C clears it, B picks L (§2.4). A hidden import holds L and B picks it, then adding
  the import's name again makes a new card. An imported entry beats a labeled sum. A removed card doesn't block its label; a
  shown one does. Labels already shared still count on both cards. Changing a shown card's label changes its earlier months.
  Create and tie in one step.
- **Names:** one test per cell of §2.3's table, plus changing only the case of the card's own name.
- **Clock:** an old app's PATCH with no `month`, at 11:30 pm Chicago on the last day of a month (already the next month in
  UTC), acts on the Chicago month. The same with `today` absent, unparsable, or 3 days off.
- **M at or before another date:** remove in and before `start_month` and `label_from`, then Undo; add a name, and pick a
  label, before the old card's `end_month`. No CHECK ever fails.
- **Remove and Undo:** Undo restores exactly, also after another withholding item was edited that month. A second remove
  returns no `previous`; a repeated Undo returns 200. Each of the three refusals, and no refusal for a label two cards
  already shared. Restore rejects another household's label and bad months.
- **Adding again:** the §2.3 example, month by month, and both cards' charts.
- **Retries and races:** the same `createId` twice, also for an old import; a different one gets 409. Parallel pairs end in
  one valid state: create + create, tie + tie, rename + create, remove + create, `newLabelName` + `POST /v1/labels`.
- **Suggestions and guides:** matching ("Electric" fits, "Gasoline" isn't Gas); an empty list outside this month and the
  next, across a month boundary; dismiss and restore reject an empty body; an unknown guide is 400.
- **Access:** a join deletes the joiner's Bills and leaves the owner's alone; both roles; other families get 404.
- **Import script:** each row of the table in §8, run twice; a label picked in the app survives.
- **`bill_name_key`:** a fixed list of names and expected keys: mixed case, tabs, double spaces, spaces at the ends, É, ß, İ
  and a non-breaking space inside and at the ends. The shared and web copies run the same list. Where one disagrees, the SQL
  key is right and the copy is fixed.
- **Regression:** existing amount-precedence and carry tests pass **unedited**.

**Shared and web**
- Copy, second lines, label name cut at 40, retry and rollback, new error codes, an unknown `result`; golden JSON for web.
  Both fakes replay `bills-rules.json`.
- **Optimistic add:** a refetch during the add, with and without the saved card in it, shows one card and no suggestion for
  it; a card removed for a later month gives `name_until` and a rollback; one refetch follows.
- **Old app:** a frozen copy of today's `BillMonthDto`, `BillCardDto` and `MeResponse` decodes the new responses with the
  app's JSON settings, and draws a permanent card without an amount as "—".

**Apps**
- **View models:** a label tapped before the add returns is sent with the real id; no chart call for a pending card; a double
  tap sends one request; the add fails with the sheet open.
- **Walkthrough trigger, Android and iOS** (`BudgetsTests.swift`): waits for the month and `me`; doesn't open when seen, when
  `seenGuides` is null, on a load error or over another sheet; opens once; a failed save is retried once on the next load.
- **Snapshots** (light, dark, 150%): first visit, walkthrough with more steps below, setup sheet, label from an old card,
  some added, nine or more cards plus suggestions, all hidden, imported, add a bill with an error, add withholding, card
  sheet with Remove, hints, locked. iOS the same; web e2e on phone and desktop, plus the focus ring and the skip link.
  Today's Bills snapshots are re-recorded.

## 10. Build phases (each through /review-council)

1. **B1, backend and shared:** migration, API, import script, docs, shared rules, `bills-rules.json` and its Kotlin replay in
   `FakeBillsRepository`. Also the shared `BillsRepository`, which isn't optimistic today: pending adds and their re-apply,
   the `createId` retry, rollback, add, rename, remove, restore and suggestion calls, and one refetch at the end (§2.6).
   Deploy before any client. **First check Cloud SQL has the collation** (seen only on local Postgres 16; without it V31
   fails): `SELECT lower('İ' COLLATE "und-x-icu")`. If it's missing, use plain `lower()` and drop İ from the test list.
2. **B2, Android.** 3. **B3, iOS.** 4. **B4, web.** Each has every flow, its snapshots and its accessibility pass. B4 also
   builds the web fake: a pure TypeScript module outside `e2e/support.ts`, with fresh state per test, that replays the
   golden. That's a port of §2's rules, not a move of code, so size it as its own piece of work.

## 11. Questions for Matt

1. **How long should suggestions stay?** Recommend: until you add or hide them, with "Hide all" for one tap. **Fallback,
   first visit only:** when the household's **owner** leaves Bills after their first visit, and suggestions were on screen,
   the app calls `POST /v1/bill-suggestions/dismiss` with `{all: true}`. A member's visit never does, so it can't hide them
   before the owner has seen them. It never fires for a household that already had cards, such as Matt's. "Hide all" goes; ×
   and "Show suggestions again" stay. The migration and API don't change.
2. **Should your own Bills page show suggestions?** Recommend no: your visible cards stay and become permanent, old ones stay
   hidden, and "Show suggestions again" is in the Bill cards hint.
3. **Is one label per card OK?** Today two cards can share a label, and its transactions count twice. Recommend blocking that
   for new picks.
4. **Is the walkthrough one sheet or several pages?** Recommend one sheet with four steps: one tap instead of four.
5. **Should a card you add again pick up its old history?** Recommend no for now: it starts with an empty chart, and the old
   card keeps its months. Joining the two charts can come later without a data change.
