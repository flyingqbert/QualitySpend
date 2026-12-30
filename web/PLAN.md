# QualitySpend web: build plan

The web client is a third app on the same backend, at **full parity with Android** (`android/ARCHITECTURE.md`), and
the place where triage at volume is fastest. Wireframes: [`design/wireframes.html`](design/wireframes.html) (desktop
1280px + one phone view, light theme).

## 1. Decisions (Matt's, plus what follows from them)

| Decision | Consequence |
|---|---|
| Next.js App Router, TypeScript (strict) | One `web/` package (pnpm). Next is the router/bundler/shell; data is per user behind a bearer token, so screens fetch on the client (no RSC data fetching, no server-side session). |
| Calls the same backend | Browser → backend directly, `Authorization: Bearer <Firebase ID token>`, via the backend's CORS (§7). |
| Types from `api/openapi.yaml` | `openapi-typescript` → `src/api/schema.d.ts`, `openapi-fetch` for typed calls. CI regenerates and fails on a diff. |
| Server computes derived values | **Rule: every derived value ships in the response**: percents, statuses, totals, "left", projections, next dates, and the sentences that carry a rule (status text, "Over by", goal schedule/progress lines) where the server can word them. The web only formats raw values (money, dates). §9 gaps 3–8 ship in W0.5, before any screen needs them. |
| Full parity incl. Plaid Link | Plaid's web Link (`link-initialize.js` from `cdn.plaid.com`, never bundled) + an OAuth return route. |
| Hosting undecided | Stay **static-exportable** (`output: 'export'`: no API routes, no middleware, no `[id]` segments that need a server). Cloud Run, Firebase Hosting and Vercel all work (§11). |
| Display strings (was open Q1) | **Port the formatters to TypeScript**, golden-tested against JSON exported from `:shared`. No Kotlin/JS: it would add a toolchain to the web build, ~300–500 KB of JS, and a second pinned Kotlin target. Revisit only if the port grows past ~30 functions. |
| Read-error wording (was open Q2) | Shared `AppError.readMessage` becomes platform-neutral ("…Try again.", not "Pull down to try again.") in W0.5, for Android, iOS and web alike. |

**Pinned versions** (repo policy: exact pins, no upgrades without asking; initial pins, checked at scaffold time):
Node 22 LTS (`.nvmrc`, `engines`), pnpm 10, Next 15.5.x + React 19.1.x (Next 15 is built for React 19), TypeScript
5.9, TanStack Query 5.90.x, openapi-typescript 7.x + openapi-fetch 0.14.x, Radix primitives (`@radix-ui/react-*`
pinned per package), Firebase JS 12.x, Vitest 3.2, Testing Library 16, MSW 2, Playwright 1.55, `@axe-core/playwright`
4.10. Exact versions go in `package.json` without `^`, with `pnpm-lock.yaml` committed; Renovate off.

Stack: TanStack Query (cache, optimistic updates), openapi-fetch, Radix primitives (Dialog, Popover, DropdownMenu,
Tooltip, Slider, Switch: focus trapping and ARIA), CSS Modules on CSS custom-property tokens (no Tailwind, no MUI),
hand-drawn SVG for the two charts, Firebase JS SDK (modular), Vitest, Testing Library, MSW, Playwright, axe-core.

## 2. What the big screen does better (and the tap-count guarantee)

Rule: **every mobile flow takes the same number of clicks or fewer on web**, and has a keyboard path.

| Flow | Android | Web (mouse) | Web (keyboard) |
|---|---|---|---|
| Categorize one | open row, tap category, Mark reviewed (3) | category, Mark reviewed (2): the queue's first row is already open | digit, then `Enter` |
| Confirm a suggestion | Confirm on Overview card (1) | "Confirm Dining out" (1) | `C` (files, reviews, advances) |
| Next item | auto-advance | auto-advance | auto; `J`/`K` to move |
| Categorize 20 similar | 20 × 3 | select (shift-click range) → Set category → pick (≈4) | `X` per row, `Shift+X` range, `B` bulk menu |
| Always categorize merchant | checkbox + category | same, in the detail pane | `A` toggles it |
| Find a transaction | Search field | Search, plus sortable columns | `/` focuses search |
| Sync now | pull to refresh | Sync button in the top bar; refetch on window focus | `Shift+R` |

Big-screen patterns:
- **List + detail split** (Review, Transactions ≥ 1200px): selecting a row fills the right pane; the list keeps its
  scroll and selection. Below 1200px the detail is a full route (phone) or a right drawer (tablet).
- **Review is a first-class nav item** (badge = needs-review count). Phone width keeps Android's 4 tabs (Review via the
  Overview card and the "Needs review" chip).
- **Transactions as a table** at ≥ 1024px: Date · Merchant · Category · Labels · Account · Amount, sortable, sticky
  header, summary footer from `/v1/transactions/summary`.
- **Bulk actions** (`POST /v1/transactions/bulk`): checkbox column, bulk bar (Set category, Add label, Mark reviewed,
  Clear), Undo in the toast. Web-only power; same server rules.
- **Inline edits**: the category cell opens the category popover in place; Edit budgets amounts edit inline.
- **Side-by-side**: Budgets + selected category's transactions; goal list + goal panel; Retirement chart, people and
  income dock in columns.
- Bottom sheets become **popovers** (pickers), **side panels** (goal, account settings) or **dialogs** (forms,
  confirmations): same content and order as the Android sheet, never an extra screen.
- **Shortcuts help** (`?`) and a **command palette** (`Cmd/Ctrl+K`, P5).

**Keyboard model.** Review/Transactions have two key scopes: the **list** (a `ul` with roving tabindex) and the
**detail container** (the `aside`'s own focusable heading/region). The single-key shortcuts (`J`/`K`, digits, `C`,
`A`, `X`, `L`, `N`, `S`) and the global `Enter` = Mark reviewed fire **only when focus is on a list row or on the
detail container itself**, never when a control (button, checkbox, chip, link), text field, menu or dialog has focus:
there `Enter`/`Space` activate that control as usual. Digits map to the category picker's visible order, which is
Android's: the suggested category first (`1`), then the rest in display order; with no suggestion, display order
from `1`. `0` = Uncategorized, `M` = More categories…. A digit **files only** (as a click does); on an Uncategorized
row, digit + `Enter` files it and marks it reviewed (2 keys, same as a suggested row). `C` exists only when the row
has a suggestion (the button "Confirm Dining out" shows `C`); otherwise it's inert and the hint isn't shown.
Keys are shown next to their buttons (`kbd`); Accounts › **Keyboard shortcuts: on/off** (WCAG 2.1.4); browser and
screen-reader keys are never taken.

