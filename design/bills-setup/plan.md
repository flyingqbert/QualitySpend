# Bills setup: design plan

Status: plan, not built. **Mockups: [`design/bills-setup/mockups.html`](mockups.html)** (frames 1–23, cited as [F1]).
Android first, then iOS and web. Today in examples = Sun, Dec 20, 2026. **[D]** = Matt's decision.

## 0. Decisions

- **[D]** Bills starts empty, with eight suggested cards in dashed boxes. **Add** puts the card on the screen and opens
  its sheet, where you create or pick a label.
- **Suggestions stay until each is added or hidden, or "Hide all" is tapped.** They don't vanish after the first
  visit: someone who opens Bills once by accident would lose them. They can be brought back from the Bill cards hint.
- **Added cards are permanent.** A card shows every month from the one it was added in, with "—" until it has an
  amount. It leaves only when someone removes it, and earlier months keep it.
- **Matt's imported cards:** the ones showing in the month this ships become permanent. Old, finished ones stay hidden.
  Past months and all totals stay the same. His household gets no suggestions, since it already has cards (Q2).
- **Custom bills** and **withholding items** each get an add button under their section. Withholding has no suggestions.
- **One label fills one card.** Two cards on one label would count the same money twice (Q3).
- **Rename and remove are in scope.** Remove has Undo, so it's not a "can't be undone" action: no danger color.
- **Amount rules don't change:** imported, then posted labeled transactions, then typed. `values()` only learns
  which months a label counts for (§2.4), and cards are filtered out of the months they're removed for (§2.1).
- **A removed card stays closed.** Adding its name again makes a new card. The old one keeps the earlier months.
- **No month before M changes** when a card is removed, added again or brought back by Undo, or when a label moves off an
  old card. Nothing is written into those months, and late or relabeled transactions still count there.
- **Scope of state:** cards, suggestions and hidden suggestions belong to the **household**. "Walkthrough seen" belongs
  to the **person**. Both roles can do everything here (CONTRACT.md: bills are in "both roles do"), so nothing is read-only.
- No push. Nothing here says "due" or mentions Upcoming: bill cards have no dates (`push-notifications/events.md`).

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

### 2.1 Which cards a month shows

`bill_types` gains `start_month` and `end_month` (nullable, first of month, `CHECK (start_month < end_month)`). For month M, `value` is today's lookup, with each kind's own meaning:

```
live(t, M)      = end_month IS NULL OR M < end_month
permanent(t, M) = start_month IS NOT NULL AND start_month <= M

bill:         value(t, M) = imported entry in M, else posted sum in M of t's label if label_from <= M (NULL = always), else typed entry in M
withholding:  L(M)        = latest month <= M in which any withholding entry exists
              value(t, M) = t's entry in L(M), if any

shown(t, M)     = live(t, M) AND (permanent(t, M) OR value(t, M) exists OR value(t, M-1) exists)
```

- **Adding and removing both act from the month on screen.** Added in December: shows from December on. Removed in
  March: gone from March on, still there in February.
- **In months where a card isn't live** it's out of the cards, the totals and Left, even if a labeled transaction
  arrives. Its 12-month chart shows no amount there.
- **Withholding added in November, seen from October:** October reads its own set (or an earlier one), which has no
  entry for the item, and November is after October. So it isn't shown.
- **Withholding removed from March, with a set carried from January:** `live` is checked for March, not for the set's
  month, so the item is gone from March on while January and February keep it.

**Removing in month M** sets `end_month = M`. The card keeps its name, label, entries and amounts, and can't be edited after
that except for typed amounts in its own unlocked months: Name, Label and Remove are hidden. M can be at or before the
card's own months, so end never lands on or before them:
- If `start_month >= M` (a card added in December and removed in December), `start_month` becomes NULL. Months before M
  still show it where it has an amount.
- If `label_from >= M`, the label counts for no month before M, so it's cleared.

**Undo a remove** puts the card back as it was. Remove returns `previous: {startMonth, labelId, labelFrom}` (the repo's
pattern: `POST /v1/transactions/bulk` returns `previous` too) and `…/restore` takes it.
- **A repeated remove** (the card already ended at M) returns 200 with the month and no `previous`. Only the first call
  returns it, and the client keeps that one. If the first answer was lost, the card is removed and no Undo is offered.
- **The server checks `previous`**, since it comes from the client: `labelId` must be one of the owner's labels (else
  404); `startMonth` and `labelFrom` must be null or the first of a month (else 400). They may be at or after the old
  `end_month`, because restore clears it.
