# Connected banks summary: design plan (rev 2)

Status: plan, not built. Android + web, iOS later from `shared`. Matt's fixed decisions (not reopened here):

- With **2+ Plaid connections**, Overview's account card and Accounts' Banks section become **one** summary card
  ("3 banks connected") that expands **inline** to today's per-bank rows/cards. **0 or 1 connection: unchanged.**
- Collapsed by default; open/closed is remembered **per device, per screen** (precedent: account groups,
  `ExpandableNavigationRow`, `AccountGroupsStore` / web `collapsedGroups.ts`).
- Accounts: the collapsed summary has **no Sync now**; each bank's Sync now lives only in the expanded rows.
- Any bank needing re-auth shows on the **collapsed** summary: warning state, "1 of 3 needs attention", and Fix for
  that bank (one tap). Members (`!canManageBanks`) see the owner-fixes note instead of Fix.
- Overview keeps the card's position: directly below the Retirement card (last card).

Rev 2 answers round 1 must-fixes (marked **[R1-n]**).

## 1. Goal and flows

Matt (owner) and family members glance at whether every bank syncs, without one row per bank pushing content down.

| Flow | Taps |
|---|---|
| Check all banks are fine (Overview or Accounts) | **0** (status line on the collapsed card) |
| Fix a bank that needs re-auth (owner), collapsed | **1** (its Fix, opens Plaid update mode) |
| Fix 2 banks that need re-auth | **1 each** (each has its own Fix, see §2.3) |
| See every bank | **1** (header expands; remembered next time) |
| Sync one bank (Accounts) | **2** first time (expand + Sync now), **1** after (stays expanded) |
| Sync every bank | Android: pull to refresh on either screen (unchanged). Web: Overview's **Sync now** button in the page header, outside the card (unchanged, stays) **[R1-4]** |
| Open Accounts from Overview's card | **1**: the card's "Manage banks" footer row, collapsed or expanded (today: 1 tap on a row's chevron) **[R1-2]**; expanded rows keep their own chevrons too |

## 2. Screens

Shared building block: a **summary header** (leading icon, title, status line, chevron) and, collapsed, **pinned
re-auth rows** below it. Expanded: the pinned rows go away and every bank shows in today's form, in
`sortConnections` order (re-auth first). One card, 1px hairlines between parts. Everything the card says comes
from one shared function, `AccountsDisplay.banksSummary(...)` (§4.1) **[R1-10]**; clients only render it.

### 2.1 Low-fi layouts (phone width)

```
OVERVIEW, collapsed, all fine          OVERVIEW, collapsed, 1 of 3 needs re-auth (owner)
┌──────────────────────────────────┐   ┌──────────────────────────────────┐
│ [bank] 3 banks connected       ⌄ │   │ [bank] 3 banks connected       ⌄ │
│        ✓ Connected · synced 3h ago│   │        ⚠ 1 of 3 needs attention  │
├──────────────────────────────────┤   ├──────────────────────────────────┤
│ Manage banks                   > │   │ [bank] Sample bank      [ Fix ]  │
└──────────────────────────────────┘   │        ⚠ Needs re-auth           │
                                       ├──────────────────────────────────┤
OVERVIEW, expanded                     │ Manage banks                   > │
┌──────────────────────────────────┐   └──────────────────────────────────┘
│ [bank] 3 banks connected       ⌃ │   member: no [Fix]; under the pinned rows:
│        ✓ Connected · synced 3h ago│   "Matt can reconnect it in Accounts."
├──────────────────────────────────┤
│ [bank] BCU Visa ••4417       (>) │   (expanded rows = today's SyncCard rows, unchanged)
├──────────────────────────────────┤
│ ...                              │
├──────────────────────────────────┤
│ Manage banks                   > │
└──────────────────────────────────┘

ACCOUNTS, collapsed, 1 of 3 needs re-auth    ACCOUNTS, expanded
┌──────────────────────────────────┐         ┌──────────────────────────────────┐
│ [⚠tile] 3 banks connected      ⌄ │         │ [⚠tile] 3 banks connected      ⌃ │
│         ⚠ 1 of 3 needs attention │         │         ⚠ 1 of 3 needs attention │
├──────────────────────────────────┤         ├──────────────────────────────────┤
│ [bank] Sample bank      [ Fix ]  │         │ today's ConnectionCard body #1   │
│        ⚠ Needs re-auth · syncing │         │ (warning tile, Fix connection)   │
│          paused                  │         ├──────────────────────────────────┤
└──────────────────────────────────┘         │ body #2 ... [⟳ Sync now]         │
[ Accounts in QualitySpend card ]            ├──────────────────────────────────┤
[ + Link another bank ]                      │ body #3 ... [⟳ Sync now]         │
                                             └──────────────────────────────────┘
150%: header top-aligns (chevron on the title's first line); pinned row's Fix moves under the text,
start-aligned; Accounts bodies stack exactly as today (isLargeFontScale()).
```

### 2.2 Overview card (2+ connections): `SyncCard` on Android, `AccountCard` on web

Top to bottom, inside the existing `QsListCard` (section `contentDescription` "Bank sync status" kept):

1. **Header**: `ExpandableNavigationRow` with `leading` = `QsIcons.Accounts` muted 22dp (matches the rows below),
   title `summary.title`, `supporting` = `ConnectionStatusText(compact = true)` built from `summary.tone`,
   `summary.status` and `summary.detail` (§4.1).
2. **Collapsed + any re-auth**: one row per `summary.pinned` bank, today's SyncCard row (Fix `QsSecondaryButton`
   Small with `loadingText` "Opening Plaid…"; a member gets no button). Member: one caption below them
   (`summary.ownerNoteCount` picks singular or plural).