## 3. Information architecture and routes

| Nav | Route | Contents (Android source) |
|---|---|---|
| Overview | `/?month=2026-11` (any month that has started) | Calendar button → Year in review, Spent hero (its link: "N transactions need review" → Transactions › Needs review, else Recent transactions), Top categories (a row → `/budgets/category/?…&from=overview`, back to Overview), Retirement card (above the account card), account card (`feature/overview`) |
| Review `6` | `/review?id=` | Needs-review queue + detail pane; "All caught up" (`TransactionsRoute(needsReview)` + detail `fromReview`) |
| Transactions | `/transactions?q=&month=&from=&to=&category=&account=&label=&review=&pending=&sort=&tx=` | Table/list, filters, bulk; `tx` opens the detail pane |
| Budgets | `/budgets?view=spending\|saving\|bills&month=&goal=` | Spending, Saving (goals), Bills (`feature/budgets`, `goals`, `bills`) |
| Rules | `/rules` | List, editor dialog, reorder, Run all rules |
| Retirement | `/retirement` | Chart/table, people, income dock, editors |
| Accounts | `/accounts` | Connections, Plaid Link, accounts, set aside, categories & labels, devices, sign out, delete account, appearance, shortcuts, dev tools |

Secondary: `/sign-in` (also the Firebase email-link continue URL), `/transaction?id=` (phone detail),
`/transaction/split?id=` (phone; dialog on desktop), `/budgets/edit?month=`, `/categories`, `/retirement/add`,
`/budgets/category?month=&category=&tx=` (one category's month: budget, graph, purchases; from a Budgets row below 1024px
and from the desktop panel), `/year?year=&month=` (Year in review; `month` is the Overview month Back returns to),
`/plaid/oauth` (Plaid OAuth return). Ids are query params, so static export needs no `generateStaticParams`.
URL is state (filters, month, selected row, open panel), so back/forward, reload and links work.

## 4. Responsive breakpoints

| Name | Width | Layout |
|---|---|---|
| phone | < 640 | Android layout: 16px gutter, bottom tab bar, bottom sheets, full-page detail with Mark reviewed docked. 48px targets. |
| tablet | 640–1023 | 72px icon rail with labels; one content column (max 720); detail/goal panels as 480px right drawers. |
| desktop | 1024–1439 | 232px sidebar; content max 1200; split panes from 1200 (list 440px, detail ≥ 520px). |
| wide | ≥ 1440 | Same, content max 1360, centered. |

Container queries decide row stacking, so a 440px pane renders rows like a phone. No clipping at **200% zoom** or
**150% text** (root 24px): rows stack where Android uses `isLargeFontScale()`. Sizes in `rem`.
**Target sizes:** 48px on `pointer: coarse`. On fine pointers every control has a **≥ 32×32px hit area** even when it
draws smaller: checkboxes (18px box), row checkboxes, filter chips, month arrows, chip remove buttons and icon buttons
get it from a centered `::after` (`.hit::after{content:"";position:absolute;inset:50% auto auto 50%;width:max(100%,32px);height:max(100%,32px);transform:translate(-50%,-50%)}`), with ≥ 8px between targets; the focus ring always fits.

## 5. Design system on the web

Source of truth stays `ui/designsystem/` + CLAUDE.md. `web/src/ui/tokens.css`:

```css
:root {                         /* light */
  --ground:#F6F6F3; --surface:#FFFFFF; --ink:#17181A; --muted:#55575C; --hairline:#DADBD6;
  --accent:#2153C4; --accent-soft:#E6ECFA; --on-accent:#FFFFFF; --success:#1E6B45;
  --warning:#A9480A; --warning-soft:#FBEBDD; --danger:#B3261E; --on-danger:#FFFFFF; --scrim:#17181A66;
  --series-1:#2A78D6; --series-2:#1BAF7A; --series-3:#EDA100; --series-4:#E87BA4; --series-5:#008300;
  --series-6:#6250D6; --series-7:#0097B2; --series-8:#B23FC2; --series-9:#8A9A00; --series-10:#9B3B74; --series-other:#9C9A92;          /* person 0 = series-6, person 1 = series-2 */
  --r-card:12px; --r-control:8px; --r-pill:999px; --r-sheet:16px;
  --s-1:4px; --s-2:8px; --s-3:12px; --s-4:16px; --s-5:24px; --s-6:32px;
}
/* dark: same names; values from DarkQsColors (ground #111214, surface #1B1C1F, ink #ECECEA, muted #A4A6AB,
   hairline #35373B, accent #8FADF2, accent-soft #1F2B4A, on-accent #0F1A33, warning #F2A46E/#3A2416,
   danger #F2B8B5/#601410, success #6FCB9B, series #3987E5 #199E70 #C98500 #D55181 #0CA30C #9085E9, other #6E7075) */
@media (prefers-color-scheme: dark) { :root:not([data-theme="light"]) { /* dark values */ } }
:root[data-theme="dark"] { /* dark values */ }
```

