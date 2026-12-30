# Account list hierarchy: design plan (rev 2)

Status: plan, not built. Rev 2, passed the design council (SE 9, UX 9.5, Arch 9). Mockups: `design/account-list-hierarchy/mockups.html` (1px = 1dp).
Scope: Accounts › "Accounts in QualitySpend" on Android, iOS and web. Replaces the header styling in
`design/account-group-headers/plan.md`, which shipped on Android and web and proved too subtle.

Rev 2: natural row heights and no lines between grouped rows are now part of the pick (**A2**); iOS clipping, web focus
rings and the docs to update are specified.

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
| **A2. Header band, no lines between rows** | Strongest without a total: every line belongs to a header | Least of the band options | 612 / 1047 | Good with 16dp row padding, but rows are hardest to tell apart here | Strong | Small |
| B. A card per group | Strong: always the top of a card | More borders and gaps; the card title floats | 619 / 1007 | Fine | Strong | Medium: new screen structure on 3 platforms |
| C. Leading chevron, indented rows | Medium: still white on white | Calm, but 26dp less room cuts off "set aside" | 610 / 1039 | Worst: names wrap sooner | Medium | Medium |
| D. Quieter rows, group total | Weak: a bold amount makes the header more like a row | Least | 617 / 1080 | 3-line header | Weak | Medium: new shared total |
| E. Band, leading chevron, total | Strong | Bold totals compete with balances | 647 / 1110 | 3-line header | Strong | Large |

## 3. Recommendation: A2, the header band with no lines between rows

- It separates headers from rows with a surface, not only type. That is what the last round lacked.
- Rows lose no width, and the card is 48dp shorter than today in the sample.
- One component per platform, and the chevron stays on the right like every other expanding row.

**Why no lines between rows.** With them (A), a card with four accounts has lines of two lengths, and the eye has to
sort them. Without them, a line always means "a group starts or ends here". Accounts still read as separate: 24dp
between rows against 6dp inside one, each starting with a medium-weight name and a bold amount, each with its own
chevron. The cost is real at 150%, where a row is up to six lines tall, so stacked rows get 16dp of padding (32dp
between accounts). That makes A2 32dp taller than A at 150%, still 92dp shorter than today.

The flat list has no headers to compete with, so it keeps its lines, like other list cards.

`ground` on `surface` is a quiet fill (1.08:1 light, 1.10:1 dark), so the band's edge lines are part of the design, not
optional. Text contrast on the band is well above 4.5:1 (§6).

## 4. Spec

```
┌ Accounts in QualitySpend ────────────┐  title block: 16 sides, 16 top, 12 bottom
│ 5 of 5 accounts active               │
├──────────────────────────────────────┤  full-width hairline
│▒Cards and loans▒▒▒▒▒▒▒▒▒▒2 accounts ⌃▒│  band: ground, 48 min
├──────────────────────────────────────┤  full-width hairline (open groups only)
│ Auto loan ••2210         $8,940.00  >│
│ Auto loan                            │
│                                      │  12 + 12 of row padding, no line
│ BCU Visa Signature ••4417  $412.38  >│
├──────────────────────────────────────┤
│▒529 plans▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒▒1 account ⌄▒│  closed: the next full-width line closes it
├──────────────────────────────────────┤
│ [ Manage Plaid accounts ]            │  16 on every side
└──────────────────────────────────────┘
```

### 4.1 Header band

| Part | Value |
|---|---|
| Fill | `ground`, edge to edge, square corners; the card clips it (Android already does; iOS §4.5, web §4.6) |
| Title | `groupTitle` (Space Grotesk 600, 15), `ink`, wraps; unchanged on Android and web |
| Count | `caption`, `muted` |
| Chevron | 18, **`ink`** (was `muted`), down when closed, up when open; row chevrons stay `muted` |
| Padding | start 16, end 12, top and bottom 8; no extra space above |
| Min height | 48 (was 52), content centered |
| Pressed | Android ripple, iOS `QsPressStyle`; web hover: `ink` at 8% over `ground` |

### 4.2 Lines

The header component draws a full-width hairline above itself always, and one below itself **only while open**. The
card draws one full-width line before the Manage button. Grouped rows have no lines. The flat list draws a full-width
line under the summary and lines between rows, inset 16 at the start. Nothing else draws a line, so there is never a
double.

### 4.3 Rows

- Content and text styles don't change.
- Padding is now inside the tap area, so the ripple reaches the card's edges: start 16, end 12 with a chevron or Eye,
  end 16 without either. Header and row chevrons line up.
