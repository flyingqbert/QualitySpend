# Account group headers: design plan (rev 2)

**Superseded** by `design/account-list-hierarchy/plan.md` (header styling, lines and row heights).

Status: plan, not built. Android + web, iOS later. Matt's fixed decision (not reopened): **option C** from
`design/account-group-headers/options.html`: the group header title in Space Grotesk 600, more space above,
**no hairline directly under the header** (rows below keep theirs), so each header reads as the start of a group.

Rev 2 answers round 1 must-fixes (marked **[R1-n]**).

Scope: only the group headers on Accounts › "Accounts in QualitySpend" ("Cards and loans", "Checking and savings",
"529 plans", "Other"). Unchanged: which groups exist and their order/titles/count text (`accountGroups` /
`AccountsDisplay.groupCount` in `shared`), expand/collapse behavior and its per-device memory
(`AccountGroupsStore` / web `collapsedGroups.ts`), the account rows, the summary line, "Manage Plaid accounts",
the card title.

## 1. Goal and flows

Today a header uses the same Inter 15/500, 48dp height and hairlines as an account row, so in the snapshot
(`AccountsSnapshotTest_groups_accounts_groups_light.png`) "Cards and loans" looks like one more row. Goal: a glance
tells headers from rows, without a new color, band or card, and without competing with the card title.

| Flow | Taps |
|---|---|
| Scan balances by group | **0** (unchanged) |
| Open / close a group | **1** (whole header row, unchanged; remembered per device) |
| Open an account's settings | **1** (unchanged) |

## 2. The header (both platforms)

```
 ─────────────────────────────────────────  hairline (separator ABOVE the header; = end of previous group)
                                           16dp top padding (the "space above")
 Cards and loans              2 accounts ⌃   title: Space Grotesk 600, 14 / line 18.2 (ink)
                                             count: caption 13 (muted), chevron 18dp (muted)
   (no hairline here)
 Auto loan ••2210                $8,940.00 › first row: its own 12dp top padding, NO hairline above it
 Auto loan
 ─────────────────────────────────────────  hairline between rows (unchanged)
 BCU Visa Signature ••4417         $412.38 ›
 ─────────────────────────────────────────  hairline = separator above next header
                                           16dp
 Checking and savings         2 accounts ⌃
 ...
```

| Token | Android | Web |
|---|---|---|
| Title | **new** `QsTheme.type.groupTitle` = `heading(14, 1.3)` (Space Grotesk 600, 14sp, line 18.2sp) **[R1-1]** | `font-family: var(--font-heading); font-size: var(--t-label)` (14) `; font-weight: 600; line-height: 1.3` (no new token: web sizes are family-free) **[R1-1]** |
| Count | `QsTheme.type.caption`, `muted` (unchanged) | `--t-caption`, `--muted` (unchanged) |
| Chevron | 18dp `QsIcons.ChevronDown`, `muted`, rotates (unchanged) | 18px ChevronDown/Up, `--muted` (unchanged) |
| Row min height | **52dp** (was 48) | **3.25rem** (was `--row-min-h`, 3rem) |
| Padding | top **16dp**, bottom 0 (1×), start 0, end 4dp (start/end as today) | `padding: var(--s-4) var(--s-1) 0 0` |
| Vertical align | title, count, chevron centered in the 36dp left under the top padding (52 − 16) | same (`align-items: center`) |

Resulting rhythm at 1×: hairline → title ≈ 25dp; title → first row's text ≈ 21dp (9 + the row's 12); collapsed
title → next hairline ≈ 9dp. Touch target: the whole 52dp row, full card width (≥ 48dp). Ripple (Android) and
hover (web) cover the whole row incl. the top padding, as today.

### 2.0 Hierarchy **[R1-1] [R1-2]**

| Element | Android | Web | At 1.5× (Android) |
|---|---|---|---|
| Card title "Accounts in QualitySpend" (unchanged) | Inter 600 **15** (`bodyStrong`), in the card | Section `h2`, Inter 600 14 (`.sectionTitle`), above the card | 22.5sp |
| **Group header** | Space Grotesk 600 **14** | Space Grotesk 600 14, `h3` | **21sp** |
| Account name (unchanged) | Inter 500 15 (`bodyMedium`) | Inter 500 15 (`.balanceTitle`) | 22.5sp |
| Amount (unchanged) | Inter 600 15 tabular | Inter 600 15 | 22.5sp |

- **Header never outranks the title:** 14 < 15 at every scale (font scaling, incl. Android 14's non-linear
  scaling, is monotonic, so 14sp stays below 15sp at 1.5× and 2×). On web the h2 sits above and outside the card,
  the parent by position and level.