`--success` is Android's existing `Color.kt` token, used **only** where Android uses it ("Connected", "Fully
allocated"), always with an icon + words. CLAUDE.md's palette doesn't list it yet: **Matt to decide whether to add it
there** (this plan doesn't edit CLAUDE.md). Theme: System / Light / Dark in Accounts › Appearance. A token test asserts
≥ 4.5:1 for every text/background pair in both themes.

Usage rules carry over verbatim: warning only for over budget, needs re-auth and Free to spend below $0; danger only
for irreversible actions; series colors only for the Budgets spending bar + its squares and Retirement; 1px
hairlines; no gradients, emoji or text glyphs as icons (✓, ↻ are SVG icons); popovers/dialogs get one soft shadow
`0 8px 24px rgb(0 0 0 / .12)`, the only one. Never color alone.

Type (`next/font/local`, the OFL files from `android/app/src/main/res/font`): Space Grotesk 600 headings, Inter
400/500/600 body, `tabular-nums` on amounts. Scale 1:1 from `QsTypography` (screenTitle 26, heroAmount 34,
detailTitle 24, monthTitle 18, cardTitle 17, body 15, label 14, caption 13, amount 15/600); desktop adds pageTitle 28
and table text 14.

Components (`web/src/ui/`), named after their Compose twins: `Button` (primary/secondary/text/destructive,
`loadingText`), `IconButton` (requires `label`), `Card`, `ListCard`, `TransactionRow`, `NavigationRow`, `OptionRow`,
`CheckboxRow`, `Switch`/`LabeledSwitch`, chips (`NeedsReviewChip` accent-soft + dot, `PendingChip` dashed + clock,
`SuggestedChip` **neutral variant**: surface fill, hairline border, no dot, so it never reads as Needs review;
`SplitChip`, `LabelChip`, `PaidFromChip`, `CategoryChip` (uncategorized = dashed), `RollsOverChip`),
`BudgetProgressRow`/`Bar`, `SpendingBar`, `SegmentedControl`, `MonthSwitcher`/`MonthGridPicker`, `Stepper`,
`Slider`, `TextField`/`MoneyField`/`SelectField`, `PickerList`/`CategoryPicker`, `Sheet` (dialog / side panel /
bottom sheet by breakpoint, one API), `ConfirmDialog` (`destructive`), `Toast` (Undo), `InlineErrorBanner`,
`ErrorState`, `EmptyState`, `CaughtUpState`, `Skeleton`, `OverByText`, `ConnectionStatusText`, `Kbd`, and web-only
`DataTable`, `BulkBar`, `SplitPane`, `SideNav`, `ShortcutHelp`. Icons: `QsIcons` exported to SVG (`currentColor`).
`NavigationRow heading={3}` (only with `expanded`) is a **group heading: the top row of its own `ListCard`** (Accounts'
"Cards and loans"; design/account-list-hierarchy): `<h3>` around the button (WAI-ARIA accordion), Space Grotesk 600 at
`--t-group` / `--lh-group` (15 / 1.3), min-height `--group-row-min-h` (3.25rem, 52) with 8px above and below; at large text the
trailing count moves under the title. The `ListCard` draws the hairline under an open header; the rows' list draws the ones
between rows (`.balanceList > li + li`). Related group cards sit 12px apart on the ground under the Section `h2` and its
optional `description` caption ("5 of 5 accounts active"). Twin of Android's `ExpandableNavigationRow(groupHeading = true)`.
Overlays (`Sheet`, `ConfirmDialog`, any new Radix layer) must ignore outside interaction on toasts: `onInteractOutside`
calls `isToastTarget` (Toast.tsx, `[data-toast]`) and prevents the dismiss, so Undo never closes what it undoes.

Accessibility rules (each enforced by a test in §8):
- Focus: `:focus-visible` ring 2px `--accent`, 2px offset, on every interactive element. Full-width buttons in a `ListCard`
  (which clips) draw it 2px inside; group headers and account rows also round it to `--r-card`, so no corner cuts it.
- Landmarks: `nav`, `main`, `aside` ("Transaction details"); skip link; one `h1`; card titles `h2`.
- Lists: transaction lists and the review queue are `ul`/`li` with **roving tabindex** (arrows/`J`/`K` move, `Enter`
  opens) and `aria-current="true"` on the open row; not `role="listbox"`. Tables are real `<table>`s, sortable
  headers are buttons with `aria-sort`; checkboxes labelled "Select Chipotle, $23.85".
- One accessible name per one-thing row (Android's TalkBack sentence).
- Live regions: toasts `role="status"`; after Mark reviewed one polite region announces "Filed Chipotle as Dining out.
  Next: Amazon, $34.99. 4 left." and focus moves to the new detail heading.
- Bars: `role="meter"` + `aria-valuetext` (Android's `stateDescription`); the spending bar and retirement chart have
  table alternatives.
- Dialogs trap focus, close on Esc, return focus. `prefers-reduced-motion` draws final states.

## 6. Auth and security

- **Firebase web** (project `qualityspend`): Google and Apple via `signInWithPopup` (redirect fallback where popups are
  blocked), email link (continue URL `/sign-in`). `browserLocalPersistence` (Firebase keeps its refresh token in
  IndexedDB; we store no token). `getIdToken()` per request.
- **401 handling**: on `401 unauthorized`, one **single-flight** `getIdToken(true)` (concurrent 401s await the same
  promise), then each failed request retries once. A mutation that gets 401 is retried once after the refresh; if the
  retry fails, its optimistic patch rolls back and the session ends. **Terminal codes are never retried**:
  `device_signed_out` and `account_deleted` (401 codes in `api/openapi.yaml`), and `unauthorized` after the retry →
  cancel in-flight queries, clear the query cache and `sessionStorage`, Firebase sign-out, `/sign-in?reason=…`.
  Tests: N parallel 401s cause one refresh; `device_signed_out` causes zero refreshes and one sign-out.
- **Dev user**: only when `NEXT_PUBLIC_DEV_AUTH=1` **and** the API base is local (`localhost`, `127.0.0.1`,
  `*.localhost`); `dev-<name>` in `sessionStorage`; optional API URL override. Build-time flag, so prod tree-shakes it;
  **CI greps the production bundle and fails if it contains `dev-` auth code or the dev sheet's strings**. The server
  refuses `dev-` outside `APP_ENV=local` anyway.
- **Device**: `X-Device-Id` = random UUID in `localStorage`; `X-Device-Name` "Chrome on Mac"; platform `web`.
  `GET /v1/me` registers it; "Sign out of this device" = `DELETE /v1/devices/{self}` + Firebase sign-out.
- **XSS is the main risk** (it would expose the Firebase refresh token in IndexedDB). Mitigations: CSP with
  `script-src 'self'` + **per-file SHA-256 hashes** for Next's inline bootstrap (static export can't use nonces; a
  build step writes the hashes into the host's header config), `https://cdn.plaid.com/link/v2/stable/link-initialize.js`
  as the only third-party script (exact URL; Plaid doesn't version-pin it, so it's allowed by full path), `apis.google.com`
  only if the popup flow needs it; `require-trusted-types-for 'script'` with one default policy; `frame-src`
  Plaid + `<project>.firebaseapp.com` + appleid; `connect-src` API origin + `*.googleapis.com`; `object-src 'none'`;
  `base-uri 'none'`; `frame-ancestors 'none'`; `Referrer-Policy: strict-origin`. No `dangerouslySetInnerHTML`
  (lint ban). No third-party analytics. CSP must be an HTTP **header** from the host (§11 names where).
- **Plaid**: the browser holds only a short-lived `link_token` and Link's `public_token` (exchanged at once by the
  server, which validates it with Plaid). Access tokens never leave the server. OAuth: the server picks
  `redirect_uri` from its **config allow-list per environment**, never from a client value; the `link_token` kept in
  `sessionStorage` for the OAuth round trip is **removed on use** (and on any Link exit).

## 7. Data layer

```
openapi-fetch client (headers, 401 single-flight, 426, error mapping)
        ▼
src/data/<area>.ts   query keys + hooks, mirroring shared repos
        ▼
TanStack Query cache  (staleTime 30s, refetchOnWindowFocus, refetch after Sync now)
        ▼
screens (format with src/display/*, never compute)
```

- **Headers**: `Authorization`, `Content-Type`, `X-Device-Id`, `X-Device-Name`, `X-Device-Platform: web`,
  `X-Client-Platform: web`, `X-Client-Version` (package version + git sha), `X-Time-Zone`. **CORS contract**:
  `Application.kt` installs CORS only when `CORS_ORIGINS` is set, and allows exactly these headers (explicit list:
  Authorization, Content-Type, X-Device-Id, X-Device-Name, X-Device-Platform, X-Time-Zone, X-Client-Version,
  X-Client-Platform) and GET/POST/PUT/PATCH/DELETE. The web sends nothing else. A backend test sends a preflight with
  every header the web uses from an allowed origin and expects success (and a disallowed origin gets none).
- **Versions**: `MIN_CLIENT_VERSION_WEB` (gap 2); `X-Client-Platform` is the enum `ios|android|web` in the spec; the
  server keeps letting unknown platforms through (today's `ClientVersion.kt` skips platforms without a minimum).
  426 `upgrade_required` → blocking banner with **Reload**. `/version.json` is a static file written at build time
  (no auth, no API call), polled on window focus to prompt a reload before a 426.
- **Query keys** mirror the repositories: `['me']`, `['devices']`, `['connections']`, `['overview', month]`,
  `['budgets', month]`, `['transactions', filter]` (infinite, cursor), `['transactions','summary', filter]`,
  `['transaction', id]`, `['reviewQueue']`, `['categories', {archived}]`, `['labels']`, `['rules']`, `['goals']`,
  `['goal', id, 'entries']` (infinite), `['bills', month]`, `['bills','history', typeId, month]`, `['retirement']`.
- **Optimistic updates** (the set Android has: categorize, review, labels, note, excluded, splits, bulk, rule
  enabled/reorder, category reorder, goal edits/ledger/pay from goal, retirement edits, sign out device):
  - `onMutate` first `cancelQueries` for every key it will patch, then applies **per-row patches**: the transaction
    is replaced in place inside every cached infinite page (`setQueriesData({queryKey:['transactions']})` maps
    `pages[].items`; cursors and page boundaries are never touched), in `['transaction', id]`, the review queue and
    Overview's preview/count.
  - Membership: a row that stops matching a filtered list (reviewed in `review=1`, filed out of the filtered
    category) is **removed at once** from that list (that's the Review flow's collapse-out); a row whose month or
    sort position would change is kept in place until settle. Removal from a page may leave it short; the next
    `loadMore` uses the server cursor as is.
  - Writes are **serialized per transaction id** (a small per-id promise queue), so a quick category + Mark reviewed
    land in order and a rollback can't undo a later write.
  - `onError` applies the row's **inverse patch** (the row as it was before this mutation) only if no newer write
    touched that row; otherwise it invalidates the affected keys. No whole-snapshot restore. Then `.message`.
  - `onSettled` invalidates per the freshness map. Optimistic numbers (review count, Overview counts, a goal's saved
    amount) are **transient**: always replaced by the server's values on settle.
- **Freshness map** (= `CacheCoordinator`): transaction/category/rule/budget write → `overview` + `budgets` for observed
  months; goal writes → `goals`, `overview`, `connections`; a sync → everything except `me`/`devices`/`retirement`.
- **Errors**: `src/api/errors.ts` maps `ErrorResponse.code`/status to the `AppError` cases (`offline`, `unauthorized`,
  `device_signed_out`, `account_deleted`, `needs_reauth`, `duplicate_name`, `duplicate_rule`, `split_mismatch`,
  `already_linked`, `not_found`, `validation(message, field)`, `upgrade_required`, `plaid`, `server`) with
  `readMessage` for loads/refreshes/syncs and `message` for saves, word for word from the `:shared` golden JSON.
  Offline = `fetch` TypeError or a 15s timeout.
- **Display**: `src/display/` ports only formatters (money, `dayHeader`, `ago`, `monthTitle`, `connectionSubtitle`,
  `deviceSubtitle`, chip and accessibility sentences), tested against `:shared`'s golden JSON. Anything that decides a
  number or status comes from the server.
- **Plaid Link**: script loaded once; link (`link-token` → Link → `exchange`), fix (`itemId` → update mode →
  `reauth-complete`), OAuth return on `/plaid/oauth`. Messages from Android's `PlaidLinkController`.
- **Loading/error states** as Android: `Skeleton`; `ErrorState` + Try again; `InlineErrorBanner` over cached data.

## 8. Testing

| Layer | Tool | What |
|---|---|---|
| Golden parity | Vitest + `:shared` export | formatters, error messages and fixture screens' expected strings equal `web/test/golden/*.json` |
| Unit | Vitest | error mapping, single-flight refresh, per-id write queue, inverse patches, filter ⇄ URL, keyboard scopes |
| Component | Testing Library + MSW (typed from `schema.d.ts`) | each screen's states; optimistic write → failure → row restored in every list; Undo; live-region text asserted after Mark reviewed |
| Visual | Playwright screenshots | every screen in light, dark, 150% text at 1280 and 390; fixtures = November 2026 fake data |
| A11y | `@axe-core/playwright` + scripted keyboard runs + manual VoiceOver per phase | zero serious/critical; keyboard-only queue clearing |
| Contract | CI: spec regen + `git diff --exit-code`; `tsc`; spec-typed MSW handlers; backend CORS preflight test | |
| Security | Playwright against the built export served with the host's header config | CSP/Trusted Types/frame-ancestors headers present; no CSP violations on any screen; dev-auth bundle grep |
| E2E (local) | Playwright vs `./gradlew :backend:run` + `sandbox-link.sh` | sign in, link Sandbox bank, triage, budget, rule |

**`:shared` golden export** (P0 deliverable, required CI step): a `:shared` task writes `FakeQualitySpendData` as wire
JSON (`web/test/fixtures/`) and, for those fixtures, the display tests' expected strings plus `AppError` messages
(`web/test/golden/`). CI runs it and fails on a diff, so Android and web can't drift silently.

## 9. API gaps (list only; built in W0.5 unless noted)

1. **Plaid web OAuth**: link-token gains `platform: web`; the server chooses `redirect_uri` from a per-environment
   allow-list (config), registered in the Plaid dashboard.
2. **Minimum web version**: `MIN_CLIENT_VERSION_WEB` (and IOS); `X-Client-Platform` as an enum in the spec.
3. **Goals derived**: next contribution (date + amount after increases), projected reach month, effective
   contribution, paused-by-account, `canPause`/`canWithdraw`/`canPayFrom`, schedule/progress text.
4. **Goal editor preview** `POST /v1/goals/preview`.
5. **Retirement preview** `POST /v1/retirement/preview` (settings/person overrides → `projection`).
6. **Free to spend**: `AccountDto.spendableCents`, `freeToSpendCents`, breakdown lines.
7. **Budget month**: `spentInBudgetedCents`, percent, days left; `BudgetLineDto.status` + `percent`.
8. **Bills**: `billsTotalCents`, `withholdingTotalCents`, `leftCents`; history `average/high/low`.
9. **Transactions table**: `sort` (`date|amount|merchant`, `asc|desc`), filters `excluded`, `categorySource`, multiple
   `category`.
10. **Bulk**: `removeLabelIds`, `excluded`, `reviewed: false`; `filter` instead of `ids` ("Select all 214 matching");
    response returns each row's previous state; `POST /v1/transactions/restore` for Undo.
11. **Review queue**: confirm `needsReview=true` order equals the app queue and allows `limit=200`, or add
    `/v1/review-queue` with `count`.
12. **Config only**: `CORS_ORIGINS` per environment; Firebase authorized domains; email-link continue URL.

Rules for the new endpoints:
- **Previews (4, 5)** are pure: stateless POSTs with the draft as the body, **no writes**, owner-scoped (a draft that
  names an account or person must be the caller's: 404 otherwise), rate-limited per user (e.g. 10/s), and the web
  debounces (~150ms while dragging, immediate on release). They run the same `GoalMath`/`RetirementMath` the server's
  writes use. **Android keeps its shared local math for previews**: it is the same `:shared` code the server runs,
  never a forked implementation, so no Android change is needed.
- **Bulk (10)**: filter-based bulk resolves ids server-side through `VISIBLE_TRANSACTIONS` + ownership, with a hard
  cap (e.g. 1,000 rows; above it 400 with a message). Restore/Undo checks ownership **per row** (others' or hidden rows
  are skipped and counted, never 403-leaked) and restores `category_source` exactly, so a `manual` category stays
  `manual` and rules never overwrite it.

**Android local math that remains (optimistic or typing only)**: review counts and Overview counts after a write,
a goal's saved amount after add/take out/pay, split balance while typing, Edit budgets' typed total, goal editor and
retirement editor/wizard/slider previews (shared `GoalMath`/`RetirementMath`). Everything else Android shows moves to
the W0.5 fields.

## 10. Build phases (each shippable; done = criteria met + tests green)

**P0 Foundations.** Needs gaps: none. `web/` scaffold with the pins in §1, TS strict, static export
(`trailingSlash: true` so `/plaid/oauth/` and `/sign-in/` are real `index.html` files any static host serves; no
rewrites needed except the host's SPA fallback for unknown paths → `404.html`); every page that reads
`useSearchParams` sits under a `<Suspense>` boundary (static export build fails otherwise); tokens, fonts, icons,
core components + `/_catalog` (dev only); API client, generated types, contract CI; error mapping, headers, 401
single-flight, 426 banner, `/version.json`; dev-user sign-in; app shell; theme switch; **`:shared` golden export
task + CI step**.
*Done:* dev user signs in locally; devices list shows "Chrome on Mac · web"; `next build` passes with Suspense rules;
`/plaid/oauth/?oauth_state_id=x` and `/sign-in/?apiKey=x` load from the export on a plain static server; golden
parity tests pass; catalog snapshots (light/dark/150%) have zero axe serious/critical issues.

**W0.5 Backend (before P1).** Ships gaps 2, 3, 6, 7, 8, 9, 10, 11 (and 1, 4, 5, ready for P2/P4/P5), the
platform-neutral `readMessage` in `:shared`, and the server-computed fields' adoption **in the same change** on
Android (its display reads the new fields; local math only where §9 lists it). `CONTRACT.md`, README API table and
`api/openapi.yaml` (`:backend:openApi`) updated together; golden DTO JSON updated.
*Done:* `:backend:test` (incl. spec freshness + CORS preflight), `:shared:jvmTest`, Android unit + `verifyPaparazziDebug`
green with no snapshot changes beyond the read-error wording; new fields covered by backend tests.

**P1 Triage.** Needs gaps 3, 7, 9, 10, 11 (Overview's Saving card and budgets use 3 and 7; Retirement card uses the
`projection` already in `GET /v1/retirement` since f6f173c). Overview (all cards, month picker), Review split pane +
keyboard model + Confirm, Transactions list/table with filters, sort, search, summary, infinite scroll, detail pane
(category, Always categorize, labels incl. new label, note, exclude, Undo), bulk select + bulk bar.
*Done:* categorize = 2 clicks or digit + `Enter` (Playwright counts input events); clearing the 6-item fixture queue
keyboard-only passes, with the live-region text asserted after each item; a failed write restores the row in every
cached list (component test); screen strings equal the golden JSON.

**P2 Accounts and real sign-in.** Needs gaps 1, 6. Firebase Google/Apple/email; connections (status, Sync now, Fix),
Plaid Link (new, fix, OAuth return), Manage Plaid accounts, account settings (shown, count in Overview, credit limit,
set aside breakdown), devices, sign out, delete account (destructive dialog), dev tools (local only), appearance,
shortcuts setting.
*Done:* a Sandbox bank links and fixes from the browser and shows on the emulator; `sessionStorage` holds no link token
after the OAuth return (test); terminal-code test passes.

**P3 Budgets and categories.** Needs gaps 7, 8. Budgets Spending (bar + table alternative, uncategorized, rows),
month switcher, Edit budgets, month override, Manage categories (incl. keyboard reorder), split editor, Bills.
*Done:* budget and bills numbers equal the golden JSON for November 2026; keyboard reorder test; **lint rule bans
arithmetic on `*Cents`, `*Bp`, goal and retirement fields** outside `src/display` formatters and the split-balance
helper.
*As built (P3b), where the web differs from Android:*
- Category edit saves in one `PATCH /v1/categories/{id}` with only the changed fields (Android: one call per field).
- Reorder sends the active order with the archived ids appended (the server wants every category once). `:shared`'s
  `CategoriesRepository.reorder` now does the same for Android and iOS; Android used to send active ids only, which the
  server refused once anything was archived. Reorder also works by dragging, next to Move up / Move down.
- Category Merge is deferred (Android has it in the editor).
- The split editor has no labels section; labels stay on the transaction detail.
- Bills matches Android's `BillsScreen` / `BillSheet`: cards, totals and month math as the server sends them, the
  12-month chart, a bill's label, the month's amount in a card's sheet (withholding, or a bill until its labeled
  transaction posts; Remove amount for one typed this month), "Balance before" (saves on Enter or leaving the field;
  blank clears it) and a past month's lock (hides both until opened, for this visit). Amounts and the balance show at
  once and roll back on failure. Not built: card icons.
- Bills setup (`design/bills-setup/plan.md`, phase B4). **Built: B4a, everything under the screens, and B4b, the screens. Not deployed yet.**
  - Words and rules: `src/display/billsSetup.ts` and `billsEditing.ts` (ports of `BillsDisplay.kt` and `BillsEditing.kt`),
    checked against every part of `web/test/golden/bills-setup.json`. The "shapes" month's Gas in `bills.json` is a bill with
    its label again ("Nothing posted").
  - Data: `BillsWriter` in `src/data/bills.ts` (`useBillsWriter()`), the twin of `BillsRepositoryImpl`. A month in the cache is
    the server's answer with the changes under way drawn over it. Every write refetches the charts, and all but a balance the
    months, so screens don't refetch after one. Clearing the query cache ends its session: nothing from before is sent or stored.
  - Test server: `test/fakes/billsServer.ts` replays `web/test/golden/bills-rules.json` in vitest, and answers Bills in
    `e2e/support.ts` with fresh state per test (`test/fakes/billsStarts.ts`).
  - Screens (`src/features/budgets/`): `Bills.tsx` (sections, edit mode, which sheet is open, where focus and the scroll go),
    `BillCards.tsx`, `BillSheets.tsx`, `BillChart.tsx`, `BillsGuide.tsx` (its pictures; `ui/components/GuideSheet.tsx` is the
    walkthrough, kept out of the `@/ui` barrel so other pages don't load it). Edit mode is component state, not in the URL.
  - Where the web differs from Android: an existing label picked in the card's sheet closes the list at once (a new one waits
    with "Creating…"); rename, the label list and New label open over the card's sheet instead of replacing it; Enter in
    withholding's name goes on to the amount while that's empty; removing a card moves focus to its neighbor.
- A negative "Left" on Bills uses the warning color with its triangle, as Android's `BillsScreen` `MonthMath` does.
  Matt approved it, and CLAUDE.md's warning list now allows it (commit c4d59ed).

**P4 Rules, savings goals, pay from savings.** Needs gaps 3, 4. Rules (editor with `RuleDraft.problems` rules, enable,
reorder, apply to past, Run all rules); goals (panel, new/edit incl. paycheck picker + auto increase, add/take out,
history paging, completed, pause, delete); Pay from savings + Keep/Take out.
*Done:* goal panel strings equal the golden JSON for Couch and Summer trip; rule-filed rows leave Review (E2E).
*As built (P4a, Rules), where the web differs from Android:*
- `/rules/` lists the rules in run order: number, When, Then (category and label chips), the on/off switch and Edit;
  from 768px When and Then sit side by side, as the wireframe's columns. Reorder, Run all rules and Add rule are in
  the page header (Android has Add / Run all under the list). The rule's text also opens the editor, but only the
  Edit button is a tab stop.
- Reorder is Manage categories' mode (Move up / Move down per row, or drag the row's text), now one shared
  `ReorderList` in `src/ui/`; the wireframe's "Space to lift" handle isn't built. Moves are announced ("Rule moved to
  position 1 of 3.").
- The editor is Android's sheet as a dialog (bottom sheet on phones), same order; the category list is a picker sheet
  (Android's in-sheet step). Enter in the value, or Ctrl/Cmd+Enter anywhere in the form, saves; no visible ⌘↵ hint.
  Save checks `RuleDraft.problems` (ported to `src/display/rules.ts`, golden-tested via `RulesGolden.kt`, which also
  covers `conditionText` and the saved amount value "50.00"). `duplicate_rule` is said under the value.
- Delete's confirmation names an account rule's account instead of its id (Android shows the raw value).
- The field → operator lists (Android `RuleField.operators()`) stay app-side, ported by hand with a unit test; they
  aren't in `:shared`, so they aren't golden-tested.
- Freshness: every rule write refetches rules, Overview and Budgets; a rule applied to past transactions and Run all
  rules also refetch every cached transaction list, detail and the review queue (rule-filed rows skip review). Not
  built: "Matches 7 past transactions" (needs a preview count the API doesn't have).
*As built (P4b, savings goals and Pay from savings), where the web differs from Android:*
- Goals live on Budgets › Saving (`?view=saving&goal=`), as Android: progress rows for active and reached goals,
  "Completed goals N", "New goal" (also a primary button in the page header). Selecting a goal opens its panel beside
  the list from 1024px (focus moves to its name; Esc / Close) and a sheet below that. Panel strings are the server's
  `derived` texts as sent, worded by `src/display/goals.ts` (golden: `GoalsGolden.kt`, Couch and Summer trip and more).
- One dialog at a time, as Android's sheets: Add money / Take money out, a history line's Remove, Completed goals and
  the editor replace the phone's panel sheet while open; closing a panel opened from Completed goals goes back there.
- The editor is one dialog (Android's sheet, same order) with the paycheck picker replacing it while open (choosing
  Paycheck with none picked opens the picker at once). Save runs the shared form check (`GoalFormInput.check`, now in
  `:shared` and used by Android too). The notes under the form are `POST /v1/goals/preview`, debounced 300 ms.
  No accounts: an empty state with Link an account.
- Writes: status, pause, delete and removing a history line are optimistic and roll back; money added or taken out
  and edits wait for the server (the dialog shows "Saving…"), so the web never adds amounts. Toasts carry Undo as on
  Android (Undo of Add money removes that line; Undo of a removed line restores it).
- History: 5 lines, "Show all (N)", then older pages as the list's end scrolls into view (IntersectionObserver).
- Pay from savings sits in the detail's last card, above Leave out of budgets (Android puts it in the Split card; the
  web's Split row is its own card). The picker lists goals with `derived.canPayFrom`; the row then reads "Paid from
  Couch · $212.63 · Left out of budgets" with Remove ("Saving…" while pending). Keep / Take out is asked only for a goal
  that had reached its target and still holds money (`goalPayment`, golden-tested with `paidAmountCents` against shared
  `GoalPayment` / `GoalMath.paidAmount`); a goal still saving keeps what's left. The picker is titled "Pay from savings"
  (Android: "Pay from a goal"); Remove is a 48px target.
  On a phone, selecting a toast's Undo closes the detail sheet (Radix outside click); the Undo still runs.
- No backend changes.

**P5 Retirement and polish.** Needs gap 5. Retirement (chart + table, people, dock with sliders, editors, tax, delete,
Add person wizard), command palette, `?` help, performance, production hosting.
*Done:* chart table and readouts equal the golden JSON for Matt + Kelly; preview requests are debounced (test);
security header test passes against the chosen host's config; Lighthouse JS < 250 KB gz, LCP < 2s on Overview.
*As built (P5a, Retirement and Add a person), where the web differs from Android:*
- `/retirement/` (the Overview card links here; the placeholder is gone) and `/retirement/add/` (the wizard, a page).
  Dock first on narrow screens, a sticky right column from 1024px; "Add a person" sits in the dock there and at the end
  of the page below that (disabled with "A plan covers up to 2 people" at 2, not hidden).
- Every figure is the server's. Android projects edits on the device; the web shows the saved answers plus pending
  ones (`RetirementWriter` overrides) and their figures from `POST /v1/retirement/preview`, debounced 150 ms while a
  slider moves and sent at once on release or a tap-save. Each preview is its own query (keyed by the request), so a
  late answer can't replace a newer one (tested). Saves roll back on failure unless a newer edit owns the field.
- The delete dialog's "Household income drops to $X" and the wizard's Dates / Years / review figures are previews with
  everyone saved zeroed (balance, pay, contributions 0): the household without them / with the new person alone.
  Adding and deleting wait for the server ("Saving…" / "Deleting…").
- The chart is an SVG `role="slider"` (arrows, Page Up/Down, Home/End, drag) whose value text is the readout, plus
  "Show as table" (a real table, golden-equal). Person colors only here (`--person-1/2`).
- One Undo toast per tap-save visit when person settings close, as Android. No "Settings" header button and no 1.5×
  collapse of the Returns block (it fits). `Slider` and `Stepper` are new design-system components, not yet in the
  catalog. Lists in person settings show no hairlines between NavigationRows (an existing ListCard/NavigationRow CSS
  clash, also in Goals; left for a design-system fix).
- `:shared`: `RetirementScreenDisplay.withdrawalStartsAtAge` and a `RetirementDisplay.review` overload taking the
  projection (Android uses both); `RetirementGolden.kt` exports `retirement.json` and the previews fixture the e2e mock
  answers from. No backend changes.
*As built (P5b, command palette, `?` help and performance), where the web differs from the plan:*
- Palette: Cmd+K (Mac) / Ctrl+K (elsewhere; Ctrl+K on a Mac is left to text fields), or "Jump to… ⌘K" at the foot of
  the sidebar (an icon on the tablet rail), as the wireframe. A dialog pinned near the top (a bottom sheet on phones,
  which reach it with a hardware keyboard; there's no phone opener, Android has no palette). An ARIA 1.2 combobox over a
  grouped listbox: Go to (the sidebar's screens plus Saving goals, Bills, Edit budgets, Manage categories), Actions
  (Sync now, Run all rules, Add rule, "Add money to <goal>" per goal holding money, Keyboard shortcuts), Theme, and from
  2 letters Transactions: `GET /v1/transactions?search=&limit=5` after 200 ms, then "All transactions matching …".
  Words must start a word of the title or its keywords (inside one from 3 letters). Commands run after the dialog
  closes: a screen gets focus on `main`; Add rule / Add money navigate and ask that screen to open its dialog (a
  one-shot intent, not URL state, dropped after 10 s); Sync now and Run all rules report in toasts; focus otherwise
  returns where it was. Cmd/Ctrl+K stays on with Keyboard shortcuts off (a chord, not WCAG 2.1.4's character key);
  only the single-key hints go.
- Help: every app shortcut by screen (Everywhere, Review and Transactions lists, Review, Transactions, Rule editor),
  drawn from the tables in `src/ui/keys.ts` that the handlers match (roving list, review keys, selection keys, `/`,
  Esc, Cmd/Ctrl+Enter in the rule editor); a unit test fails if a row's keys don't do what it says. `?` opens it
  anywhere except in a text field or a dialog; also "Shortcuts ?" under the name in the sidebar and Review's header
  button. Off: `?` and "Shortcuts" go, the help (via the palette) says single keys are off. Native widget keys
  (sliders, the Retirement chart's slider keys, menus) aren't listed. Shift+R (Sync now, §2) is not built: the palette
  has Sync now.
- Performance: Overview's first-load JS went from 213.3 KB to 192.3 KB gzipped (all routes' first-load JS, measured
  from the build manifests: `pnpm perf`). Overview had been importing the Transactions screen (for `localToday`, now
  `src/data/today.ts`); Plaid's script loader is its own chunk (`plaidScript.ts`, loaded when Link opens); Firebase
  was already a lazy import; the palette and help load on first use (fetched when the page is idle). `pnpm build`
  fails over 250 KB or when Plaid, Firebase, Retirement chart, palette or help code is in Overview's first load
  (`scripts/assert-bundle-budget.mjs`). LCP is measured by `e2e/perf.spec.ts` with the browser's Performance API at
  4× CPU slowdown, mocked API: about 0.35 s (the spent amount). It runs on the e2e build (`next build` with the dev
  sign-in, since a production build can only sign in with Firebase), not `out/`. No Lighthouse.
- Re-recorded desktop snapshots show the new sidebar foot; they also pick up earlier changes that had been within the
  screenshot tolerance (Budgets' Manage categories card, goal-list hairlines, Review's Split card).


**Upcoming expenses** (design/upcoming-expenses/plan.md phase 5; Android 9d03472, iOS 2dd3e1e are the reference).
*As built, where the web differs from Android:*
- Overview's Upcoming card sits under Top categories (the left column from 1024px; before Saving on narrower screens),
  current month only, hidden when nothing recurs; Retirement stays directly above the account card. `/upcoming/` is one
  column (720px at most) with Late, Next 30 days (its total), Later, Date unknown, "Not recurring · N" (opens in place,
  Bring back per merchant) and the info note. Sync now in the page header stands in for pull to refresh.
- The series is `Sheet variant="panel"`: a right-hand panel from 640px, a bottom sheet below. A charge opens
  `/transactions/?tx=`. Not recurring closes it and shows a toast with Undo; failures toast `AppError.message`.
- Words are `src/display/upcomingWords.ts` (port of shared `UpcomingDisplay`); the card's and page's state picks
  (hidden, refetching placeholder, error, stale) are `upcomingViews.ts` (port of shared `UpcomingViews.kt`). Both are
  golden-tested (`test/golden-upcoming.test.ts`); `UpcomingGolden.kt` now also exports `views` cases and
  `fixtures/upcoming-charges.json`. Status, sections, card rows and totals are the server's.
- `src/data/upcoming.ts` mirrors `UpcomingRepositoryImpl`: query `['overview','upcoming']` (so a sync, label or rule
  change refetches it), sends the browser's `today`, refetches once the local date passes the list's (`useLocalToday`:
  `visibilitychange`, focus and a midnight timer) and on focus; optimistic dismiss/restore with rollback, written one at
  a time, a list fetched during a write dropped. Restore also refetches transactions (it relabels charges).
- `NavigationRow` gained `amount` (ink, tabular; under the subtitle at large text), shown in the catalog.
- e2e: `e2e/upcoming.spec.ts` on the fixture's day (Sat, Nov 28, 2026; the plan's Dec 11 is the shared word cases'
  day): card, card with nothing due, card error, Overview with the card, page, empty, error, stale (after midnight,
  refetch failing), panel/sheet for a varying and a late series, light/dark/150% at 1280 and 390. The mock's
  `/v1/upcoming` defaults to nothing recurring, so the other Overview snapshots are unchanged.
- Not built: row collapse animation (rows just leave) and the haptic; "Show details" as an action hint (rows carry the
  shared spoken sentence as their name).

**Getting started and Developer options (W4, design/onboarding/plan.md; built Dec 23, 2026, deployed Dec 24, 2026):**
- Getting started on the web uses guide id `welcome_web`: four pages, no alerts page (the browser gets no push). It
  opens by itself from the `(app)` layout (`shell/WelcomeHost.tsx`) once `me` loads and neither `welcome` nor
  `welcome_web` is seen or pending. It waits while `/join` or Plaid Link is open, and Bills' guide waits for it. Skip
  (pages 1–3) and Esc close it; page 4 has ×, Back and Got it. Seen is written once, when page 4 opens or on the first
  way out. Replay: Accounts › Getting started (never PUTs). Its pictures load in their own chunk.
- Seen state (`data/guides.ts`, shared `markGuideSeen` §7.1): localStorage `pending_guides_<personId>` is written before
  the PUT; a 2xx or 400 clears it; 401, 5xx and offline keep it, and every `GET /v1/me` sends it again. Bills uses the
  same path now.
- `/accounts/developer/` Developer options: Show Getting started, Show How to use Bills, and the dev tools (dev builds
  on a local API). Always on in dev builds. On the production site it turns on after 7 clicks on Accounts' version line
  (localStorage `qs.devOptions`, per browser), and a Show developer options switch turns it off again.
- Golden: `test/golden-welcome.test.ts` vs `welcome.json` (words, pages, skip, finish, due, seen grid, shell order,
  DevOptionsUnlock, example data). e2e: `e2e/welcome.spec.ts`.

Parity checklist: Sign in P0/P2 · Overview, Transactions, Detail, Review P1 · Accounts, devices, delete, dev reset P2 ·
Budgets, Edit budgets, Bills, Categories, Split P3 · Rules, Goals, Pay from savings P4 · Retirement + wizard P5 ·
Upcoming expenses (card, page, series panel).

## 11. Hosting (undecided; the plan works on all three)

| | Cloud Run (nginx/Caddy serving the export) | Firebase Hosting (static export) | Vercel |
|---|---|---|---|
| Fit | Same GCP project/IAM/billing as the API | Same Firebase project as Auth | Separate vendor |
| CDN | Load balancer + Cloud CDN (fixed cost) or single region | Global CDN built in | Global edge built in |
| Preview per PR | Build it (tagged revisions) | Preview channels | Built in, best DX |
| Cost at family scale | Low; cold starts mostly avoided by static files | Free tier | Hobby is non-commercial; Pro per seat |
| CSP / headers from | `nginx.conf` / `Caddyfile` `add_header` (generated with the script hashes) | `firebase.json` `hosting.headers` | `vercel.json` `headers` |
| 404 / fallback | `try_files $uri $uri/index.html /404.html` | default `404.html` | default |
| Gotchas | Most setup | No SSR (not needed) | Changing preview URLs: CORS, Firebase domains and Plaid redirect allow-list need a fixed preview domain |

## 12. Open questions for Matt

1. Review as its own desktop sidebar item (phone keeps 4 tabs): OK?
2. Bulk actions are web-only. Should Android get multi-select later?
3. Domain (e.g. `app.qualityspend.com`), and is web sign-up open or invite-only before the first store release?
4. One tokens source (`design/tokens.json` → Kotlin + CSS), or keep `Color.kt` as the source and copy?
5. Add `success #1E6B45` (Connected, Fully allocated) to CLAUDE.md's palette?
6. W0.5 changes Android in the same commit (new fields, neutral read-error text): OK to schedule before web P1?