- Restore acts only while `end_month` is still the month sent. Otherwise it changes nothing and returns the month.

If a new card has since taken the name, or has picked the label, Undo is refused with a 409 and the card stays removed:
- "Can't undo. Electricity is on your bills again."
- "Can't undo. "Bill: Electricity" now fills in Power."

### 2.2 Existing cards (migration)

Every type for which `shown` is true in the migration's month gets `start_month` = that month. It's the same rule, with
no `start_month` or `end_month` set yet: a value in that month or the one before. The rest stay NULL and hidden.
Permanent cards without an amount add $0, so no month's totals change. Nothing is deleted.

### 2.3 Adding a name that already exists

Names are compared without case and with spaces collapsed (`normalizeName`). Checked in this order:

| The name belongs to | Result |
|---|---|
| a removed card whose `end_month` is after M | 409 `name_until`: "Gas is on your bills until January 2027. Add it again from that month on." |
| a card that isn't removed and is shown in M, or is of the other kind | 409 `duplicate_name`, under the name field |
| a card that isn't removed and is hidden in M (an old import) | **That card becomes permanent:** `start_month = M`. It keeps its label, history and chart. Subtitle: "Back, with its earlier months" |
| only removed cards, or nothing | **New card**, `start_month = M`, `position` = last + 1. After a removed card its chart starts empty. Subtitle: "New card. Earlier months stay on the old one." |

An old import that still has its label opens §3.4 instead of setup. Withholding follows the same table, then `setAmount`
for M.

**Worked example, withholding.** January's set is Mortgage $850 and Minimum balance $200, and it carries. Mortgage is
removed from April. In June, Minimum balance is changed to $250. In August, Mortgage is added again at $900.

| Month | Old Mortgage card | New Mortgage card | Minimum balance | Total | Why |
|---|---|---|---|---|---|
| Jan–Mar | $850 | not shown | $200 | $1,050 | unchanged |
| Apr–May | removed | not shown | $200 | $200 | January's set still carries; the removed card is filtered out |
| Jun–Jul | removed | not shown | $250 | $250 | June's own set, copied without the removed card |
| Aug on | removed | $900 | $250 | $1,150 | August's own set: June's copied, plus the new card |

August shows a carried set when Mortgage is added. `setAmount` copies that set into August, skipping removed cards, then
adds $900 for the new card. June and July aren't written, and the old $850 can't return: it belongs to the closed card.

### 2.4 Labels

A card has one label, in `bill_types.label_id`, as today. It counts from `label_from` (new; NULL = every month) until the
card's `end_month`.

**Picking label L for card B in month M** (the month on screen):
1. **In use:** another card that isn't removed holds L and is shown in M or a later month. 409 `label_in_use`.
2. **A hidden card that isn't removed holds L:** it gets `end_month = M`. If its own `label_from >= M`, it loses the label
   instead. Its `start_month` is always NULL here: a later one would mean it's shown later, so step 1 stops it.
3. **`label_from` for B:** if any card with an `end_month` holds L, whether someone removed it or step 2 just ended it,
   the later of M and the latest of their `end_month`s. If none does, NULL: B fills earlier months too, as today.

"Removed card" in this plan means any card with an `end_month`, including one ended by step 2.

| Case | Result |
|---|---|
| L moves from old card A to B in M | A keeps every month before its `end_month`. B counts from M |
| M is an unlocked month before A's `end_month` | B counts from A's `end_month`. The snackbar names that month |
| A transaction posts late, or is relabeled to L, in a month A is live | It counts on A, never on B |
| The same, in a month after A ended and before B's `label_from` | It counts on neither, as before B picked L |
| **A ends in March holding L. C takes L in April, clears it in June. B picks L in July** | A keeps L before March. C loses its amounts, as clearing does today. B counts from July |

- **Changing or clearing the label of a card on screen changes its earlier months too, as today.** That's how a wrong
  label gets fixed. The new label follows step 3. The label picker says so (§5).
- Cards that already share a label today keep counting it. Only new picks are checked.
- Deleting a label removes it from every month, as today.
- **Create "Bill: {name}"** makes the label and ties it in one transaction, so a failure leaves no stray label. If that
  label exists and isn't in use, the button says **Use "Bill: {name}"**. If it's in use, the button isn't shown. The
  name is cut to the 40-character label limit.