- **Natural height:** 12 above and below the content. 16 when the row is stacked (large text on every platform, and
  Hide balances where it stacks the row). No padding to match other rows.

### 4.4 Android

- `Rows.kt`, `ExpandableNavigationRow`, `groupHeading = true`: add the fill (before `clickable`), the two hairlines,
  `ink` chevron, 48dp minimum and 8dp vertical padding. Delete the 16dp top padding and `titleWraps`, which 8dp all
  around makes unnecessary. No new parameter; its only callers are this card and the catalog.
- `AccountBalanceRow.kt`, `AccountsInQualitySpendCard`: `QsCard` becomes `QsListCard`; title block and button get the
  paddings above. Drop the `contentPadding` override (the default is already 16 / 12). No
  divider between grouped rows; the flat list uses `QsDivider(startIndent = 16.dp)`.
- `AccountBalanceRow`: new `contentPadding: PaddingValues = PaddingValues(0.dp)`, applied after `clickable`.
  Delete the invisible height stand-in and its KDoc ("Every row is the same height…"); vertical padding is
  `if (stacked) 16.dp else 12.dp`. A masked and a peeked row show the same lines, so a peek still doesn't move the list.
- Update the `groupHeading` KDoc and `CatalogGroupHeadings` (no dividers between its rows).

### 4.5 iOS

iOS never got the last round: its header is still Inter 14 (`labelStrong`), with the count at body size and the
chevron 8pt right of the rows' chevrons. This plan fixes that too.

- `Rows.swift`, `ExpandableRow`, `groupHeading: true`: title `QsType.groupTitle` (exists), count `QsType.caption`,
  chevron `ink`, `.background(QsColors.ground)`, trailing padding `QsSpacing.m`, 48pt minimum, the two hairlines.
- When `typeSize.isAccessibilitySize`, the count goes under the title and the chevron stays on the first line.
- `AccountsInAppCard` is already a `QsListCard`: remove its `QsDivider()` above each header and between grouped rows;
  keep the one before Manage, and the flat list's. Title block bottom padding `QsSpacing.m`.
- **Clipping:** `QsCard` / `QsListCard` only paint a rounded background and border, so a band at the bottom would square
  off the corners. Add `.clipShape(RoundedRectangle(cornerRadius: QsRadius.card))` to the `QsListCard { … }` inside
  `AccountsInAppCard`, not to the shared card. The card's `strokeBorder` overlay is drawn inside that shape and above
  the content, so the full 1pt border stays visible over the bands.
- `AccountBalanceRow`: vertical padding `QsSpacing.l` when `stack`, else `QsSpacing.m`. Its sides are already right.

### 4.6 Web (desktop and phone, same layout)

- `NavigationRow.module.css`, `.groupHeading`: `background: var(--ground)`, `min-height: var(--row-min-h)`,
  `padding-block: var(--s-2)`, `border-block-start: 1px solid var(--hairline)`; the same line at the end for
  `[aria-expanded="true"]`; `.chevron` in `--ink`. Delete `.padEnd`, `useTitleWraps` and `--group-row-min-h`.
- `.groupHeading:hover { background: color-mix(in srgb, var(--ink) 8%, var(--ground)); }`. The shared row hover
  replaces the fill with almost the same gray, so without this rule hover would be invisible.
- **Focus rings:** the card now clips, which would cut off the global 2px-offset ring on full-width buttons. Set
  `.groupHeading:focus-visible, .balanceRow:focus-visible { outline-offset: -2px; border-radius: 0; }` (each in its own
  module). State it on the band too, instead of relying on `.row:focus-visible`, whose radius would round the fill.
  The Eye's ring is inside the row and isn't affected.
- `Banks.tsx`: `<Card padding="none">`; delete `.groupHeader`. `AccountsScreen.module.css`: `.inApp { overflow: hidden }`
  (corners), `.summary` padding 16 / 16 / 12, `.balanceRow` padding 12 block (16 at large text), 16 start, 12 end (16 on a `.staticRow`
  without an Eye), Manage button in a 16px padded block with the closing line. Remove the borders on `.groups` and
  `.group` and between `.groupList` items; the flat `.balanceList` keeps its lines, inset 16px at the start. `.rowEye` moves in by 12px with the new end padding.
- The section title stays above the card.

### 4.7 Shared

No change. No new data, fields or endpoints.

### 4.8 Docs (the builder updates these with the code)

