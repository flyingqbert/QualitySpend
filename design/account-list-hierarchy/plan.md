# Account list hierarchy: design plan (rev 3)

Status: Matt chose option B (Dec 30, 2026). Rev 3, passed the design council (SE 9, UX 9.5, Arch 9). Built on Android, web and iOS; web and Play 347 deployed Dec 30, 2026, iOS waits on G1. Mockups: `design/account-list-hierarchy/mockups.html` (1px = 1dp).
Scope: Accounts › "Accounts in QualitySpend" on Android, iOS and web. Replaces the header styling in
`design/account-group-headers/plan.md`, which shipped on Android and web and proved too subtle.

**Decided by Matt (not reopened): option B, a card per group.** Also decided: no group total, the type line stays. The
review council had picked A2 (rev 2, commit 349fe1f5); rev 3 specifies B in its place.

Unchanged: the groups (all five in `AccountGroup`: Cards and loans, Checking and savings, 529 plans, Retirement,
Other), their order, titles and counts, what each row says, what a tap does, which groups each device keeps closed.

## 1. Goal and flows

Find the row that opens and closes a group at a glance, and see which accounts belong to it.

| Flow | Taps |
|---|---|
| Scan balances by group | 0 (unchanged) |
| Open or close a group | 1, anywhere on the header (unchanged) |
| Open an account's settings | 1, anywhere on the row (unchanged) |

**Why today is hard to read.** Header and rows share the same white, the same left edge and the same line width; the
header's muted chevron sits almost in the rows' chevron column. Only the font and 16dp of space differ.

## 2. Options

Heights are measured from the mockups: same data, two groups open, 393dp phone, 100% / 150% font. Today keeps
Android's equal-height rows; every option uses natural row heights.

| Option | Finding the header | Clutter | Height | 150% font | Dark | Effort |
|---|---|---|---|---|---|---|
| Today | Weak | Header and row chevrons look alike | 660 / 1139 | Fine | Weak | None |
| A. Header band, lines between rows | Strong: the only full-width bars | Less, but row lines still compete with the band's | 612 / 1015 | Fine | Strong | Small |
| A2. Header band, no lines between rows | Strongest without a total: every line belongs to a header | Least of the band options | 612 / 1047 | Good with 16dp row padding, but rows are hardest to tell apart here | Strong | Small |
| **B. A card per group (chosen)** | Strong: always the top of a card | More borders and gaps; the card title floats | 619 / 1007 | Fine | Strong | Medium: new screen structure on 3 platforms |
| C. Leading chevron, indented rows | Medium: still white on white | Calm, but 26dp less room cuts off "set aside" | 610 / 1039 | Worst: names wrap sooner | Medium | Medium |
| D. Quieter rows, group total | Weak: a bold amount makes the header more like a row | Least | 617 / 1080 | 3-line header | Weak | Medium: new shared total |
| E. Band, leading chevron, total | Strong | Bold totals compete with balances | 647 / 1110 | 3-line header | Strong | Large |

## 3. The design

The section is no longer one card. It is a title on the ground, one card per group, then the Manage button.

```
 [ banks card ]
                                            24
  Accounts in QualitySpend                  title block on the ground, 4 in from the cards' edges
  5 of 5 accounts active
                                            12
┌ Cards and loans          2 accounts ⌃ ┐   header = the card's top row, 52 min
├───────────────────────────────────────┤   full-width hairline above every account
│ Auto loan ••2210          $8,940.00  >│
│ Auto loan                             │
├───────────────────────────────────────┤
│ BCU Visa Signature ••4417   $412.38  >│
└───────────────────────────────────────┘
                                            12
┌ 529 plans                 1 account ⌄ ┐   closed: a card with only its header
└───────────────────────────────────────┘
                                            12
[ Manage Plaid accounts                 ]
                                            24
[ + Link another account                ]
```

### 3.1 Values (all platforms)