- **Header vs. account name:** the header is 1sp smaller than a name, so size isn't the cue. It stands apart by
  four non-color cues together: a different family (Space Grotesk, used only for headings), weight 600 vs 500,
  16dp of space above with no hairline below, and a muted count + down/up chevron instead of an amount + right
  chevron. Checked against option C's mockup: the cue that carries it is family + space, not size. The §9 crop
  must confirm this; if it fails review, the fallback is 15 (option C as approved) and is Open question 3.

### 2.1 Component: a design-system param, not a feature-level style

Android `ExpandableNavigationRow` gets **`groupHeading: Boolean = false`**. When true it:
1. draws the title in `groupTitle` (instead of `bodyMedium`);
2. adds `heading()` to the row's merged semantics;
3. uses `heightIn(min = 52.dp)` and the padding/1.5× rules in §3 **[R1-5]**.

Web twin: `NavigationRow` gets **`heading?: 2 | 3 | 4 | 5 | 6`** (only valid with `expanded`). It wraps the button
in `<hN className={styles.headingWrap}>` (WAI-ARIA accordion: heading > button with `aria-expanded` /
`aria-controls`), applies `.groupHeading` (title family/size/weight, `min-height: 3.25rem`, top padding), and at
large text (`useLargeText()`, root ≥ 20px) renders the trailing value under the title.
`.headingWrap { margin: 0; font: inherit; }`.

**Callers [R1-3]:** the only new caller is the account groups in **`web/src/features/accounts/Banks.tsx:149`**
(`heading={3}`) and Android `AccountsCard` in `AccountBalanceRow.kt` (`groupHeading = true`). Both params default
off, so every other caller is untouched: web Signed-in devices groups (`AccountsScreen.tsx:269`), the web banks
summary header (`Banks.tsx` `BanksCard`); Android `AccountsScreen.kt` (banks summary, Signed-in devices and its
platform groups), `RetirementDock.kt`, `OverviewCards.kt` (banks card).

Why in the design system: heading semantics and the 1.5× layout belong to the control, both platforms need the
same thing, and a feature-level copy would be a hand-rolled look-alike. It also gets a catalog entry.

**Android type token:** there is no Space Grotesk style at 14 (smallest is `cardTitle` 17). `Type.kt` says screens
don't pick sizes by eye, so add one named token:
`/** Group heading inside a card ("Cards and loans"), 14. */ val groupTitle: TextStyle = heading(14, 1.3)`.

### 2.2 Hairline placement

**Rule: one hairline above every group header, one between rows, one at the bottom of the groups block. Never one
between a header and its first row.**

**Android** (`AccountsCard`): keep `QsDivider()` before each header and the final `QsDivider()`; inside an open
group draw `QsDivider()` only **between** rows (`g.rows.forEachIndexed { i, a -> if (i > 0) QsDivider(); row(a) }`).

**Web [R1-4]**: one rule set in `AccountsScreen.module.css`, replacing today's `.groupList` / `.groupList > li:last-child` rules:

```css
/* Account groups: a line under the summary, a line closing each group (open or not); none under a header. */
.groups { margin: 0 0 var(--s-3); border-top: 1px solid var(--hairline); }   /* unchanged */
.group { border-bottom: 1px solid var(--hairline); }                          /* unchanged */
.balanceList.groupList { margin: 0; border-top: 0; }                          /* was .groupList { margin: 0 } */
.balanceList.groupList > li { border-bottom: 0; }                             /* replaces > li:last-child */
.balanceList.groupList > li + li { border-top: 1px solid var(--hairline); }   /* between rows only */
```

The doubled class (0,2,0 / 0,2,1) beats `.balanceList` (0,1,0) and `.balanceList > li` (0,1,1) regardless of
order. Nothing sets `display` on `.groupList`, so `hidden` keeps it `display: none`. The flat list
(`groups == null`) still uses only `.balanceList` rules: unchanged.

| Case | Lines, top to bottom (Android and web identical) |
|---|---|
| All collapsed | summary · **line** · H1 · **line** · H2 · **line** · H3 · **line** · 12dp · Manage |
| Mixed (H1 open, H3 collapsed) | summary · **line** · H1 · row · **line** · row · **line** · H3 · **line** · Manage |
| Last group open | … · **line** · H3 · row · **line** · row · **line** (one: `.group` bottom; the `li` has none) · 12dp · Manage. No double line. |
| Hidden `<ul>` (collapsed) | `display: none`: its `li` borders don't render; the only line is the `.group` bottom. No stray border, no empty gap (the `ul` has `margin: 0`). |
| Family member (no Manage) | same; the last line closes the block, card padding follows |