### 2.5 Withholding and the carry rule

- An item is created **with its amount** (required, $0 allowed), in one transaction: insert the type, then run
  `setAmount` for M.
  - **M has its own set:** the item joins it.
  - **M still shows a carried set:** `setAmount` first copies that set into M, then adds the item. The other items keep
    their amounts, and "From last month" goes away on them, as it does today when one amount is edited.
  - **First item ever:** M's set is just this item.
- The next month carries the set, including the new item. If the next month already has its own set, the item shows "—"
  there until it's typed.
- **`setAmount`'s copy changes:** when it copies a set into month M, it skips items with `end_month < M`. An item with
  `end_month = M` is copied but stays hidden. So editing another item in the month you removed one from doesn't lose its
  amount, and Undo brings it back. Later months never get a removed item.

### 2.6 Writes: locking and retries

- **One lock for every Bills write.** Each transaction starts with `SELECT … FROM users WHERE id = {owner} FOR UPDATE`,
  the row family changes also lock first. It covers create, rename, label tie, `newLabelName`, clear, remove,
  restore, `setAmount` and `removeAmount`. Checks run after the lock.
- `newLabelName` inserts with `ON CONFLICT (user_id, lower(name)) DO NOTHING`, then reads the label `FOR UPDATE`, because
  `POST /v1/labels` and label deletes don't take the Bills lock.
- **Create is idempotent.** The repo has no create-with-client-id pattern (labels, goals and goal entries all get server
  ids), so this adds one. The client sends a random `createId`, saved on the type with `UNIQUE (user_id, create_id)`.
  `user_id` is the family's data owner, so it's unique per household, whoever adds the card.
  - Same `createId` again: 200 with the card and month as they are. Nothing is written again, amount included.
  - An old import made permanent stores the new `createId`, so its retry also gets 200.
  - `duplicate_name` is only for a different `createId`.
- **Client:** Add is disabled while its request is in flight, so a double tap sends one. A failure with no answer is
  retried once with the same `createId`, then the month is refetched: if the card is there, it stays. Otherwise it rolls
  back, and the next tap on that suggestion (or the still-open sheet) reuses the `createId`.

### 2.7 Suggestions

- **The server owns the list, the matching and the months.** In Matt's order: `electricity` Electricity, `water`
  Water/Sewer, `gas` Gas, `internet` Internet, `tv` TV, `phone` Phone, `trash` Trash, `insurance` Insurance.
- For this month and the next, `suggestions` holds those that aren't hidden and don't match a card that's live and
  permanent. **For any other month it's empty.** "This month" comes from the client's `today`, if it's
  within 2 days of the server's date, else from the server's. `UpcomingService.today(param)` already does this and is
  public, but it needs that service's clock. Move it to a top-level `clientToday(param, clock)` that both use.
- Match on whole words, ignoring case: electric, electricity · water, sewer · gas · internet, wifi · tv, cable · phone,
  mobile · trash, waste, garbage · insurance. So "Electric" already covers Electricity.
- Adding a suggestion also marks it hidden, so removing the card later doesn't bring the suggestion back.
- Clients draw whatever `suggestions` holds and have no month rule.