| Part | Value |
|---|---|
| Title | Android and iOS: `cardTitle` (Space Grotesk 600, 17), `ink`. Web: its muted section title, unchanged |
| "Active" line | Android `label` in `ink`, iOS `caption` in `muted`, both as today. Web: `caption` in `muted`, so it doesn't outrank the muted title above it |
| Group card | The existing list card: `surface`, 1px hairline border, radius 12, no padding |
| Header | 52 min height, padding start 16, end 12, top and bottom 8, content centered |
| Header text | Title `groupTitle` (Space Grotesk 600, 15) `ink`, wraps; count `caption` `muted` |
| Header chevron | 18, `muted`, down closed, up open. Not `ink`: the header's place at the top of a card now does that work |
| Rows | Natural height: 12 above and below. Start 16; end 12 with a chevron or Eye, 16 without. Padding is inside the tap area |
| Gaps | 12 inside the section, 24 above the title and below the section's last item |

**Row padding stays 12 at 150% too.** Rev 2 raised it to 16 for stacked rows because A2 had no lines. B has them.

### 3.2 Lines

One rule: **a full-width hairline above every account that isn't the first thing in its card.** So there is one under an
open header, one between accounts, none under a closed header, and none at a card's bottom edge. The header component
never draws a line; the card's contents do.

### 3.3 Standing apart from the neighbors

The title floats, so spacing has to say which cards belong to it. Gaps inside the section are 12; the gaps to the
banks card above and to whatever follows are 24, the same extra space the Delete account card already uses.

- Owner, Android and iOS: Manage, 24, "Link another account" with its note, 12, Settings (as today).
- Family member, Android and iOS: last group card, 12, the "Matt manages…" note, 24, Settings.
- Web: sections are already 24 apart, each with its own title.

### 3.4 Opening and closing

Instant on every platform, as today and as the banks card and Signed-in devices do. No animation, so nothing is needed
for reduced motion, and a balance alert's scroll never aims at a card that is still growing. The header stays where it
was tapped; everything below it moves.

## 4. Build spec

### 4.1 Android

- **`AccountBalanceRow.kt`:** `AccountsInQualitySpendCard` becomes `AccountsInQualitySpendSection` (it isn't a card
  now; same parameters). It is a `Column(modifier, spacedBy(12.dp))`:
  1. title block: today's merged `Column` with `heading()` on the title, plus `padding(horizontal = 4.dp)`;
  2. per group, inside `key(g.key)`: `QsListCard { ExpandableNavigationRow(…, groupHeading = true) { g.rows.forEach { QsDivider(); row(it) } } }`;
  3. or, with no groups and at least one account, the existing `QsListCard(items) { row(it) }`, which already draws the
     lines between rows;
  4. `QsSecondaryButton` for Manage, full width, when `onManage` isn't null.
- **`AccountBalanceRow`** picks its own padding, applied after `clickable`; no new parameter:
  `padding(start = 16.dp, end = if (onClick != null || item.peekable) 12.dp else 16.dp)`, 12dp vertical as now. Delete
  the invisible height stand-in, the outer `Box` it needs, and the "Every row is the same height" KDoc.
- **`Rows.kt`, `ExpandableNavigationRow`:** `groupHeading` stays. Its 16dp top padding becomes 8dp top and bottom; delete
  `titleWraps`, which only made up for the missing bottom padding. 52dp minimum, `groupTitle`, `heading()` and the
  count under the title at 1.5× are unchanged. Drop the caller's `contentPadding` override: the default is 16 / 12.
- **`AccountsScreen.kt`:** the screen is a `Column` with `verticalScroll`, not a `LazyColumn`, so the group cards are
  plain children of the section, not list items. Keep it that way. Pass the section `Modifier.padding(top = 12.dp)`,
  and give 12dp more on top of `LinkAnotherAccount`, or of `SettingsCard` for a member with banks. A new
  `modifier` parameter on `LinkAnotherAccount` / `SettingsCard` is enough.
- **Balance alert:** works unchanged. The view model opens the group, and with no lazy list the row is composed, so its
  `BringIntoViewRequester` and TalkBack focus find it inside the card.