- `android/ARCHITECTURE.md` (the `groupHeading` rule, about lines 166-172) and `web/PLAN.md` (`NavigationRow heading={3}`,
  about lines 153-158): replace the 52dp height, the space above and the "hairline between rows, never under a header"
  rule with this one. A group heading is a full-width band. It needs a **card with no padding that clips its content**
  (Android `QsListCard`; iOS `QsListCard` plus `clipShape`; web `Card padding="none"` plus `overflow: hidden`). Rows
  bring their own 16 side padding. The heading draws its own hairlines; account rows under it have none, and any list
  that does want row dividers must inset them 16.
- `web/PLAN.md`: drop `--group-row-min-h`, and note the inset focus ring for full-width buttons in a clipping card.
- `design/account-group-headers/plan.md` is marked superseded (done with this revision).

## 5. States

| State | What shows |
|---|---|
| All open, mixed | As above |
| All closed | Bands stacked with one line between each, then the closing line and Manage |
| One kind of account (`accountGroups == null`) | Flat list, no bands: full-width line under the summary, inset lines between rows, full-width line before Manage |
| Family member (no Manage) | No closing line. The card ends on the last row, or on the last band clipped to its corners. Rows they can't open have no chevron |
| Bank needs re-auth | No change here: the warning stays in the banks card. Rows keep their last balance |
| Syncing | No change here; balances update in place |
| Loading, error, no banks | Unchanged: the card isn't shown |
| No balance, over limit, below $0 free to spend | Row content unchanged; warning keeps its icon or words |
| Long account name | One line with "…" at 100%, two lines at 150%, as today |
| Long group title | Wraps; 8dp padding keeps it off the lines |
| Hide balances | Bands hold no money, so nothing to mask; the Eye stays in the row; stacked rows get 16dp padding |
| Balance alert opens an account | Its group opens and the row scrolls into view, as today |
| 150% font | Count under the title, chevron on line 1; band about 73dp tall; rows get 16dp above and below |
| Offline | Opening and closing is local; nothing to roll back |

## 6. Copy, color and accessibility

- **Copy:** no new or changed strings.
- **Colors:** `ground`, `surface`, `ink`, `muted`, `hairline` only. On the band: `ink` 16.4:1 light, 15.8:1 dark;
  `muted` 6.7:1 and 7.7:1; `muted` on web hover 5.7:1 and 6.4:1.
- **Not color alone:** a header also differs by its lines, typeface, count and up/down chevron; open or closed is the
  chevron, the rows, and the spoken state.
- **Semantics unchanged:** one stop, heading and button, "Cards and loans, 2 accounts, Expanded", action "Collapse". On
  web, `h3 > button[aria-expanded][aria-controls]`. Hairlines and fill are silent.
- **Targets:** header 48dp, full card width; rows taller than 48dp.
- **Web focus:** the 2px `accent` ring is drawn inside bands and rows, whole on all four sides, 5:1 or better on both fills.

## 7. Tests and snapshots

**Android** (Paparazzi; light, dark, font150 unless noted)
- Re-record: `accounts_groups`, `accounts_balances`, `accounts_set_aside`, `accounts_set_aside_over`,
  `accounts_set_aside_not_in_overview` and `accounts_single_group` (light, font150), `accounts`, `accounts_whole`,
  `ds_expandable_group_heading`, and any other `AccountsSnapshotTest` screen that shows the card.
- New: `accounts_groups_collapsed` (all closed), `accounts_groups_member` (no Manage, last group closed; light, dark).
- Keep `AccountBalanceRowPeekTest` green, and add: a row is the same height masked and peeked at 100% font.

**iOS**
- Re-record: `accounts`, `accounts_banks_open`, `accounts_bank_checked`, `accounts_one_bank`, `accounts_hidden`.
- New: `accounts_groups` with one group closed (light, dark, ax1).
- New: `accounts_groups_member`, a family member with the last group closed (light, dark). Check the two bottom corners:
  rounded, border unbroken.

**Web**
- Re-record: `accounts-{phone,desktop}-{light,dark,font150}`, `accounts-member-*`, the catalog page, and any others
  that show the card.
- New: a phone and desktop shot with one group closed.
- New: keyboard focus on a band and on an account row (light, dark): the ring shows on all four sides.
  Existing axe, overflow, `h3` and `controls.test.tsx` checks stay.

Review check: at arm's length on a real phone in light theme, every header should be findable without reading.

## 8. Open questions for Matt

1. **Do you want a group total in the header?** **Recommendation: no.** It makes the header look like an account again,
   "Cards and loans" would add card debt to loan debt, and it has to be masked by Hide balances.
2. **Should the type line go when it repeats the name ("Auto loan ••2210" over "Auto loan")?**
   **Recommendation: leave it.** Rows would differ in shape for little gain; the band solves the actual problem.