## 3. Screens and sheets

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
HelperText            "Money you set aside, like a mortgage or a minimum balance."   (only with no items)
QsSecondaryButton     + Add withholding                 (full width)
Label row             Balance before (ⓘ)
QsTextField           showLabel = false; placeholder, helper and save behavior unchanged
MonthMath             unchanged
```

- **Section header:** `SectionTotal` gains a `QsIconButton(QsIcons.Info, tint = muted)`, a 48dp target. The title and
  total stay one merged TalkBack heading; the button is its own stop.
- **Suggested card:** `QsCard(dashed = true)`, the same width as a bill card, 104dp tall. Top row: the icon and name
  in today's style, 12dp in, and a 48dp `QsIconButton(QsIcons.Close, muted)` at the end. Below it, centered:
  `QsSecondaryButton("Add", icon = Plus, size = Small)`. It's taller than a bill card (83dp) so the two 48dp targets
  never overlap, even at 360dp wide.
- `iconFor` gains "tv" and "cable" → new `FeatureIcons.Tv`. Web cards have no icons today and stay that way.
- **"Hide all"** is accent text with a 48dp target, at the opposite end from the muted heading. The two are separate
  TalkBack stops. At 150% it moves under the heading.
- **A bill's second line with no amount [F5, F21]:** "No label yet" without a label, "Nothing posted" with one. A typed
  amount keeps today's "Not posted yet". The words tell them apart, so color isn't needed.
- **Undo snackbars** use each app's shared one, above the bottom bar and any sheet, and are announced. Android shows them
  for 10 seconds (`SnackbarDuration.Long`, longer when the user's accessibility settings ask) and web for 8, as today.
  iOS shows 6 today, so Bills passes 8.
- **No cards and no suggestions [F8]:** `EmptyState("No bills yet", …, actionLabel = "Add a bill")` replaces the grid
  and the add button. Withholding and Balance before still show below.

### 3.2 Walkthrough [F1, F22]

`FeatureSheet` "How to use Bills": one scrollable sheet with four steps, not pages, so it's one tap to finish and
nothing hides behind a swipe. Each step is an `IconTile` (Plus, Tag, Note, Savings), a title and one or two lines.
`QsPrimaryButton` "Got it" is in the sheet's pinned `footer`; the steps scroll above it at any text size.

- **Behind it:** the skeleton shows first, with no sheet. Once the month has loaded, the sheet opens over the real
  screen, dimmed: the eight suggestions for a new household, or the cards for an existing one. If the load fails, the
  error shows and the sheet waits for a load that works.
- Opens when the Bills month has loaded, `me.seenGuides` has loaded without `bills`, and no other sheet is open.
- Got it, ×, swipe and Back all mark it seen: locally at once, then `PUT /v1/me/guides/bills`. If that fails, it stays
  closed for this session and may show once more next time. No error is shown.
- Existing users, Matt included, see it once.

### 3.3 Card sheet, just added [F3, F4]

The same `BillSheet`, in a setup state used only right after Add. The keyboard stays down.

```
FeatureSheet          title "Electricity", subtitle "Added to your bills"
Text (small)          "Pick a label to track this bill. When a transaction with that label posts, its amount fills in the card."
QsPrimaryButton       Create "Bill: Electricity"          (loadingText "Creating…")
SectionHeader         Or use a label you have             (only if there are labels)
PickerList            Bill: Phone (disabled, subtitle "Fills in Phone", lock icon + "In use")
                      Bill: Cable (subtitle "Was on Cable. Cable keeps its earlier months.")  [F23]
                      Car · Kids · Utilities
  footer              NavigationRow(accent, Plus) "New label…"
