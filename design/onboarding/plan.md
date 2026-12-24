# First-run walkthrough ("Getting started") and Developer options

Status: plan, not built (rev 2, Dec 23 2026: review-council must-fix list 1–9 applied). Android first, then iOS and web. Mockup: [`mockups.html`](mockups.html)
(open locally: self-contained, no network; frames A–Q, light, dark, 150% font and the key states).

Matt's ask: a quick, skippable tutorial for new users, shown once after first sign-in, that ends by asking for the
permissions the app needs (notifications). Added the same night: an Accounts › **Developer options** screen that can
launch both walkthroughs (this one and Bills' "How to use Bills") (§9).

Decisions made here with Matt asleep are marked **[D]**; each is also an open question in §10 with the recommendation
taken, so it can be reversed before build.

## 0. Decision summary

- **[D] A bottom sheet, not a full-screen flow:** it is the existing `GuideSheet` (Bills' walkthrough) with a new guide
  id: `welcome` on Android and iOS, `welcome_web` on the web (Claude's call overnight, rev 2; §1.1). Same pager, Next/Back/swipe, "1 of 5", Example tag, large-text stacking and TalkBack behavior. No new
  component; two small parameters (§2.1).
- **[D] Five pages:** Link a bank · Review in three taps · Rules do the rest · Budgets and bills · Get alerts.
  Members (joined someone's family) get the same five with page 1 rewritten (the owner links banks). Web gets four
  (no alerts page: the browser gets no push today, §6).
- **Skip on every page but the last,** in the sheet's header in place of ×. On pages 1–4 its visible label is
  **"Skip to alerts"** and it **jumps to the alerts page** (Claude's call overnight: Matt asked for the permission ask at the end); the spoken
  label is the same words. The alerts page has a labeled close control (×, "Close") in the header and **Not now** in the
  footer. Leaving any other way (swipe down, tap outside, system Back) closes it outright. Seen is written the first time
  the person moves to leave or page 5 opens, whichever comes first (§1.3).
- **The last page asks for the OS notification permission, only on a tap of "Turn on notifications".** This revises
  settings.md §0 / §2.7 ("asked only from the notifications UI"): the welcome's last page is now a second place.
  Still never at launch, never without a tap. Server-side settings are not touched: the defaults already apply
  (events.md §5).
- **Seen state is per person, server-side** (`person_guides`, `PUT /v1/me/guides/{welcome|welcome_web}`), with a local
  pending flag so a failed save never reopens it. Finishing on a phone also covers the web; finishing on the web doesn't
  cover the phone (the phone still owes the alerts page). **[D] Existing users don't get it:** V33 marks both guides seen
  for every person who exists when it runs (§7).
- **The end lands on Overview,** whose `LinkBankCard` is the first thing an owner with no bank sees: Link a bank is
  1 tap after the walkthrough. The walkthrough never opens Plaid itself.
- **Replay:** Accounts › **Getting started** (2 taps). Replays never change seen state.
- **Developer options** (§9): a pushed screen from Accounts, shown on debug builds always and on the production app
  after tapping the version line 7 times (per device). Rows: Show Getting started, Show How to use Bills, and on debug
  builds the existing Remove all transactions (moved here from the bottom of Accounts).

## 1. Goal and flows

A new person understands in under a minute what the app does for them and what to tap, then grants notifications in
one tap. Taps count from the moment the sheet opens by itself (it opens on its own: 0 taps to start). "Skip" in this table is the
header's **Skip to alerts** on phones and **Skip** on the web.

| Flow | Steps | Taps (Android · iOS) | Web |
|---|---|---|---|
| Read it all and allow notifications | Next ×4 → **Turn on notifications** → system **Allow** | 5 + 1 system | Next ×3 → **Got it**: 4 |
| Read it all, no notifications | Next ×4 → **Not now** | 5 | 4 |
| Skip, then allow | **Skip** → **Turn on notifications** → **Allow** | 2 + 1 system | Skip: 1 |
| Skip everything | **Skip** → **Not now** | 2 | 1 |
| Leave at once | swipe down / tap outside / Back (or × on page 5) | 1 | Esc: 1 |
| Then link a bank (owner, no bank) | Overview's **Link your bank** (already on screen) | 1 | 1 |
| Replay | Accounts tab → **Getting started** | 2 | 2 |
| Replay from Developer options | Accounts → Developer options → **Show Getting started** / **Show How to use Bills** | 3 | 3 |

Why Skip lands on the alerts page and doesn't close: the four teaching pages are optional reading, but without the
permission the alerts the person already has on (over budget, upcoming, re-auth) never show, and the only other place to
grant it is two levels deep. One extra tap ("Not now") to leave is the cost, and the label says where it goes. When the
permission is already `Granted` (§2.2) the header shows plain **Skip** (spoken "Skip getting started") and it closes
outright, since the last page would only say "you're set": the only case where the label isn't "Skip to alerts".

### 1.1 When it opens by itself (shared `welcomeDue`)

`welcomeDue(me, platform, pendingSeen, shellBusy): Boolean` is true when all hold:
- `me` has loaded and `me.seenGuides` is non-null (null = older server: never show, as Bills). Unknown strings in
  `seenGuides` are ignored;
- phones: `seenGuides` lacks `welcome`. Web: it lacks both `welcome` and `welcome_web` (a phone finish covers the web; a
  web finish never covers the phone, which still owes the alerts page);
- the local pending-seen set for this person (§1.3) lacks the guide;
- nothing above it in the shell order (§1.4) is open or waiting (deep link, re-auth / Plaid Link, Join a family), and
  this run didn't start from a notification tap.

No in-memory "once per run" guard is needed: the pending flag is written to disk before the sheet can close (§1.3).

It's hosted once in the shell (Android `AppRoot`, iOS root view, web `(app)` layout), like `JoinFamilySheet`, so it opens
over whatever tab is showing after sign-in (Overview for a fresh sign-in). It doesn't wait for Overview's data: it needs
only `me`.

Bills' own walkthrough still opens on the first Bills visit, after Getting started has closed (§1.4). They don't overlap:
Getting started's Bills page is one sentence; Bills' guide is the how-to.

### 1.2 Who sees what

| Person | Page 1 | Page 5 (alerts) |
|---|---|---|
| New owner (fresh sign-up, empty family) | "Link your bank once" | Over budget, upcoming charges, bank needs sign-in |
| New owner who may join a family (`canJoinFamily`) | same, plus helper "Joining someone's family? Tap Have an invite code? on Overview." | same |
| Member (joined before it showed) | "{Owner} links the banks" | Over budget, upcoming charges (no re-auth: members never get it, settings.md §3.3) |
| Existing person at deploy | doesn't open (V33 seeded `welcome` and `welcome_web`); Replay works | |
| Web-first person, later on a phone | web shows 4 pages (`welcome_web`); the phone still shows all 5 (`welcome`) | |
| Phone-first person, later on the web | doesn't open on the web (`welcome` covers it) | |
| Person who leaves a family later | nothing (seen survives join and leave, `person_guides`) | |
| `me` still loading or failed | doesn't open; it opens when `refreshMe()` succeeds | |

Role gating uses `FamilyCapabilities.of(me)` (`canManageBanks`), never the role.

### 1.3 When it counts as seen (shared `WelcomeSeen`, rule in `SessionRepository.markGuideSeen`)

1. **Write point:** the first of (a) page 5 opening (web: page 4), by Next or Skip to alerts, or (b) any dismissal intent
   (Skip that closes, ×, Not now, Done, Got it, swipe down, tap outside, Back, Esc). Later events don't write again.
2. **Order:** the guide id goes into a **persisted local pending set** for this person (Android `AppPreferences`,
   iOS `UserDefaults`, web `localStorage`, keyed by person id) **first**, then `Me.seenGuides` gets it in memory, then the
   `PUT` is sent. `welcomeDue` reads the pending set, so a crash or process death right after the write never reopens it.
3. **Turn on notifications:** by then seen is already written (page 5 opened). The tap writes `requestedOnce` to disk,
   **then** launches the OS prompt. Process death during the prompt leaves the sheet closed on return and the
   Accounts row showing the real state.
4. **Retry:** the pending set is retried on every app start (and web page load) once `me` loads, until the server answers
   2xx (clear it) or 400 (clear it: treat as seen). It survives restarts; it is not in-memory. Rules in §7.1.
5. **Page after process death mid-walkthrough** (before the write point): the sheet opens again at **page 1**; the page
   is kept across rotation and configuration changes only (`rememberSaveable` is not used for the welcome's page).

### 1.4 Shell order (one sheet at a time; shared `ShellSheetOrder`)

Highest first. A lower item waits until everything above it has closed; nothing is stacked on another sheet.

| # | What | Rule |
|---|---|---|
| 1 | Push-notification deep link (`NotificationRoute`) | Navigates first. The welcome does **not** open on a run that started from a notification tap; it opens on the next plain start (the person came to act, not to learn) |
| 2 | Re-auth / fix-connection flow (`NotificationRoute.Accounts(fixConnectionId)`, Plaid Link update) | Plaid Link and its sheets win; the welcome waits for them to close, then is skipped for this run as in row 1 |
| 3 | Join a family (`/join?code=` → `JoinFamilySheet`) | Opens first; the welcome waits until it closes, then reads the role again (a person who just joined gets the member version) |
| 4 | **Getting started** (`welcome`) | Opens over whatever tab shows after sign-in |
| 5 | Bills first-visit guide (`bills`) | If both are due, Bills' guide waits until Getting started has closed; the person reaches Bills only by leaving the welcome anyway, so in practice it opens on the first Bills visit after it |

## 2. Screens and sheets

### 2.1 Getting started (`GuideSheet`, `FeatureSheet` / iOS `qsSheet` / web `GuideSheet`)

Two additions to `GuideSheet` (Android, iOS, web), no new component:
1. **`skip: GuideSkip?`** (label, spoken label, `onSkip`). When set, the header's trailing slot shows a `QsTextButton`
   (≥ 48dp, accent text, one line, never ellipsized) **instead of ×** on pages before the last. Label "Skip to alerts"
   (or "Skip" when Granted / on the web); the spoken label is the same text. Needs a matching optional `headerAction` on
   `QsBottomSheet` / `FeatureSheet` (the × already sits there; the slot just takes a text button). **On the last page
   the slot goes back to the existing ×** (content description "Close"), which acts as Not now.
2. **`finish: GuideFinish?`** for the last page's footer: `primary` (label, action) and an optional `secondary`. Without
   it the last page shows "Got it" as today, so Bills doesn't change.

```
Getting started                             Skip to alerts     (title Space Grotesk; QsTextButton; page 5: ×)
1 of 5                                                         (subtitle, muted)
━━━━━━━━━━━━━━━━━──────────────────────────────────────────    QsStepProgress
┌ picture (accent-soft, r12, inert) ─────────────────────────┐
│ [Example]                                                   │ ExampleChip
│      … the app's own components, made-up data …             │
└─────────────────────────────────────────────────────────────┘
Page title                                                       cardTitle
Body sentence or two.                                            body
Helper line (optional).                                          caption, muted
                                   (Scroll for more, only if the page scrolls)
[ Back ]  [ Next ]                                               QsSecondaryButton + QsPrimaryButton (Medium)
```

Pages (pictures use real components with `BillsGuideExample`-style made-up data, `WelcomeGuideExample` in shared):

| # | Title | Picture |
|---|---|---|
| 1 | Link your bank once | `QsListCard` with the Overview banks card's bank row (`IconTile` + `QsIcons.Bank`, never a real logo: the bank-logo rule allows Plaid logos only on real bank rows) "Example Credit Union", `ConnectionStatusText` Connected; below it two `TransactionRow`s "just in" |
| 2 | Review in three taps | `TransactionRow` with `NeedsReviewChip` → arrow → three category options as the detail screen draws them (one selected, `CategoryChip` look) → arrow → `QsPrimaryButton` "Mark reviewed" (inert) |
| 3 | Rules do the rest | the Rules list row (`RuleRow`, made `internal` for reuse) "Name contains HY-VEE → Groceries" → arrow → `TransactionRow` with `CategoryChip` Groceries and no Needs review chip |
| 4 | Budgets and bills | two `BudgetProgressRow`s (both under budget: no warning color in an example) + one `BillCardView` (`BillsGuideExample.posted`) |
| 5 | Get alerts | an example notification drawn with `QsCard` + `IconTile(Bell)` + title/body from shared `NotificationCopy` (E1 over budget sample); no switches |

At large text (`isLargeFontScale()`) the words come before the picture (existing), arrows turn downward and
side-by-side pictures stack (existing `BeforeAfter` pattern from `BillsGuide`, moved to `feature/common`).

### 2.2 The last page's footer, by permission state (shared `welcomeFinish(permission)`)

Reads `NotificationPermission.from(...)` (settings.md §3.2) on open and on resume.

| State | Body adds | Primary | Secondary | Primary does |
|---|---|---|---|---|
| `NotAsked`, `CanAskAgain` | — | **Turn on notifications** | **Not now** | persists `requestedOnce`, then launches `POST_NOTIFICATIONS` / `requestAuthorization`; whatever the answer, closes (seen was written when page 5 opened) and shows the result snackbar below |
| `Blocked` | "Notifications are off for QualitySpend in this phone's settings." | **Open settings** | **Not now** | closes, opens `ACTION_APP_NOTIFICATION_SETTINGS` / iOS notification settings |
| `Quiet` (iOS provisional) | "Alerts arrive quietly right now." | **Turn on alerts** | **Not now** | `requestAuthorization`, then as the first row |
| `Granted` | "Notifications are already on." | **Done** | — | closes |
| Web (`welcome_web`) | (no page 5) | page 4: **Got it** | — | closes (seen written when page 4 opened) |

On the last page the finish buttons replace Back (a sideways swipe still goes back on Android and iOS; web keeps no
swipe, so its last page keeps Back beside Got it). Footer buttons sit side by side (secondary left, as Back/Next); at
150% they stack, primary on top, both full width. **The footer is pinned below the page's scroll area** (`GuideSheet`'s existing
`footer` slot, outside the pager's `verticalScroll`), so at 150% both "Turn on notifications" and "Not now" are on screen without scrolling;
only the words and picture scroll, with "Scroll for more".
The OS prompt is the platform's own; nothing is drawn over it.

**Primary's result:** Allowed → snackbar "Notifications are on. Change them in Accounts." Denied (or prompt dismissed)
→ snackbar "Notifications are off. Turn them on in Accounts." (no action button). Both on the screen behind the sheet,
after it closes.

### 2.2.1 Permission mapping (shared `NotificationPermission.from`, revised)

| Platform | Signal | State |
|---|---|---|
| Android < 13 | no runtime permission; `areNotificationsEnabled()` true | `Granted` (no Turn on button; page shows Done) |
| Android < 13 | `areNotificationsEnabled()` false (turned off in settings) | `Blocked` (Open settings) |
| Android 13+ | `POST_NOTIFICATIONS` granted | `Granted` |
| Android 13+ | not granted, `requestedOnce` false | `NotAsked` |
| Android 13+ | not granted, requested, `shouldShowRequestPermissionRationale` true | `CanAskAgain` (one deny so far) |
| Android 13+ | not granted, requested, rationale false | `Blocked` (the platform won't show the prompt again) |
| iOS | `.notDetermined` | `NotAsked` |
| iOS | `.provisional` | `Quiet` |
| iOS | `.denied` | `Blocked` (iOS never asks twice: no `CanAskAgain`) |
| iOS | `.authorized`, `.ephemeral` | `Granted` |

Android derives Blocked from the platform signal (rationale after a request), not from `requestedOnce` alone; the
rationale is read in the launcher's result callback and on resume. Known edge: dismissing the Android 13+ prompt by
tapping outside reads as Blocked until the next resume check; Open settings still gets the person there.

### 2.3 Accounts › settings card: new row

```
│ [Bell]   Notifications                       Off   ›   │
│ [Rules]  Rules                                 3   ›   │
│ [Categ]  Categories                           14   ›   │
│ [People] Family                         2 people   ›   │
│ [Info]   Getting started                           ›   │  ← NEW NavigationRow, opens the sheet at page 1
│ [Devices] Signed-in devices …                          │
│ [Sign out] Sign out of this device                     │
```

Placed after Family and before the devices group: it's help, not an account action. Replay uses `skip` too (Skip to
alerts → alerts page, or plain Skip that closes when granted) and shows the alerts page live, so a person who said Not now can come back here or
to Notifications. Replay never PUTs.

## 3. States

| State | What happens |
|---|---|
| Loading | Nothing to load: the pages are static shared text and example data. The sheet opens only after `me` has loaded |
| `me` fails | No walkthrough; Overview's existing retry; it opens once `me` loads |
| Marking seen fails (offline, 401, 5xx) | Optimistic and persisted (§1.3): the pending flag is on disk before the PUT, the sheet never reopens, no error shown (nothing the person can do). Retried on every start until 2xx or 400 |
| Older server answers 400 (unknown guide) | Treated as seen: pending cleared, never retried (§7.1) |
| Process death mid-walkthrough, before page 5 | Next start reopens it at page 1 (§1.3 rule 5) |
| Offline while open | Works fully: no network until the PUT; the permission prompt is local |
| Role changes while open (joined from another device) | Pages keep what they opened with; next replay reads the new role |
| Permission result while the sheet is gone (process death during the OS prompt) | Seen (page 5 opened) and `requestedOnce` were both on disk before the prompt; on return the sheet stays closed; Accounts row reflects the result; no snackbar (the run that asked is gone) |
| Turn on → Deny | Closes; snackbar "Notifications are off. Turn them on in Accounts."; Accounts row Off; the next replay shows `CanAskAgain` (Android first deny) or `Blocked` |
| Rotation / configuration change | Keeps its page |
| 150% font | Words before pictures, stacked pictures, stacked footer buttons pinned below the scroll area (Not now never needs a scroll). Header: "Skip to alerts" stays on one line at the trailing end, top-aligned; the title "Getting started" may wrap to two lines beside it (checked in the 150% snapshot on a 360dp-wide phone and in mockup frame L). A page that doesn't fit scrolls with "Scroll for more" (existing). Nothing clips |
| Reduce motion | Page changes jump (existing `reduceMotion()`) |

## 4. Copy (one source: shared `WelcomeText` in `display/WelcomeGuide.kt`)

**Single source:** `WelcomeText` is the only place the words live. `:shared:exportWebGolden` writes
`web/test/golden/welcome.json` (every string, pages per role × platform, finish per permission state, skip label and
target per page × permission, `welcomeDue` cases); the web port is tested word for word against it and `WebGoldenTest`
fails when it's stale, as with Bills. iOS reads `WelcomeText` from the shared framework. Android keeps `strings.xml`
(for translation tooling and `stringResource`), and a unit test (`WelcomeStringsTest`) asserts each resource equals its
`WelcomeText` value.

- Sheet title: `Getting started` · subtitle `1 of 5` (existing `guide_position`) · header on pages 1–4: `Skip to alerts`
  (spoken the same); when Granted or on the web: `Skip` (spoken "Skip getting started") · last page: × "Close"
  (spoken "Close getting started")
- Page 1 (owner): **Link your bank once** / "Connect your card through Plaid. Purchases come in by themselves, on every
  device." / helper (when `canJoinFamily`): "Joining someone's family? Tap Have an invite code? on Overview."
- Page 1 (member): **{Owner} links the banks** / "Purchases from the family's banks come in by themselves, on every
  device. You review and budget them together." (`displayName`, else "The family owner")
- Page 2: **Review in three taps** / "Open a purchase, tap its category, then Mark reviewed. The next one opens by
  itself." / helper: "A suggestion confirms in one tap."
- Page 3: **Rules do the rest** / "Write a rule once, like Hy-Vee is Groceries. Purchases that match are filed for you
  and skip review."
- Page 4: **Budgets and bills** / "Set a monthly budget for each category and see what's left as you spend. Bills shows
  what you owe this month and what's left after." / web helper: "Alerts come through the phone app."
- Page 5: **Get alerts** / owner "QualitySpend can tell you when a category goes over budget, a charge is coming up, or
  a bank needs you to sign in again." · member "QualitySpend can tell you when a category goes over budget or a charge is
  coming up." / helper: "Change them any time in Accounts › Notifications."
- Buttons: `Back`, `Next`, `Got it` (web last), `Turn on notifications`, `Turn on alerts`, `Open settings`, `Not now`,
  `Done`. Snackbars: `Notifications are on. Change them in Accounts.` · `Notifications are off. Turn them on in Accounts.`
- Accounts row: `Getting started`.
- Example data: payees and amounts made up (Example Credit Union, Hy-Vee $84.12, Groceries $412 of $600, Internet $70).

## 5. Color and accessibility

- Accent only for Next/primary, Skip text, progress and the picture's accent-soft ground (as Bills). Success green only
  for the example's "Connected" (its allowed use, with the word). No warning, danger or chart colors; budget examples
  stay under budget. No color-alone state: the selected category in page 2 also has a check.
- TalkBack/VoiceOver: one stop per page reading "N of 5. Title. Text. Helper." (existing); pictures are skipped;
  Skip to alerts, ×, Back, Next and the finish buttons are real buttons ≥ 48dp, and each spoken label matches its
  visible words. When Skip to alerts jumps to page 5, focus moves to page 5's stop (existing `focus.moveTo`). The OS
  prompt reads itself. Snackbars are announced (polite live region).
- Contrast: same tokens as the Bills guide (≥ 4.5:1 light and dark; accent text on surface passes in both themes).

## 6. Platforms

- **Android:** as above. `POST_NOTIFICATIONS` via `rememberLauncherForActivityResult`, extracted from
  `NotificationsSheet`'s host into `feature/notifications/rememberNotificationPermissionRequest()` so both use one path
  (sets `requestedOnce` first).
- **iOS:** `GuideSheet.swift` gets `skip` and `finish`; `requestAuthorization([.alert, .sound, .badge])`; Open settings →
  `openNotificationSettingsURLString`. Push delivery waits on gate G1, but the prompt works today and the permission
  carries over.
- **Web (desktop and phone):** guide id `welcome_web`. The browser has no push today (no service worker or
  `PushManager` in `web/src`; settings.md: web out of scope), so the web asks for nothing: four pages, page 4 ends with
  **Got it** and the helper "Alerts come through the phone app." Header: **Skip** (closes). Desktop: `GuideSheet`
  renders as the centered dialog; phone web as the bottom sheet; one page at a time, no swipe (existing). Esc and Skip
  both leave. Because the web writes `welcome_web`, a web-first person still gets the full five pages, alerts page
  included, on their first phone start.
- **Shared:** `Me.GUIDE_WELCOME`, `Me.GUIDE_WELCOME_WEB`, `welcomeDue`, `welcomePages(canManageBanks, canJoinFamily,
  ownerName, platform)`, `welcomeFinish(permission)`, `welcomeSkip(page, permission, platform)` (label + target),
  `ShellSheetOrder`, `NotificationPermission.from` (§2.2.1), `WelcomeText`, `WelcomeGuideExample`, `DevOptionsUnlock`
  (§9), a `PendingGuidesStore` interface (platform-backed) and a generalized `SessionRepository.markGuideSeen(guide)`
  with the §7.1 rules (Bills moves onto it too). Web ports them; golden `web/test/golden/welcome.json` (§4).

## 7. Data needs

| Need | Exists? |
|---|---|
| `MeResponse.seenGuides` | Yes |
| `PUT /v1/me/guides/welcome`, `/welcome_web` | **No:** `UserService.GUIDES = listOf("bills", "welcome", "welcome_web")`; openapi enum `bills\|welcome\|welcome_web`; README API row; no column change |
| Existing people marked seen | **No:** `V33__welcome_guide_seen.sql` (below) |
| Notification permission state | Yes (`NotificationPermission`, `NotificationPermissionStore`) |
| Role, owner name | Yes (`Me`, `FamilyCapabilities`) |
| Developer options opt-in | Local per-device pref only (`AppPreferences` / `UserDefaults` / `localStorage`), §9 |

**V33.** Table names checked against V1/V31: people are `users` (`id uuid`), seen state is
`person_guides (person_id → users(id) ON DELETE CASCADE, guide, seen_at, PK (person_id, guide))`. `users` has **no
soft-delete column**: Delete account removes the row (cascade) and remembers the Firebase uid in the separate
`deleted_accounts` table (V7), so every `users` row is a live person and no filter is needed.
```sql
INSERT INTO person_guides (person_id, guide)
SELECT u.id, g.guide FROM users u CROSS JOIN (VALUES ('welcome'), ('welcome_web')) AS g(guide)
ON CONFLICT DO NOTHING;
```
It seeds **only the people who exist when it runs.** Anyone who signs up afterwards has no row by construction, so they
get the walkthrough. That also makes the deploy gap safe: a person who signs up between the migration and the first
app release that shows it simply sees it on that release. Backend test (`PersonGuidesMigrationTest`, `:backend:test`):
a user created before V33 runs has both guides seen; a user created after has neither and `GET /v1/me` returns
`seenGuides` without them; `PUT /v1/me/guides/welcome_web` → 204 and idempotent; `PUT /v1/me/guides/nope` → 400.

### 7.1 PUT failure rules (shared `markGuideSeen`; documented in `shared/CONTRACT.md`)

| Answer | Meaning | Action |
|---|---|---|
| 2xx | saved | clear the local pending flag |
| 400 (older server: unknown guide) | the server can't store it | treat as seen: clear pending, keep it in `Me.seenGuides` locally, never retry |
| 401 | session expired / signed out | keep pending; don't mark seen server-side; retry after the next sign-in as this person |
| network error, timeout, 5xx | transient | keep pending; retry on the next app start / `me` load |
| `seenGuides` null in `GET /v1/me` | older server | don't show any walkthrough (as Bills); pending entries stay and retry |
| unknown strings in `seenGuides` | newer server | ignored |

Deploy order: backend first. W1 updates `shared/CONTRACT.md` (these rules and the pending set, replacing the Bills
"sent once more" note), the README API row (`bills|welcome|welcome_web`), the openapi enum (`./gradlew :backend:openApi`)
and the goldens (DTO golden for `seenGuides` with all three; `welcome.json`).

## 8. Snapshots and tests

- Paparazzi (and iOS twins), light, dark, 150%: pages 1–5 owner; page 1 member; page 1 owner with the invite helper;
  page 5 in NotAsked, Blocked, Granted (and iOS Quiet); Accounts with the Getting started row; Developer options
  (debug, production-opted-in).
- Paparazzi also: page 1 at 150% with "Skip to alerts" (fit), page 5 at 150% (pinned stacked footer, × in header).
- Shared tests: `welcomeDue` (null `seenGuides`, unknown guide strings, seen, pending locally, phone vs web ids, shell
  order cases), pages per role and platform, finish per state, `welcomeSkip` (label and jump vs close), `markGuideSeen`
  per §7.1 (2xx, 400, 401, network, 5xx; pending survives a store reload), `NotificationPermission.from` per §2.2.1 row,
  `ShellSheetOrder`, `DevOptionsUnlock` (§9).
- Android/iOS UI tests: Skip to alerts on pages 1–4 lands on 5 with focus; reaching page 5 writes pending before the PUT;
  × / Not now / Allow / Deny each close and PUT once; `requestedOnce` is on disk before the prompt launches; **Deny →
  Blocked** (iOS one deny; Android 13+ second deny, first deny → CanAskAgain) with the off snackbar; process death before
  page 5 reopens at page 1; replay never PUTs; Next double-tap (existing guard).
- Android: `WelcomeStringsTest` (strings.xml = `WelcomeText`).
- Web: replays `welcome.json`; Esc and Skip write `welcome_web` pending + PUT; phone-written `welcome` suppresses it.

## 9. Developer options (Matt, Dec 23 2026)

**Purpose:** launch either walkthrough on demand, on any build, to check them on a real phone; and one home for the
debug-only tools.

**Who sees it [D]:**
- Debug builds (`BuildConfig.DEV_AUTH_ENABLED`; iOS `DEBUG`; web `next dev`): always.
- The production app (Play internal / TestFlight / the website): hidden until the version line at the bottom of Accounts
  is tapped 7 times (Android's own convention). Then snackbar "Developer options are on." and the row appears, on this
  device only (local pref; survives sign-out, not shared). Counting lives in shared `DevOptionsUnlock`: **7 taps, each
  within 2 s of the previous**; a longer gap restarts the count at 1; leaving Accounts resets it; from tap 4 on, a
  snackbar counts down ("3 more taps", "2 more taps", "1 more tap"); once on, a tap says "Developer options are already
  on." Debug builds ignore the counter (always on). The screen has a **Show developer options** switch to hide it
  again (production only). Why not debug-only: the walkthroughs look different with real data, fonts and permission
  states, and the cloud build is where Matt checks them; nothing here changes data, so exposing it to the family is
  harmless. The version line keeps its semantics (not announced as a button); it's a hidden gesture on purpose.

**Entry:** a `NavigationRow` "Developer options" (`QsIcons.Settings`) as the last row of Accounts' settings card, under
"Sign out of this device", only when enabled. The current bottom "Debug build" section (`DevToolsSection`) moves into
the screen, so Accounts' bottom is just the version line.

**Screen (pushed, `QsTopBar` with back; Matt asked for a screen):**
```
←  Developer options
WALKTHROUGHS                                        SectionHeader
┌ QsListCard ─────────────────────────────────────┐
│ [Info] Show Getting started                   › │ NavigationRow → GuideSheet(welcome) over this screen
│ [Note] Show How to use Bills                  › │ NavigationRow → BillsGuide over this screen
└─────────────────────────────────────────────────┘
Opens them as a new person sees them. Doesn't change what you've seen.   HelperText
DEBUG BUILD                                         SectionHeader (debug only)
[ Remove all transactions… ]                        QsSecondaryButton → existing DevResetSheet
<existing help text>                                HelperText
┌ QsListCard ─────────────────────────────────────┐ (production only)
│ Show developer options                    [ on ]│ QsLabeledSwitch; off → back to Accounts, row gone
└─────────────────────────────────────────────────┘
```
- **Seen state:** launching replays; it never PUTs and never clears `seenGuides`. Getting started opens as the person's
  real role and this device's real permission state, with the role toggle not offered (members are checked with a member
  account). The alerts page is live: Turn on notifications really asks the OS.
- Bills' guide needs no Bills data (pictures are `BillsGuideExample`), so it opens here without loading a month.
- Both open over the screen, never stacked on another sheet.
- **Web:** same screen at `/accounts/developer` (dialog-free page), same 7-click opt-in on the version line,
  `localStorage`. **iOS:** same, `UserDefaults`, `List` with `NavigationLink`-style rows.
- Not included (open question 6): "Make walkthroughs show again" (needs `DELETE /v1/me/guides/{guide}`).
- **Tests (all platforms):** `DevOptionsUnlock` in shared (6 taps → off; 7 within 2 s gaps → on; a 2.1 s gap restarts;
  reset on leave); the opt-in persists per device across sign-out and sign-in as another person; the **Show developer
  options** switch exists only on production builds and turning it off removes the row and returns to Accounts; both
  Show rows replay and **never PUT** (fake API asserts zero `/v1/me/guides` calls, and the pending set is untouched).

## 10. Open questions for Matt (each answered with the recommendation; the plan follows it)

1. **Sheet or full screen?** Recommend sheet (taken): reuses `GuideSheet`, matches Bills, keeps Overview's Link card
   visible behind it. Full screen would feel more "onboarding" but needs a new pager screen on three apps.
2. ~~Skip jumps to the alerts page, or closes?~~ **Decided (Claude, overnight, from Matt asking for the permission ask at the end):** jumps, labeled "Skip to alerts".
3. **Show it to existing people (you and the family) once after the update?** Recommend no (taken, seeded seen): you
   already use the app; Replay is 2 taps. Drop the migration to show it once to everyone.
4. ~~Ask on a phone where it was finished on the web?~~ **Decided (Claude, overnight):** yes, via the separate `welcome_web` id; the
   phone shows all five pages.
5. **Developer options on production behind 7 taps?** Recommend yes (taken). Alternative: debug builds only (then you
   check walkthroughs only on the emulator).
6. **A "make them show again" switch in Developer options** (resets `seenGuides` for `welcome`/`bills`, new DELETE
   endpoint, tests the auto-open path end to end)? Recommend later; `FakeBackend.setSeenGuides(emptyList())` covers it
   in tests and `psql` covers it locally.

## 11. Build phases (for /review-council)

| Phase | Scope | Done when |
|---|---|---|
| **W1 Backend + shared** | `GUIDES += welcome, welcome_web`, V33 seed migration + `PersonGuidesMigrationTest`, openapi enum, README API row; shared `Me.GUIDE_WELCOME(_WEB)`, `WelcomeGuide.kt` (text, pages, due, finish, skip, example data), `ShellSheetOrder`, `NotificationPermission.from` revision, `DevOptionsUnlock`, `PendingGuidesStore`, `SessionRepository.markGuideSeen` (§7.1), `FakeBackend` support; CONTRACT.md; DTO golden + `welcome.json` | `:backend:test`, `:shared:jvmTest`, `:shared:testDebugUnitTest` green; backend deployed before any app ships |
| **W2 Android** | `GuideSheet` `skip`/`finish` + `QsBottomSheet` header action; `BeforeAfter` to `feature/common`; `WelcomeGuide` with pictures; shell host with `welcomeDue`; shared permission request helper; Accounts row; Developer options screen + route, 7-tap opt-in, `DevToolsSection` moved; strings + `WelcomeStringsTest`; Paparazzi §8 | `testDebugUnitTest`, `verifyPaparazziDebug` green; `_light`/`_font150` PNGs and the emulator checked |
| **W3 iOS** | Same in SwiftUI (`GuideSheet.swift` params, root host, Accounts row, Developer options, `UserDefaults` opt-in), snapshot twins | `ios/dev/test.sh` green |
| **W4 Web** | Four-page port, `(app)` layout host, Accounts row, `/accounts/developer`, `localStorage` opt-in, golden replay, catalog shots | `pnpm test`, `pnpm golden` green; deploy web |