3. **Expanded** (rev 3): every bank (pinned rows not repeated) as a plain, non-interactive status row: icon, name,
   status line, read as one item; no chevron and no Fix (the top `ReauthCard` and Accounts have it). Rows are
   indented so each icon sits under the header's title (16 + 22 + 12 = 50dp start); at 1.5× they top-align like the header.
4. **Footer**: `NavigationRow("Manage banks", icon = null, showChevron = true)` → Accounts, always shown. A sibling of
   the header, never inside it (no nested targets). **[R1-2]** Rev 3: it opens Accounts with its Banks summary
   expanded (`BanksExpandedStore` `BanksScreen.Accounts` = true before navigating: Android `OverviewAction.ManageBanks`,
   web `AccountCard`'s link `onClick`).

**Top `ReauthCard`s vs pinned rows, settled [R1-1]:** both stay. The top card is the urgent call to action (first on
the screen, primary "Fix connection"); the pinned row is where that bank lives in the bank list. To avoid saying the
same thing twice, the Overview pinned row shows only "Needs re-auth" (no "· syncing paused": the top card already says
"Syncing is paused"), and its Fix is the secondary Small button. Result for 1 of 3 needing re-auth (owner): one top
card with "Fix connection" and one pinned row with "Fix"; both open the same Plaid flow and share one `preparing`
state, so both show "Opening Plaid…" together. This is what Overview already does with a single bank today.

### 2.3 Accounts Banks section (2+ connections): `ConnectionCard` on both

One `QsCard` (flush content, hairlines between parts):

1. **Header**: `ExpandableNavigationRow` with `leading` = today's `IconTile` (`QsIcons.Accounts` ink; when
   `summary.tone == Attention`: `warningSoft` tile + `QsIcons.Warning`, as `ConnectionCard` does), title
   `summary.title`, `supporting` = `ConnectionStatusText` (not compact). **No Sync now.**
   Syncing never hides re-auth **[R1-3]**: the status line is the warning "1 of 3 needs attention" whenever any bank
   needs re-auth; "syncing…" only ever appears as the secondary detail after it ("1 of 3 needs attention ·
   syncing…"). With none needing re-auth: "Connected · syncing…". Detail is a polite live region.
2. **Collapsed + any re-auth**: pinned rows (title, "Needs re-auth · syncing paused", Fix `QsSecondaryButton` Small,
   a11y "Fix connection for …"). No chevron, no footer (already on Accounts). Member: no Fix; the owner-fixes
   caption once below. Two re-auth banks = two rows, each its own Fix (no "Fix all": Plaid update mode is one login
   at a time).
3. **Expanded**: each bank is today's `ConnectionCard` **body** (extracted as `ConnectionCardContent`, no own card),
   unchanged: Fix connection (primary) for re-auth, status + Sync now otherwise.

Below, unchanged: `AccountsInQualitySpendCard`, member `InfoNote`, "Link another bank".

### 2.4 Components

- **Extend `ExpandableNavigationRow`** (Android) and web `NavigationRow` (`expanded` mode) with two optional slots:
  `leading` (composable/ReactNode, replaces `icon`) and `supporting` (replaces the `subtitle` string). Top-align at
  1.5× when `supporting` is set, as `subtitle` does today. No new component: the toggle row, stateDescription and
  chevron are exactly what's needed; only the status line (icon + color + text) and the tile don't fit the
  string-only params. Catalog entry gets one example.
- Extract `SyncRow` (Overview's row, also used for pinned rows on Accounts; param `showSyncPaused`) and
  `ConnectionCardContent` (Accounts' card body). Web: the same two as components.
- Fix never sits inside the toggle: pinned rows and the footer are siblings of the header.

## 3. States

| State | Behavior |
|---|---|
| 0 banks | unchanged (`NoBankCard` / `LinkBankCard` / member `EmptyState`) |
| 1 bank | unchanged (`banksSummary` returns null); snapshots must match byte for byte |
| Loading (first) | unchanged skeletons; no summary until connections load |
| Load error | unchanged `ErrorState` (`AppError.readMessage`); stale data: `InlineErrorBanner` above, summary still shows |
| Syncing, Overview **[R1-5]** | Android pull to refresh: the `SyncRefreshBox` indicator only, as today; the card's text doesn't change (`syncing = false` passed to `banksSummary`). Web: the header Sync now button shows "Syncing…" (unchanged); card text unchanged |
| Syncing, Accounts **[R1-5]** | `syncing = state.syncingAll \|\| state.syncingItemId != null` (any bank, or pull to refresh). Collapsed and expanded header detail "syncing…" (after the warning line if any, §2.3); expanded: today's per-bank button loading |
| Sync result / error | unchanged toast/snackbar (`overviewSyncResult`, `SYNC_FIX`, `.readMessage`) |
| Fix preparing | that bank's Fix (and on Overview its top card) shows "Opening Plaid…"; after `reauth-complete` the pinned row disappears and the header returns to Connected (connections refetch; no optimistic flip) |
| Fix fails (link token) | unchanged: snackbar/toast with the error's `.message`, the button returns to "Fix", the pinned row stays |
| History pending / never synced | header detail per `banksSyncDetail` (§4.1) |
| Member | no Fix anywhere; owner-fixes caption; Overview footer still opens Accounts |
| Role change (member ↔ owner) | `canManageBanks` feeds `banksSummary`; Fix appears/disappears live, expanded flag untouched |
| Count change **[R1-7]** | The stored flag is the only truth: never toggled on this device = collapsed. 1 → 2 (just linked): the summary appears in whatever state the flag holds (collapsed unless Matt expanded it on this screen before); the "Linked …" message confirms the new bank. 2 → 1: today's single layout; the flag is kept, not cleared |
| 150% font | header top-aligned, status wraps (no `maxLines = 1`); pinned row: Fix under the text, start-aligned, ≥ 48dp; expanded Accounts bodies use today's stacked layout |

### 3.1 Persistence [R1-9]

`shared` gets the contract; platforms supply only the backing.

```kotlin
// shared/commonMain …/shared/prefs/BanksExpandedStore.kt
enum class BanksScreen(val id: String) { Overview("overview"), Accounts("accounts") }
interface BanksExpandedStore {
    fun isExpanded(screen: BanksScreen): Flow<Boolean>      // false when nothing stored
    suspend fun setExpanded(screen: BanksScreen, expanded: Boolean)
    companion object { const val PREF_KEY = "banks_expanded" } // string set of BanksScreen.id that are open
}
class MemoryBanksExpandedStore(initial: Set<BanksScreen> = emptySet()) : BanksExpandedStore  // tests, previews
```

- Android: `AppPreferences` implements it on DataStore (string set under `PREF_KEY`), next to `AccountGroupsStore`.
  `AccountGroupsStore` stays app-side for now (same shape, different key, opposite default); moving it into
  `shared/prefs` too is a follow-up, not part of this work.
- Web: `expandedBanks.ts` implements the same contract (TS interface mirroring it, same key and ids) on localStorage,
  reusing a helper factored out of `collapsedGroups.ts`.
- iOS later: `UserDefaults`.

## 4. Copy

### 4.1 The shared result [R1-10]

```kotlin
// AccountsDisplay
data class BanksSummary(
    val title: String,                  // "3 banks connected"
    val tone: BanksTone,                // Connected | Attention   (Attention ⇔ ≥ 1 NeedsReauth)
    val status: String,                 // "Connected" | "1 of 3 needs attention"
    val detail: String?,                // "synced 3 h ago" | "syncing…" | "not synced yet" | "syncing history…" | null
    val accessibilityLabel: String,     // "3 banks connected. Connected, synced 3 h ago"
    val pinned: List<PinnedBank>,       // NeedsReauth banks, sortConnections order
    val showFix: Boolean,               // = canManageBanks
    val ownerNoteCount: Int,            // 0 for an owner; else pinned.size (client picks it/them)
)
data class PinnedBank(val id: String, val title: String, val fixLabel: String)
fun banksSummary(connections: List<Connection>, canManageBanks: Boolean, syncing: Boolean, now: Instant): BanksSummary?
// null when connections.size < 2
```

Rules (all inside `banksSummary`):

- `ConnectionStatus` has exactly two values, `Connected` and `NeedsReauth` (unknown wire values parse to `Connected`);
  both are covered: `NeedsReauth` banks → `pinned`, the warning status and the count; `Connected` banks → `detail`. **[R1-6]**
- `status`: k ≥ 1 → `banksAttention(k, n)`; else "Connected".
- `detail` precedence **[R1-3, R1-6]**: `syncing` → "syncing…"; else among **Connected** banks (re-auth banks
  ignored): any `historyPending` → "syncing history…"; any `lastSyncedAt == null` → "not synced yet" (a never-synced
  bank never hides behind a fresh one); else the **oldest** `lastSyncedAt` → "synced 3 h ago" (a stale bank never
  hides behind a fresh one, settled, not an open question); no Connected banks → null.

### 4.2 Strings

| Where | String |
|---|---|
| Header title | `banksTitle(n)`: "2 banks connected", "3 banks connected" |
| Status, re-auth | `banksAttention(k, n)`: "1 of 3 needs attention", "2 of 3 need attention", "3 of 3 need attention". **"Needs attention" always and only means needs re-auth** (the one state a person must act on); never used for syncing, history or stale syncs **[R1-3]** |
| Status, fine | "Connected" (existing `ConnectionStatusText` label) |
| Detail | "synced 3 h ago", "syncing…", "syncing history…", "not synced yet" |
| Pinned row | title `connectionTitle`; Overview "Needs re-auth"; Accounts "Needs re-auth · syncing paused"; "Fix"; "Opening Plaid…" |
| Fix a11y | existing `fixLabel(title)`: "Fix connection for Sample bank" |
| Footer (Overview) | "Manage banks"; a11y "Manage banks in Accounts" |
| Member note | existing "Matt can reconnect it in Accounts."; new plural "Matt can reconnect them in Accounts." (`family_owner_fixes_many`, web `FAMILY.ownerFixes(owner, n)`) |
| Toggle | existing `ds_expand`/`ds_collapse`, "Expanded"/"Collapsed" |
| Header a11y | `accessibilityLabel`: "3 banks connected. Connected, synced 3 h ago" / "3 banks connected. 1 of 3 needs attention" |

Android shows these from shared (via UI state), not resources, like `activeSummary`; the member note and "Manage
banks" stay resources (owner name formatting, as today).

**Golden:** `WebGolden.kt` exports `banksSummary` **result objects** (every field) for: 2 and 3 banks all fine;
oldest wins; one never synced next to a fresh one; history pending; 1 of 3 and 2 of 3 re-auth (owner, member);
re-auth + syncing (warning status, "syncing…" detail); all re-auth (detail null); 1 bank → null. Written to
`web/test/golden/accounts.json`; `golden-accounts.test.ts` compares the web port's object field for field.

## 5. Color and accessibility

- Warning (`#A9480A`/`#FBEBDD`) only for needs re-auth: status line icon + text, Accounts header tile. Success only
  for "Connected". No accent, no chart colors. State is never color alone (icon + words; tile icon changes too).
- Header: one merged node, role Button, `stateDescription` Expanded/Collapsed, click label Expand/Collapse; ≥ 48dp.
  Web: `<button aria-expanded aria-controls="banks-list-{screen}" aria-label={accessibilityLabel}>`; the region `id`
  matches; focus stays on the header after toggling. The detail's live region sits outside the button's name.
- Counts are in the words ("1 of 3 needs attention"), so screen readers hear them.
- Fix buttons and the footer ≥ 48dp, Fix named for its bank.
- Contrast: existing tokens only; warning on white ≈ 5.8:1; dark tokens already ≥ 4.5:1.

## 6. Platforms

- **Android**: `OverviewCards.kt` `SyncCard` and `AccountsScreen.kt` banks branch render `banksSummary` when non-null.
  UI state gains `banksExpanded: Boolean` (from `BanksExpandedStore`) and the summary; actions `ToggleBanks`.
- **Web** (phone and desktop): same in `OverviewScreen.tsx` `AccountCard` and `Banks.tsx`. Overview's page-header
  Sync now stays where it is (outside the card) **[R1-4]**. Desktop: standard hover/focus ring; Enter/Space toggles.
- **iOS** (later): `DisclosureGroup`-style header from the same `banksSummary`, `BanksExpandedStore` on `UserDefaults`.
- **Shared**: `banksSummary` and its words, `BanksExpandedStore` + `BanksScreen` + memory impl.

## 7. Data needs

None new. Uses existing `Connection.status`, `lastSyncedAt`, `historyPending`, `institutionName`, `accounts`, and
`canManageBanks`. No backend or API change.

## 8. Tests and snapshots

**Shared** (`AccountsDisplayTest`): every golden case in §4.1, plus singular/plural, `MemoryBanksExpandedStore`
default false and per-screen independence.

**Android unit [R1-8]**: ViewModel per screen: toggle persists (memory store) and the other screen is untouched;
1 → 2 connections swaps to the summary in the stored state, 2 → 1 back to the single card with the flag kept;
role change owner → member removes Fix, member → owner adds it; Accounts `syncing` from `syncingItemId` alone;
pinned-row Fix whose link-token request fails shows the `.message` snackbar, clears preparing, row stays.

**Android Paparazzi** (light, dark, font150 each), fake data with 3 connections:
- `overview_banks_collapsed`, `overview_banks_expanded`, `overview_banks_reauth` (1 of 3, owner, collapsed, with
  the top card), `overview_banks_reauth_two` (2 of 3), `overview_banks_member_reauth`.
- `accounts_banks_collapsed`, `accounts_banks_expanded`, `accounts_banks_reauth` (collapsed, owner),
  `accounts_banks_member_reauth`, `accounts_banks_syncing` (collapsed, 1 re-auth + Sync all: warning line + "syncing…").
- Existing goldens built on default fake data (`includeReauthExample = true` = 2 connections: `overview_reauth`,
  `accounts`, `accounts_syncing`, 529 ones with 3) flip to the summary: re-record and look at each; 1-bank goldens
  stay unchanged as the regression guard.
- Catalog: `ExpandableNavigationRow` with `leading` + `supporting`.

**Web**: Vitest for `Banks`/`AccountCard` (toggle, `aria-expanded`, localStorage, member, 1 ↔ 2 swap, role
change, Fix error toast); `golden-accounts`; Playwright phone + desktop screenshots for collapsed, expanded,
re-auth (owner, member), axe-clean, no overflow at 200% zoom.

## 9. Docs [R1-11]

In the same change:
- `shared/CONTRACT.md` › Display logic: `banksSummary` / `BanksSummary` / `PinnedBank` / `banksTitle` /
  `banksAttention` and the detail precedence; a new short "Preferences" note for `BanksExpandedStore`,
  `BanksScreen`, `PREF_KEY = "banks_expanded"`, memory impl.
- `android/ARCHITECTURE.md` › Design system rules: `ExpandableNavigationRow`'s `leading` / `supporting` slots;
  the extracted `SyncRow` and `ConnectionCardContent`; `AppPreferences` implementing `BanksExpandedStore`.
- Web: the matching `NavigationRow` props in its doc comment; `display/accounts.ts` header lists the new ports.

## 10. Open questions for Matt

None that change the UI. Settled in rev 2: oldest sync time on the header; Overview keeps both the top re-auth card
and the pinned row (§2.2).