- **Catalog:** `CatalogGroupHeadings` puts three headings in one `QsListCard`. Make it three cards, 12dp apart, with
  `QsDivider()` above each row and none between headings.

### 4.2 iOS

iOS never got the last round: its header is Inter 14 (`labelStrong`), its count is body size, and its chevron sits 8pt
right of the rows' chevrons. This fixes that too.

- **`AccountsScreen.swift`:** `AccountsInAppCard` becomes `AccountsInAppSection`, a
  `VStack(alignment: .leading, spacing: QsSpacing.m)`: the title block with `.padding(.horizontal, QsSpacing.xs)`, one
  `QsListCard` per group (or one for the flat list, only if it has rows), then the Manage button without its padding.
  The button keeps its gear and its "…, 5 of 5 active" label.
- `rows(_:)` takes whether a header sits above it. With a header, `QsDivider()` before every row; without, before every
  row but the first. The divider loses its 16pt inset.
- **`Rows.swift`, `ExpandableRow`, `groupHeading: true`:** `QsType.groupTitle`, count in `QsType.caption`, trailing
  padding `QsSpacing.m`, 52pt minimum. At `typeSize.isAccessibilitySize` the count goes under the title and the chevron
  stays on the first line. Fix the doc comment. The other callers (Retirement, Upcoming, devices) don't pass it.
- `AccountBalanceRow` already has the right padding and natural height.
- **Spacing:** `.padding(.top, QsSpacing.m)` on the section, and on `linkAnother`, or on `SettingsCard` for a member with
  banks: the Delete account card's pattern.
- **Clipping: none needed.** `QsListCard` doesn't clip, but nothing here paints to its corners: the header has no fill
  and `QsPressStyle` only fades. The border is drawn above the content, so it stays whole.
- **Balance alert:** the screen is a `VStack`, not lazy. Rows keep their `accountRowId` and the focus binding, so
  `scrollTo` and VoiceOver focus still work. Pass both into every card.
- **Catalog:** `CatalogScreen.swift` has no `ExpandableRow`, so there is nothing to change.

### 4.3 Web

- **Where things go:** `Section title="Accounts in QualitySpend"` keeps its `h2`. The "active" line sits right under it,
  on the ground, above the first card. Manage follows the last card, full width of the column, on the ground. Desktop is
  the same inside the left column (588px); the Banks and Settings titles at the top still line up, since this is the
  left column's second section.
- **`Section.tsx`:** new optional `description?: string`, drawn under the `h2` in one header block (`h2` with no bottom
  margin, then `<p className={styles.caption}>`, 2px apart, 4px below the block). Without it, the markup and spacing are
  exactly as now, so no other section moves.
- **`Banks.tsx`:** the `Card` goes. Inside the section, `<div className={styles.groups}>` (flex column, `gap: var(--s-3)`)
  holds, per group, `<ListCard><NavigationRow heading={3} … /><ul hidden={!open}>…</ul></ListCard>`; or, flat,
  `<ListCard as="ul">` with the rows; then the Manage `Button`, inside `.groups` too so it sits 12px below the last card. Keep the `id`, `aria-controls` and `aria-label`s.
- **Lines come from `ListCard`:** `.list > * + *` already draws the one under an open header (a hidden `ul` draws
  nothing). Lines between rows come from `.balanceList > li + li { border-top: … }`, for grouped **and** flat lists: a
  member's row is `li.balanceRow`, whose `border: 0` has the same specificity as `.list > * + *`, so CSS order could
  erase the line (`Goals.module.css` line 14 records this trap).
- **`AccountsScreen.module.css`:** delete `.inApp`, `.summary`, `.group`, `.groupHeader`, `.groupList` and their rules.
  `.balanceList` becomes `list-style: none; margin: 0; padding: 0` with no borders of its own. That removes the leftover
  12px bottom margins, which the flex gap replaces.
- **`.balanceRow`:** `padding: var(--s-3) var(--s-3) var(--s-3) var(--s-4)`; end `var(--s-4)` on a `.staticRow` without
  an Eye. `.rowEye` moves in by the same 12px: `calc(18px + var(--s-2) + var(--s-3))`, and `var(--s-3)` in a `.staticRow`.