footer                QsSecondaryButton "Not now"
```

- Choosing a label saves it and closes the sheet, with a snackbar [F5]. To type an amount, tap the card: today's sheet.
- **New label…** opens the existing new-label sheet (name field, "Add label"), prefilled with "Bill: Electricity".
- In `LabelPickerSheet`, a card that has a label gets a `HelperText` on top: "Changing the label changes earlier months too."
- The label list is one composable, `BillLabelChoices`. `LabelPickerSheet` uses it too, with "None" first, so the Label
  row on any card gets Create and the in-use rows.

### 3.4 Card sheet, later [F10]

Today's sheet, with these changes:
- The Label card becomes a `QsListCard` of two rows: **Name** (trailing "Electricity") and **Label** (as today), with the
  label help under it. Withholding has Name only.
- **Remove is last, in a `QsListCard` of its own** 24dp below: "Remove from December 2026 on", subtitle "Earlier months
  stay. Charges from December 2026 on won't count here.", `QsIcons.Trash`, ink, no chevron. Withholding's
  subtitle is just "Earlier months stay."
- A removed card, opened from one of its months, has none of these rows. Its subtitle is "Removed from December 2026 on".
- With no amount in any of the 12 months (also a card added again after a removal), "No amounts yet" replaces the empty chart and stats.
- **Name** opens a sheet "Rename Electricity": `QsTextField` prefilled, `QsPrimaryButton` "Save". The label isn't renamed.
- **Remove** closes the sheet and shows the Undo snackbar [F11]. No confirm dialog.

### 3.5 Add a bill, Add withholding [F6, F7]

- **Add a bill:** `QsTextField` "Bill name" (focused, placeholder "e.g. Lawn care"), footer `QsPrimaryButton` "Add bill".
  On success the sheet becomes §3.3 for the new card.
- **Add withholding:** `QsTextField` "Name" (focused, placeholder "e.g. Mortgage", IME Next), `QsTextField` "Amount for
  December 2026" ($, numeric), helper "Next month starts from this amount until you change it.", footer
  `QsPrimaryButton` "Add". Closes on success.

### 3.6 Hints [F12]

`FeatureSheet` with short `Text` paragraphs; copy in §5. The Bill cards hint also has `NavigationRow` **How to use
Bills**, and **Show suggestions again** when some are hidden and don't match a card.

### 3.7 Components

No new components. Small additions: `OptionRow(enabled = false, trailing = "In use")` (muted text at full
opacity with `QsIcons.Lock`, no click, TalkBack "dimmed") and the `Tv` icon.

## 4. States

| State | What happens |
|---|---|
| Loading / load error | Unchanged: `SkeletonList`; `ErrorState` with `AppError.readMessage`. The walkthrough waits for the load |
| First visit [F1, F2] | Walkthrough, then eight suggestions, Add a bill, empty Withholding, Balance before |
| Some added [F5] | Real cards first in the order added, then the remaining suggestions |
| All hidden [F8] | No "Suggested" row. No cards either: `EmptyState` with "Add a bill" |
| Imported cards [F9] | Same cards as today, plus ⓘ and the add buttons. No suggestions |
| Add from a suggestion | **Optimistic:** the card appears and the sheet opens at once. A label tapped before the server answers waits for the new id under "Creating…" |
| Double tap, or a lost response | One card, no error (§2.6) |
| Add fails or offline [F13] | After the one retry: the card goes, the suggestion comes back, the sheet closes, snackbar `.message` |
| Already added by family | 409 `duplicate_name`: same rollback, then refetch; snackbar "You already have a card called Electricity." |
| Typed adds and rename | Not optimistic: the button shows "Adding…" or "Saving…". 409 shows under the field [F6]; other errors are a snackbar, and the text stays |
| Label step fails after the card was added [F14] | The card stays. The sheet stays open with the button ready again; snackbar `.message`. Closing is safe: the card reads "No label yet", and its Label row offers the same choices |
| Label in use | Row disabled, with a lock icon and "In use" [F4]. A race gets 409 and a snackbar, and the list refetches |
| Hide / Hide all / Remove | Optimistic with Undo; roll back with `.message` on failure |
| Past month, locked [F15] | No suggestions, add buttons, Remove or amount fields. Name, Label and the chart stay, as Label does today. ⓘ stays on the two sections; Balance before's field and its ⓘ are hidden, as the field is today |
| Past month, unlocked | Add buttons and Remove appear, and act from that month on. Still no suggestions |
| Past month with no cards | `EmptyState` "No bills in October 2026", no action, then the lock |
| Roles | Owner and member see and do the same |
| 150% text [F18, F19] | One card per row, as today. The section total moves under its title when they don't fit on one line. Buttons wrap their text; nothing is cut off |

## 5. Copy

Fixed strings go in `strings_bills.xml`, iOS and web `BILLS`. Text built from names, months or state goes in shared
`BillsDisplay`, ported to web.

| Where | Text |
|---|---|
| Section rows and buttons | Suggested · Hide all · Add · Add a bill · Add withholding |
| Withholding, no items | Money you set aside, like a mortgage or a minimum balance. |
| Empty | **No bills yet** / Add one to track what you pay each month. · **No bills in October 2026** / Nothing was tracked that month. |
| Card's second line (bill, no amount) | No label yet · Nothing posted |
| Setup sheet | Added to your bills · Pick a label to track this bill. When a transaction with that label posts, its amount fills in the card. · Create "Bill: Electricity" · Use "Bill: Electricity" · Creating… · Or use a label you have · In use · Fills in Phone · Was on Cable. Cable keeps its earlier months. · New label… · Not now |
| Label picker, card has a label | Changing the label changes earlier months too. |
| Snackbar, label created | Electricity added. Now put "Bill: Electricity" on its transactions. |
| Snackbar, label picked | Electricity now fills in from "Utilities". · TV fills in from "Bill: Cable", starting December 2026. (taken from an old card) |
| Adding a name again | Back, with its earlier months (old import) · New card. Earlier months stay on the old one. (after a removal) |
| Other snackbars (Undo) | TV suggestion hidden. · Suggestions hidden. · Electricity removed from December 2026 on. |
| Add a bill | Add a bill · Bill name · e.g. Lawn care · Add bill · Adding… |
| Add withholding | Add withholding · Name · e.g. Mortgage · Amount for December 2026 · Next month starts from this amount until you change it. · Add · Adding… |
| Card sheet | Name · Label · Remove from December 2026 on · Earlier months stay. Charges from December 2026 on won't count here. · Removed from December 2026 on · No amounts yet |
| Rename | Rename Electricity · Name · Save · Saving… |
| Label help (replaces today's) | Posted transactions with this label fill in this card and replace an amount you typed. Imported amounts stay. |
| Field errors | Enter a name, up to 60 characters. · Enter an amount, like 835.19 |
| Server errors (`message`) | You already have a card called Electricity. · An older card is called Electricity. Pick another name, or add Electricity to bring it back. (rename only) · "Bill: Phone" already fills in Phone. Pick another label. · Gas is on your bills until January 2027. Add it again from that month on. · Can't undo. Electricity is on your bills again. · Can't undo. "Bill: Electricity" now fills in Power. · This card was removed, so its name and label can't change. |

**Walkthrough: How to use Bills**
1. **Add your bills.** Tap Add on a suggestion, or add your own. Each bill keeps its card every month until you remove it.
2. **Give each bill a label.** When a transaction with that label posts, its amount fills in the card. Add the label to
   transactions by hand, or make a rule that does it.
3. **Type an amount while you wait.** Tap a card and enter what you're paying. The posted transaction replaces it.
4. **See what's left.** Add money you set aside under Withholding, then enter your balance before bills. Left is the rest.

Then "For help later, tap the info button next to a section." and **Got it**.

**Hints**
- **Bill cards.** A card shows one bill's amount for the month. It stays every month until you remove it. / When
  transactions with the card's label post, the card shows their total and a check. / Until then, you can type what
  you're paying. The posted amount replaces it. / Tap a card to see its last 12 months, or to rename or remove it.
  Rows: How to use Bills · Show suggestions again.
- **Withholding.** Money you set aside from this account for later in the month, like a mortgage or a minimum
  balance. / You type each amount. Next month starts from the same amounts until you change them. / Labels and
  transactions never change withholding.
- **Balance before.** Your account balance before this month's bills come out. You type it; it isn't read from your
  bank. / Left is Balance before, minus Bills, minus Withholding. / Each month has its own. Clear it to hide the math.

## 6. Color and accessibility

- Ink and muted text, hairlines, accent for primary buttons and "New label…". Suggested = dashed border **and** the
  word "Suggested" **and** an Add button, never color alone. Warning stays on a Left below $0. No danger or success color.
- All targets ≥ 48dp, including ⓘ and ×. All text pairs are existing tokens, ≥ 4.5:1 in both themes.
- **TalkBack / VoiceOver labels:** "Add Electricity" · "Hide Electricity suggestion" · "Hide all suggestions" · "About
  bill cards" · "About withholding" · "About balance before" · in-use label: "Bill: Phone, in use, fills in Phone, dimmed".
- "Suggested" is a heading. Walkthrough steps read as one stop each, starting "Step 1 of 4".
- **Focus:** after Add, it moves to the sheet's title; when the sheet closes, to the new card. After hiding a
  suggestion, to the next one, else Add a bill. Snackbars are announced.

## 7. Platforms

- **Android:** as above. **iOS:** the same layout with its design-system twins, one sheet swapping its content (no
  sheet over a sheet), and Dynamic Type AX sizes stack as at 150%.
- **Web [F20]:** the suggestions use the same auto-fill grid, so desktop shows five across. Sheets are the existing
  `Sheet` (dialog on desktop). In the card `<li>`, Add and × are sibling buttons. Add buttons are content-width on
  desktop. Enter submits the add forms; Esc closes and counts as "seen" for the walkthrough.

**Where logic lives**

| Place | What |
|---|---|
| Backend | Visibility, adding a name again, which months a label counts for, the suggestion list with its matching and months, totals |
| Shared | Suggestion key to icon, suggested label name, card second lines, snackbar and month strings, whether add and remove show for a lock, walkthrough trigger, `createId` and its retry |
| Web | TS port of the shared display logic, checked against `golden/bills.json` |

## 8. Data, API, migration

None of this exists yet, except where noted.

**`V31__bills_setup.sql`** (V30 is the highest today)
- `bill_types`: add nullable `start_month`, `end_month`, `label_from` (first of month) and `create_id uuid`, with `UNIQUE
  (user_id, create_id)`, `CHECK (start_month < end_month)` and `CHECK (label_from < end_month)`. A `label_from` left
  behind when a label is deleted means nothing, and the next pick sets it.
- **Names:** drop V13's `UNIQUE (user_id, name)`; add `UNIQUE INDEX … (user_id, name) WHERE end_month IS NULL`. The check
  without case runs under the lock (§2.6), because old imports could already differ only by case.
- **No label backfill:** `label_from` starts NULL, so every label counts exactly as today. `label_id` keeps its meaning,
  so the old server revision keeps working during the deploy.
- Backfill `start_month` with §2.1's rule for the migration's month and the one before. Bills: an entry, or a posted
  labeled transaction on a shown account. Withholding: an entry in L(M) or L(M-1).
- The migration's month is `coalesce(nullif(current_setting('qualityspend.migration_today', true), '')::date, (now() AT
  TIME ZONE 'America/Chicago')::date)`, so a test can pin it. Production never sets it.
- `bill_suggestion_dismissals (owner_id → users ON DELETE CASCADE, suggestion_key text, created_at, PRIMARY KEY
  (owner_id, suggestion_key))`. Insert all eight keys for every user who has any `bill_types`.
- `person_guides (person_id → users ON DELETE CASCADE, guide text, seen_at, PRIMARY KEY (person_id, guide))`.
- **Joining a family** doesn't merge data: `FamilyService.join` deletes the joiner's own rows and they see the owner's.
  So the joiner's bill types, entries, months and hidden suggestions are deleted, and the owner's are untouched: no name
  or key can collide. Add `bill_suggestion_dismissals` to `JOINER_TABLES` and `OWNER_KEYED`. `person_guides` is the
  person's own and survives joining and leaving; `FamilyTest`'s list of user-keyed columns gets both tables.

| Endpoint | Change |
|---|---|
| `GET /v1/bills/{month}?today=` | Adds `suggestions: [{key, name}]`, `canRestoreSuggestions`, `labelUse: [{labelId, typeId, cardName, inUse}]` (`inUse` false = on an old card) and, per card, `endMonth`. All defaulted in the DTO. `today` is optional, also on the writes that return a month |
| `POST /v1/bills/{month}/types` | New. `{createId, kind, name, suggestionKey?, amountCents?}`; the amount is required for withholding and 400 for a bill. 201, or 200 for a repeated `createId`. Returns `{typeId, result: new / again / back, month: BillMonthDto}` (`result` picks the subtitle). 409 `duplicate_name`, `name_until` |
| `PATCH /v1/bill-types/{id}` | Adds `name`, `newLabelName` (create or reuse, then tie) and `month` (M in §2.4; the server's month when absent, as from old apps). 409 `duplicate_name`, `label_in_use`, `card_removed`. `labelId` and `clearLabel` unchanged |
| `POST /v1/bill-types/{id}/remove` `{month}` / `…/restore` `{month, previous}` | New. Both return the month; the first remove adds `previous`, and restore checks it (§2.1: 404, 400). Both are safe to repeat. Restore: 409 `undo_name_taken`, `undo_label_taken`. (`DELETE /v1/bills/{month}/types/{id}` already means "remove the typed amount".) |
| `POST /v1/bill-suggestions/hide` / `…/show` `{keys?}` | New. No keys = all. Idempotent; `show` is also Undo |
| `GET /v1/me` | Adds `seenGuides: [String]?` (null from an older server: don't show the walkthrough) |
| `PUT /v1/me/guides/{guide}` | New. Idempotent; only `bills` is accepted. Keyed by `ctx.personId` |

Amount writes to a removed card, for a month it isn't live in, return 404. Every new route checks ownership
(404). Update `ApiSpec`, `api/openapi.yaml`, `schema.d.ts`, and the README table.

**CONTRACT.md, Bills part:** the new "a card shows…" rule, the repository's new calls, and **`today`**: clients send their
local date (`YYYY-MM-DD`) on `GET /v1/bills/{month}` and every Bills write that returns a month. The server uses it when
it's within 2 days of its own UTC date, else its own. It only decides which months get `suggestions`. Older apps omit it.

**`import-bills.py` must change.** Its `ON CONFLICT (user_id, name)` needs the old constraint, and it finds types by name
when it ties labels and writes entries, so two cards with one name would both get them. It will look up the **oldest** card
with that name, insert only if there is none, and write by id; it skips the label if that card was removed. It's the only
code that relies on the constraint: `BillsService`'s `ON CONFLICT`s are on entries and months.

**Old apps on the new server** keep working: permanent cards arrive as normal cards with no amount, which they already
draw as "—". They see no suggestions or add buttons, and may get the `label_in_use` message. **New apps on the old server**
would show Add buttons that 404, so the backend ships first. No minimum-version bump.

## 9. Tests and snapshots

- **Backend, visibility:** §2.1 for both kinds before, at and after start and end, including withholding added in November
  seen from October's own set, and an end inside a carried set. Remove before `start_month`. Totals after a removal.
- **Backend, migration:** run V31 over seeded V30 data with the month pinned, on the last day of a month and the first of
  the next. (1) The rows it makes permanent equal those a Kotlin `shown` picks. (2) `billsTotal`, `withholdingTotal` and
  `left` are identical before and after for every month from the first entry to a year ahead. Seeds: active, finished,
  label-only, hidden-account, carried withholding, and an item missing from the latest set.
- **Backend, the invariant:** after a move, a remove, adding the name again and Undo, every month before M returns the same
  cards, amounts, totals and Left. Again with a transaction that posts late before M and one relabeled there. From M on,
  no transaction counts on two cards in a month. Also with M as an unlocked past month.
- **Backend, labels:** A ends holding L, C takes L, C clears it, B picks L (§2.4). A month with both an imported entry and
  a labeled sum still shows the imported one. A removed card doesn't block its label; a shown one does.
  A hidden import holds L and B picks L: months before M are unchanged; adding the import's name again makes a new card. Changing a shown
  card's label changes its earlier months. Existing shared labels still count. Create and tie in one step.
- **Backend, M at or before another date:** remove in and before `start_month` and `label_from`, then Undo; add a name before
  its old card's `end_month`; pick a label before its old card's `end_month`. No CHECK ever fails.
- **Backend, writes:** same `createId` twice, and for an old import made permanent; a different one gets 409. Parallel pairs end in one
  valid state: create + create, tie + tie, rename + create, remove + create, `newLabelName` + `POST /v1/labels`.
- **Backend, remove and add again:** the §2.3 example, month by month; a new card's empty chart and the old one's intact one;
  Undo restores exactly, also after another withholding item was edited that month; Undo refused when the name or label
  was taken, but not because of a label two cards already shared. A second remove returns no `previous`; restore rejects
  another household's label and bad months, and does nothing once the card's `end_month` has changed.
- **Import script:** re-run after a card was removed and added again: no new card, no change to the new one.
- **Backend, other:** suggestion matching ("Electric"; "Gasoline" isn't Gas), and an empty list outside this month and the next,
  across a month boundary; a join deletes the joiner's Bills and leaves the owner's alone; both roles; other families get 404.
- **Regression:** existing amount-precedence and carry tests pass **unedited**.
- **Shared:** copy, card second lines, label name cut at 40, optimistic add, retry and rollback; golden JSON for web.
- **View models:** label tapped before the add returns; a double tap sends one request; add fails with the sheet open; walkthrough shown once.
- **Snapshots** (light, dark, 150%): first visit, walkthrough (150% with its pinned button), setup sheet, label from an old card, some added, all hidden, imported, add a bill
  with error, add withholding, card sheet with Remove, hints, locked. iOS the same; web e2e on phone and desktop.
  Existing Bills snapshots change (ⓘ and add buttons) and are re-recorded.

## 10. Build phases (each through /review-council)

1. **B1, backend and shared:** migration, API, shared rules and fakes, docs. Deploy before any client.
2. **B2, Android.** 3. **B3, iOS.** 4. **B4, web.** Each has every flow, its snapshots and its accessibility pass.

## 11. Questions for Matt

1. **How long should suggestions stay?** Recommend: until you add or hide them, with "Hide all" for one tap.
   **Fallback, first visit only:** when someone leaves Bills after first seeing suggestions, the app calls
   `POST /v1/bill-suggestions/hide` with no keys, for the household. "Hide all" goes; × and "Show suggestions again" stay.
   That's one client trigger and its test. The migration and API don't change.
2. **Should your own Bills page show suggestions?** Recommend no: your visible cards stay and become permanent, old
   ones stay hidden, and "Show suggestions again" is in the Bill cards hint.
3. **Is one label per card OK?** Today two cards can share a label, and its transactions count twice. Recommend
   blocking that for new picks.
4. **Is the walkthrough one sheet or several pages?** Recommend one sheet with four steps: one tap instead of four.
5. **Should a card you add again pick up its old history?** Recommend no for now: it starts with an empty chart, and the
   old card keeps its months. Joining the two charts can come later without a data change.