```
ALL COLLAPSED                              MIXED (first open, last collapsed)
┌ Accounts in QualitySpend ────────────┐   ┌ Accounts in QualitySpend ────────────┐
│ 5 of 5 accounts active               │   │ 5 of 5 accounts active               │
│──────────────────────────────────────│   │──────────────────────────────────────│
│                                      │   │                                      │
│ Cards and loans          2 accounts ⌄│   │ Cards and loans          2 accounts ⌃│
│──────────────────────────────────────│   │ Auto loan ••2210          $8,940.00 >│
│                                      │   │ Auto loan                            │
│ Checking and savings     2 accounts ⌄│   │──────────────────────────────────────│
│──────────────────────────────────────│   │ BCU Visa Signature ••4417   $412.38 >│
│                                      │   │──────────────────────────────────────│
│ 529 plans                 1 account ⌄│   │                                      │
│──────────────────────────────────────│   │ 529 plans                 1 account ⌄│
│ [ Manage Plaid accounts ]            │   │──────────────────────────────────────│
└──────────────────────────────────────┘   │ [ Manage Plaid accounts ]            │
                                           └──────────────────────────────────────┘
```

## 3. States

- **Loading / error / empty:** unchanged (the card isn't shown without accounts; groups come with the data).
- **One group only** (`accountGroups == null`): flat list, no headers, no headings; unchanged.
- **Optimistic:** toggling is local only (no network); nothing to roll back.
- **Family member:** same headers; rows they can't open have no chevron (unchanged). No "Manage" button.
- **Hide balances:** headers carry no amounts; unchanged.
- **Dark mode:** same tokens (`ink` title, `muted` count/chevron, `hairline`), no new colors.
- **150% font, Android in code terms [R1-5]** (`Rows.kt`, when `groupHeading`):
  - `val stackTrailing = groupHeading && isLargeFontScale()`; `topAligned = isLargeFontScale() && (hasSupporting || stackTrailing)`.
  - With `stackTrailing`, `trailing` is drawn **inside the title `Column`** under the title (`caption`, `muted`,
    `maxLines = 1`) and the trailing `Text` after the Column is skipped. The title wraps (no `maxLines`).
  - `chevronTop = ((titleStyle.lineHeight.toDp() − 18.dp) / 2).coerceAtLeast(0.dp)` with `titleStyle = groupTitle`
    (today hard-coded to `bodyMedium`).
  - Padding: for `groupHeading` the existing `.padding(vertical = if (hasSupporting) 8.dp else 0.dp)` is
    **replaced** (not added to) by `.padding(top = 16.dp, bottom = if (stackTrailing) 8.dp else 0.dp)`.
    `contentPadding` (start 0, end 4) still applies.
  - **Height:** `H = max(52dp, 16dp + content + bottom)`, `content = max(titleLines × groupTitle.lineHeight +
    (stackTrailing ? caption.lineHeight : 0), 18dp)`. 1×: `max(52, 16 + 18.2 + 0) = 52`; content centers in the
    36dp left. 1.5×, one-line title: `16 + 27.3 + 27.3 + 8 ≈ 79dp`. 1.5×, two-line title: `16 + 54.6 + 27.3 + 8 ≈ 106dp`.
- **150% font, web:** same: at `useLargeText()` the count renders under the title inside `.text`, `.end` holds only
  the chevron, `.topAligned` puts it on the title's first line; padding `var(--s-4) var(--s-1) var(--s-2) 0`.

## 4. Copy

Unchanged: titles and count text from `shared` ("Cards and loans", "Checking and savings", "529 plans", "Other";
"2 accounts" / "1 account"). Existing `ds_expanded` / `ds_collapsed` / `ds_expand` / `ds_collapse` strings.

## 5. Color and accessibility

- Colors: `ink`, `muted`, `hairline` only. State is never color: chevron direction + rows shown + "Expanded"/
  "Collapsed" spoken. Contrast unchanged from today (ink and muted on surface ≥ 4.5:1 both themes).
- **Heading order [R1-2]:**
  - Web: page `h1` "Accounts" › Section `h2` "Accounts in QualitySpend" (`Section.tsx`) › group **`h3`** "Cards and
    loans" … No skipped levels; each `h3` is nested in the `h2`'s `<section>`. The banks card's per-bank `h3`s are in
    the separate "Banks" section, so they don't clash.
  - Android: the card title keeps `heading()` and comes first in traversal; group headers are the next headings.
    TalkBack has no levels, so order carries the nesting.
- **TalkBack:** one stop per header, merged: "Cards and loans, 2 accounts, Expanded, Heading, Double-tap to
  collapse" (`Role.Button` + `stateDescription` + `heading()` + `onClickLabel`). Heading navigation jumps group to group.
- **Web:** `<h3><button aria-expanded aria-controls="account-group-…">Cards and loans 2 accounts</button></h3>`;
  `<ul aria-label={title}>` stays. The accessible name is unchanged, so existing e2e locators keep working; add a
  `getByRole("heading", { level: 3, name: /Cards and loans/ })` check.
- Focus ring: unchanged (`outline-offset: -2px`, card radius) around the whole row.

## 6. Related surfaces (recommendation: leave as is)

- **Overview banks card header ("3 banks connected")**: **don't match.** It's a single summary control (icon +
  status line + chevron) that is the card's whole content, not one heading among sibling groups; Space Grotesk there
  would compete with the Overview card titles.
- **Signed-in devices groups** (nested, with subtitles, inset) and the **Manage Plaid accounts sheet** group labels:
  different patterns; unchanged.

## 7. Platforms

- **Android:** `Type.kt` (`groupTitle`), `Rows.kt` (`groupHeading`), `AccountBalanceRow.kt` (`groupHeading = true`,
  dividers per §2.2), catalog entry in `DesignSystemCatalog.kt`.
- **Web (desktop and phone):** `NavigationRow.tsx` / `.module.css` (`heading`, `.groupHeading`, `.headingWrap`),
  `Banks.tsx:149` (`heading={3}`), `AccountsScreen.module.css` (§2.2). Same card on desktop and phone.
- **iOS (later):** Space Grotesk SemiBold 14 `relativeTo: .subheadline`, `.accessibilityAddTraits(.isHeader)`,
  same hairline rule.
- **shared/:** nothing.

## 8. Data needs

None.

## 9. Snapshots to re-record / add

- **Android (Paparazzi):**
  - Re-record `AccountsSnapshotTest` `groups_accounts_groups_{light,dark,font150}` and any other Accounts image whose
    state has `accountGroups != null` (run `verifyPaparazziDebug` first; the failing list is the re-record list).
  - **New** `DesignSystemSnapshotTest.expandableGroupHeading` → `ds_expandable_group_heading_{light,dark,font150}`:
    one open group with 2 rows, one collapsed group, and **one long title in a 280dp-wide card**
    ("Brokerage and retirement accounts") that **wraps to 2 lines at font150** with the count under it and the
    chevron on line 1 **[R1-6]**.
  - **New** `AccountsSnapshotTest.singleGroup` → `accounts_single_group_{light,font150}`: accounts all in one
    group (`accountGroups == null`): flat list, no headers; must match today's flat layout **[R1-6]**.
  - Unchanged (must still pass): `OverviewSnapshotTest`, other `ds_expandable_*`, `accounts_devices`.
- **Web (Playwright):** `accounts.spec.ts` `accounts-{phone,desktop}-{light,dark,font150}` and other Accounts shots
  that show the in-app card (`accounts-hidden-*`, `accounts-banks-*`); `catalog.spec.ts` `catalog-*` (new entry).
  Overview shots must not change.
- **Hierarchy crop [R1-1]:** crop the card's top (title, summary, first header, first account row) from
  `groups_accounts_groups_light`, `_font150` and web `accounts-phone-light` / `-font150`; put them side by side in
  the review. Pass: the header reads as a heading, below the card title, and distinct from "Auto loan ••2210".
- Look at `_light`, `_dark` and `_font150` PNGs and the emulator before calling it done.

## 10. Open questions for Matt

1. **Header height 48 → 52dp** (×3–4 headers ≈ +12–16dp on the card) for the space above. *Recommend: accept.*
   Alternative: 48dp with 12dp top padding (tighter above).
2. **At 1.5× the count moves under the title.** *Recommend: yes*; the title is what's being scanned.
3. **14 instead of option C's 15** so the header stays below the 15sp card title. *Recommend: 14*; if the §9 crop
   shows it too close to the account names, go to 15 and promote the Android card title to `cardTitle` (17).

**Decisions (Matt, 2026-12-07): accepted all three recommendations.**

Rev 3 (Matt, 2026-12-08): headers back to 15 as in option C; to keep the hierarchy, Android's card title "Accounts in QualitySpend" uses `cardTitle` (17), as §10 Q3's fallback describes. Web's title is a section heading outside the card and is unchanged.