- **`NavigationRow.module.css`, `.groupHeading`:** `padding-block: var(--s-2)`. Delete `.padEnd` and `useTitleWraps`.
  `--group-row-min-h` stays 3.25rem; fix the token comment ("16 of it above the title").
- **Focus rings:** `ListCard` clips, which would cut off the global ring (2px outside). Header: `NavigationRow` already
  insets it and rounds it to the card. Add the same to `.balanceRow:focus-visible`:
  `outline-offset: -2px; border-radius: var(--r-card)`. Rounded, not square: square corners would be clipped on a card's
  last row.
- Header hover is `NavigationRow`'s own 4% ink; the card clips it to its corners.
- **Catalog** (`page.catalog.tsx`): each group in its own `ListCard`. Drop only the outer `div`; keep the element with
  `id="catalog-group-cards"` around the rows (`aria-controls` points to it) and draw the row lines inside it.

### 4.4 Shared

No change. No new data, fields or endpoints.

### 4.5 Edges and corners

| Row | Android ripple | Web hover and focus | iOS press |
|---|---|---|---|
| Header, open (first in the card) | Clipped to the top corners by `QsCard` | Clipped fill; rounded inset ring | Fades |
| Header, closed (only row) | Clipped to all four corners | Same | Fades |
| Account in the middle | Edge to edge | Title underlines; rounded inset ring | Fades |
| Last account | Clipped to the bottom corners | Rounded inset ring, whole | Fades |

## 5. States

| State | What shows |
|---|---|
| All open, mixed | As in §3 |
| All closed | One 52dp card per group, 12 apart |
| One kind of account (`accountGroups == null`) | Title block, one card with every account and no header, Manage |
| Family member | No Manage; the owner note follows the last card. Rows they can't open have no chevron and no press |
| No account to list | No empty card: title block and Manage only. The server keeps at least one account on, so this is a guard |
| Bank needs re-auth | No change here: the warning stays in the banks card. Rows keep their last balance |
| Syncing | No change here; balances update in place |
| Loading, error, no banks | Unchanged: the whole section, title included, isn't shown |
| No balance, over limit, below $0 free to spend | Row content unchanged; a warning keeps its icon or words |
| Long account name | One line with "…" at 100%, two lines at 150%, as today |
| Long group title | Wraps inside the header's 8dp padding |
| Hide balances | Headers hold no money, so nothing to mask. The Eye stays before the chevron. Android and iOS stack these rows at every text size; web stacks only at large text |
| Peeking a balance | At 100% the row keeps its height. At 150% a real amount can wrap where "$••••" didn't, so the row may grow a line. Accepted: it can today too |
| Balance alert opens an account | Its group opens, then its row scrolls into view and takes screen reader focus |
| 150% font | Count under the title, chevron on line 1; header about 73dp |
| Offline | Opening and closing is local; nothing to roll back |

## 6. Copy, color and accessibility

- **Copy:** no new or changed strings.
- **Colors:** `ground`, `surface`, `ink`, `muted`, `hairline`. Text now on the ground: `ink` 16.4:1 light, 15.8:1 dark;
  `muted` 6.7:1 and 7.7:1.
- **Not color alone:** a header is the top of a card, in its own typeface, with a count and an up/down chevron. Open or
  closed is the chevron, the rows and the spoken state.
- **Semantics:** the section title is a heading, then each group is a heading and a button: "Cards and loans, 2 accounts,
  Expanded", action "Collapse". Web keeps region › `h2` › `h3 > button[aria-expanded][aria-controls]`, and the "active"
  line reads right after the `h2`. Order: title, groups, Manage.
- **Targets:** header 52dp, full card width; account rows are taller.
- **Web focus ring:** `accent`, 6.8:1 light and 7.6:1 dark on `surface`.

## 7. Docs (updated in the same commit as each platform's code)

- **Android:** `android/ARCHITECTURE.md`, the `groupHeading` rule (about lines 166-172). New rule: a group heading is the
  **top row of its own `QsListCard`**, 52dp with 8dp above and below; the caller draws a full-width hairline above every
  row under it; related group cards sit 12dp apart under a title on the ground. Also the KDocs in `Rows.kt` and the
  catalog.
- **Web:** `web/PLAN.md` (about lines 153-158), the same rule with `ListCard` drawing the lines, plus the inset, rounded
  focus ring for full-width buttons in a `ListCard`. Also the comments in `NavigationRow` and `tokens.css`, and
  `Section`'s `description`.
- **iOS:** `ios/README.md` if it describes the card; the `groupHeading` comment in `Rows.swift`.
- `design/account-group-headers/plan.md` is already marked superseded; repoint the references to it in
  `android/ARCHITECTURE.md` (line 166) and `web/PLAN.md` to this plan.

## 8. Tests and snapshots

### Android (Paparazzi)

Re-record, then let `verifyPaparazziDebug` name anything missed:

| Class | Snapshots |
|---|---|
| `AccountsSnapshotTest` | `accounts`, `accounts_balances`, `accounts_groups`, `accounts_single_group`, `accounts_set_aside`, `accounts_set_aside_over`, `accounts_set_aside_not_in_overview`, `accounts_whole`, `accounts_in_shell`, `accounts_syncing`, `accounts_devices`, `accounts_notifications_off` |
| `AccountsHiddenSnapshotTest` | `accounts_hidden`, `accounts_hidden_rows`, `accounts_hidden_peek`, `accounts_hidden_stale` |
| `ConnectedBanksSnapshotTest` | `accounts_banks_collapsed`, `_expanded`, `_reauth`, `_member_reauth`, `_bank_checked`, `_syncing` |
| `BankLogosSnapshotTest` | `accounts_single_logo`, `accounts_expanded_logos`, `accounts_pinned_logo` |
| `FamilySnapshotTest` | `family_accounts_member` |
| `DesignSystemSnapshotTest` | `ds_expandable_group_heading` |

- New: `accounts_groups_collapsed` (all closed; light, dark, font150) and `accounts_groups_member` (no Manage, last group
  closed; light, dark).
- `AccountsSnapshotTest.balances` says every row is the same height; reword it.
- `AccountBalanceRowPeekTest` stays green. Add: at 100% a row is the same height masked and peeked.

### Web

- Re-record, for phone and desktop in light, dark and font150: `accounts-*`, `accounts-hidden-*`
  (`accounts.spec.ts`), `accounts-member-*` (`family.spec.ts`), `catalog-*` (`catalog.spec.ts`). Here `accounts-*` means
  `accounts-{phone,desktop}-{light,dark,font150}.png`; the sheets, panels and Banks-only shots shouldn't change.
- New: `accounts-groups-*`, the section with two groups open and one closed.
- New: keyboard focus on a header, on a card's last account and on a closed header, light and dark: the ring shows whole
  (`accounts-groups-focus-{header,last-row,closed}-{light,dark}.png`).
- Unit: the "active" line is inside the "Accounts in QualitySpend" region; a member's region has no Manage; one kind of
  account gives one list and no `h3`. Existing axe, overflow, `h3` and `controls.test.tsx` checks stay.

### iOS

- Re-record in `AccountsSnapshotTests`: `accounts`, `accounts_banks_open`, `accounts_bank_checked`, `accounts_one_bank`,
  `accounts_hidden`; plus any other `AccountsContent` snapshot that shows the section.
- New: `accounts_groups` with one group closed (light, dark, ax1) and `accounts_groups_member` with the last group closed
  (light, dark).

### By hand

On a phone in light theme: find each header at arm's length, open and close the last group, and open a balance alert for
an account in a closed group. With every group closed, check that Manage doesn't look like one more group. If headers
aren't easy to find, the fallback is an `ink` header chevron.

## 9. Phases

Each is one commit with its docs, tests and snapshots, and can ship alone.

1. **Android** (§4.1).
2. **Web** (§4.3).
3. **iOS** (§4.2). Reaches a phone only after gate G1.

## 10. Open questions for Matt

None.
