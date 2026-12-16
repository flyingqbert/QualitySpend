# Push notifications, part 2: the Notifications settings screen (rev 2)

Status: plan, not built. Android and iOS; web is out of scope [M]. Task 2 of 3. The settings model (fields,
defaults, ranges, child tables) is fixed by `events.md` §5. Rev 2 answers review round 1; its fixes are marked
**[R1-n]**. Round 1 changed the API contract (per-item endpoints, `mutesMonth`), and `events.md` §5 now says so
[R1-1, R1-2].

**Mockup:** [`mockups.html`](mockups.html) (open it locally: self-contained, no network). Frames A–Q (Q is the Accounts entry row), light and dark,
150% font, and the key states.

Matt's decisions are marked **[M]**: fine-grained control, so each person makes notifications as noisy or quiet as they
like; per-person settings; members never see the re-auth row; the daily review digest exists but is off by default.

## 0. Decision summary

- **One entry:** a `Notifications` row in Accounts' settings card, directly under Hide balances. 2 taps from anywhere.
- **One pushed screen, five cards:** Budgets, Banks (owner only), Upcoming charges, Purchases to review, Quiet hours.
  Every control saves on tap; there's no Save or Done anywhere.
- **Three small sheets, all pick-one lists that save on tap:** Budget alerts by category (switches), Smallest charge,
  and a time sheet (48 half-hour options).
- **Muting one upcoming charge happens where the charge is:** a `Remind me` switch on Upcoming's series sheet (2 taps
  from Overview). Settings lists what's muted, with Unmute.
- **Asking for OS permission is contextual, never at launch:** a one-time Overview card once the person has a budget,
  the banner on the settings screen, and turning on any switch while permission was never asked.
- **One new design-system component**, `QsActionRow` (promoted from Accounts' private device row), plus a `Bell` /
  `BellOff` icon and an `enabled` flag on `PickerOption` / `OptionRow`.

## 1. Goal and flows

A person decides, once, how loud QualitySpend is for them, and can undo a mute in one tap. Taps count from any tab.

| Flow | Steps | Taps (Android · iOS) |
|---|---|---|
| Open notification settings | Accounts tab → **Notifications** | 2 · 2 |
| Turn an event on or off | … → its switch | 3 · 3 |
| Turn on the early warning and set its level | … → **Warn me first** (80% preselected) → − / + per 5% | 3, +1 per step |
| Stop alerts for one category for good | … → **Categories** → its switch (sheet stays open for more) | 4 · 4 |
| Unmute a category muted this month | … → **Unmute** on its row | 3 · 3 |
| Stop reminders for one upcoming charge | Overview › Upcoming row → **Remind me** switch | 2 · 2 |
| Unmute that charge | Settings → **Unmute** on its row (3), or its series sheet → switch (2) | 3 or 2 |
| Change a time (digest, upcoming, quiet hours) | … → the time row → tap a time (sheet closes, saved) | 4 · 4 |
| Change the smallest upcoming charge | … → **Smallest charge** → tap an amount | 4 · 4 |
| Grant OS permission, first time | Overview card **Turn on** → system **Allow** | 2 · 2 |
| Re-enable after denying | Settings banner **Open settings** → system toggle → Back | 3 + 2 system · same |
| Fix one event turned off in Android's channel settings | Its row (opens that channel's system page) → toggle → Back | 3 + 2 system · n/a |

Why a pushed screen and not a sheet: 5 sections, up to ~20 controls, and three nested pickers. A sheet with sheets on
top of it is worse than one pushed screen with sheets (Family and Rules are pushed screens from the same card).

## 2. Screens and sheets

### 2.1 Entry: Accounts › settings card (`feature/accounts/AccountsScreen.kt` `SettingsCard`)

```
┌ settings card (QsListCard) ───────────────────────────┐
│ [EyeOff] Hide balances … (QsLabeledSwitch, unchanged)  │
│ ─────────────────────────────────────────────────────  │
│ [Bell]   Notifications                       Off   ›   │  ← NEW NavigationRow
│ ─────────────────────────────────────────────────────  │
│ [Rules]  Rules                                 3   ›   │
│ …Manage categories, Family, Signed-in devices, Sign out│
└────────────────────────────────────────────────────────┘
```
- `NavigationRow("Notifications", icon = QsIcons.Bell, trailing = …)` → `NotificationsRoute`.
- `trailing` is the muted caption `Off` only when this device can't show any of them (permission not granted, app
  blocked, or every event switched off). Otherwise no trailing text: "On" on every row is noise.
- Next to Hide balances because both are "how the app treats me"; Rules, Categories and Family are data.
- Shows for owners and members, in every Accounts state (like Hide balances).
- iOS: the same row in `AccountsScreen.swift`'s settings section, between Hide balances and Rules.

### 2.2 Notifications screen (`feature/notifications/`, `NotificationsRoute`, tab bar stays)

`QsTopBar("Notifications", onBack)`, then a `LazyColumn` (gutter 16, cards 12 apart). Section headers are
`SectionHeader` outside the cards, like Family. Frames A (defaults, owner), B (everything on), C (member).

```
‹  Notifications                                   (QsTopBar, back)

┌ permission banner (only when needed, §3.2) ───────────┐
│ [BellOff] Turn on notifications                        │
│           QualitySpend needs your OK to send the       │
│           alerts below.                                │
│ [            Turn on            ]  QsPrimaryButton     │
└────────────────────────────────────────────────────────┘

Budgets                                            (SectionHeader)
┌ QsListCard ────────────────────────────────────────────┐
│ Over budget                                    [ on ]  │ QsLabeledSwitch
│ When a category goes over its budget this month.       │
│ ─────────────────────────────────────────────────────  │
│ Warn me first                                  [off ]  │ QsLabeledSwitch
│ When a category reaches 80% of its budget.             │
│ ───────────── (only while Warn me first is on) ──────  │
│ Warn at                           (−)   80%   (+)      │ label + QsStepper
│ ───────────── (only while either switch is on) ──────  │
│ Categories                                 All on  ›   │ NavigationRow → sheet 2.3
│ ───────────── (only if any are muted this month) ────  │
│ Groceries                                  [Unmute]    │ QsActionRow
│ Muted for December                                     │
│ Dining out                                 [Unmute]    │ QsActionRow
│ Muted for December                                     │
└────────────────────────────────────────────────────────┘

Banks                                (owner only; members: no header, no card)
┌ QsListCard ────────────────────────────────────────────┐
│ Bank needs re-auth                             [ on ]  │ QsLabeledSwitch
│ When a bank stops syncing until you sign in again.     │
└────────────────────────────────────────────────────────┘

Upcoming charges
┌ QsListCard ────────────────────────────────────────────┐
│ Upcoming charges                               [ on ]  │ QsLabeledSwitch
│ A reminder before a recurring charge is due.           │
│ ───────────── (the rest only while it's on) ─────────  │
│ How early                     (−)  2 days  (+)         │ label + QsStepper
│ ─────────────────────────────────────────────────────  │
│ Smallest charge                       Any amount   ›   │ NavigationRow → sheet 2.4
│ ─────────────────────────────────────────────────────  │
│ Weekly charges                                 [off ]  │ QsLabeledSwitch
│ Also remind about weekly and every-2-weeks charges.    │
│ ─────────────────────────────────────────────────────  │
│ Time                                     9:00 AM   ›   │ NavigationRow → sheet 2.5
│ ─────────────────────────────────────────────────────  │
│ Spotify                                    [Unmute]    │ QsActionRow, one per muted series
│ No reminders                                           │
└────────────────────────────────────────────────────────┘
HelperText (only while on and nothing is muted):
  To stop reminders for one charge, open it on Upcoming.

Purchases to review
┌ QsListCard ────────────────────────────────────────────┐
│ Daily reminder                                 [off ]  │ QsLabeledSwitch
│ Once a day, only when new purchases are waiting.       │
│ ───────────── (only while it's on) ──────────────────  │
│ Time                                     7:00 PM   ›   │ NavigationRow → sheet 2.5
│ [Clock] It's during quiet hours, so it comes at        │ InfoNote (only when inside
│         7:00 AM.                                       │  quiet hours, §4.1 of events)
└────────────────────────────────────────────────────────┘

Quiet hours
┌ QsListCard ────────────────────────────────────────────┐
│ Quiet hours                                    [ on ]  │ QsLabeledSwitch
│ Alerts wait until quiet hours end.                     │
│ ─────────────────────────────────────────────────────  │
│ From                                    10:00 PM   ›   │ NavigationRow → sheet 2.5
│ ─────────────────────────────────────────────────────  │
│ Until                                    7:00 AM   ›   │ NavigationRow → sheet 2.5
└────────────────────────────────────────────────────────┘

[Devices] These settings follow you to every phone you sign in on.        InfoNote
          Times are in this phone's time zone.
```

Rules for the layout:
- **Dependent rows hide while their switch is off** (`QsAnimatedVisibility`, final state under reduce-motion), so the
  defaults screen is short (frame A) and nothing is greyed out. The value is kept on the server, so switching back on
  restores it (Warn: 80% the first time, per §5).
- **Categories row** shows while Over budget or Warn me first is on. `trailing`: `All on`, or `2 off`.
- **Muted for December rows** list `mutedCategoryIds` in the person's category order. A category that
  is switched off for good is left out (its mute is moot).
- **Muted series rows** list `mutedSeries` by merchant name, A to Z, and show while Upcoming charges is on.
- **The quiet-hours hint** (`InfoNote`, `QsIcons.Clock`) appears under a Time row when quiet hours are on and that time
  falls inside them (half-open window `[start, end)`, crossing midnight). It shows the time it will really arrive. The
  same check backs both Time rows; it lives in shared (§6).
- **The warn stepper** saves each tap (like 529's years stepper). Writes are serialized, latest wins. `−` is dimmed at
  50%, `+` at 95%.
- **How early stepper:** 0–7, values `Same day`, `1 day`, `2 days` … `7 days`.
- **Why a stepper for both, not a sheet:** 10 and 8 values, usually moved by one step; a stepper is 1 tap per change,
  a sheet is 2.

### 2.3 Budget alerts sheet (frame E)

`FeatureSheet(title = "Budget alerts", subtitle = "Only categories with a budget can go over.")`, content a
`QsListCard` of `QsLabeledSwitch` rows, one per non-archived category in the person's own order (Manage categories
order). Uncategorized isn't listed (it never alerts).

```
Budget alerts                                         ✕
Only categories with a budget can go over.
┌──────────────────────────────────────────────────────┐
│ Groceries                                    [ on ]  │
│ Muted for December                                   │  ← description only when muted
│ ───────────────────────────────────────────────────  │
│ Dining out                                   [ on ]  │
│ Gas                                          [off ]  │
│ Kids                                         [ on ]  │
│ …                                                    │
└──────────────────────────────────────────────────────┘
```
- On = alerts (not in `notification_off_categories`). Each tap saves; the sheet stays open so several can change in a
  row. The `Categories` row's trailing updates live behind it.
- A muted category stays switched on, with `Muted for December` under it: the mute ends on its own, the switch is the
  permanent choice. Unmuting is on the main screen, not here, so one row never carries two controls.
- No category color squares: series colors are only for the Budgets bar and the rows tied to it.
- Empty (no categories yet): `EmptyState` "No categories yet" (can't really happen: defaults are seeded).

### 2.4 Smallest charge sheet (frame F)

`FeatureSheet("Smallest charge", subtitle = "Remind me only about charges this size or bigger.")` with a `PickerList`:
`Any amount`, `$10 or more`, `$25 or more`, `$50 or more`, `$100 or more`, `$250 or more` (the six values of
`upcomingMinCents`, from shared). Selected row has the accent check. Tap saves and closes.

### 2.5 Time sheet (frames G, H)

One sheet for all four times: `FeatureSheet(title, subtitle?)` with a `PickerList` of the 48 half-hour times,
`12:00 AM` to `11:30 PM` (or `00:00`–`23:30` when the phone uses 24-hour time; shared formats with an
`is24Hour` flag). It opens scrolled so the selected time is in the middle. Tap saves and closes.

| Opened from | Title | Subtitle |
|---|---|---|
| Upcoming › Time | `Reminder time` | `When upcoming charge reminders arrive.` |
| Purchases to review › Time | `Reminder time` | `When the daily review reminder arrives.` |
| Quiet hours › From | `Quiet hours start` | none |
| Quiet hours › Until | `Quiet hours end` | none |

- **Start can't equal end** (§4.1): in the From sheet the current end time is disabled with subtitle `Quiet hours end
  then`; in the Until sheet the start is disabled with `Quiet hours start then`. This needs `enabled` on
  `PickerOption` / `OptionRow` (dimmed text at muted color, not clickable, TalkBack "disabled" + the subtitle).
- In the two Reminder time sheets, times inside quiet hours get the subtitle `During quiet hours` (still pickable; the
  main screen's hint explains the effect).
- Why not the system time picker: Material's `TimePicker` dialog and iOS's wheel take any minute and need an OK
  button. A list of the 48 allowed values is 1 tap, can't produce an invalid value, and reads cleanly in TalkBack.

### 2.6 Upcoming series sheet: `Remind me` (frame I; `feature/upcoming/UpcomingSheet.kt`)

One new card above "Not recurring", shown only while the person's Upcoming charges switch is on:

```
┌──────────────────────────────────────────────────────┐
│ [Bell] Remind me                             [ on ]  │ QsLabeledSwitch, icon = QsIcons.Bell
│        2 days before it's due. Just for you.         │
└──────────────────────────────────────────────────────┘
┌ Not recurring (unchanged) ───────────────────────────┐
```
- Off = this series is in `notification_muted_series`. Saves on tap, optimistic, snackbar on failure only.
- Description, from the person's settings: `2 days before it's due. Just for you.` (`On the day it's due.`,
  `1 day before…`). "Just for you" separates it from Not recurring, which changes it for the whole family.
- If this series would never remind anyway, the switch is still shown with the reason as its description:
  `Weekly charges are off in Notifications.` or `It's under your $25 minimum.` Turning it on (if it was muted) still
  works; nothing else changes. No link to settings: the description says where.
- Sheet hosted by Overview and Upcoming through `UpcomingSeriesController`; it reads the shared settings repository.

### 2.7 Overview: one-time permission card (frame J)

Shown on Overview, under the pinned re-auth rows and above the Spent card, **once per device**. Whether it shows is
one shared, unit-tested function [R1-6], in a `NotificationPrompt` object in `shared.display`:

`NotificationPrompt.shouldShow(settings: NotificationSettings?, hasBudgetThisMonth: Boolean, permission:
NotificationPermission, dismissed: Boolean, requestedOnce: Boolean): Boolean`, true only when all hold:
- `settings` has loaded (null → false; the card never flickers in before the settings);
- `permission == NotAsked` and `!requestedOnce` (belt and braces: a request already made never re-prompts);
- `hasBudgetThisMonth` (so Over budget can actually fire);
- at least one event is on (`overBudgetEnabled`, `warnPercent != null`, `reauthEnabled == true`, `upcomingEnabled` or
  `reviewDigestEnabled`);
- `!dismissed`.

Tests (`shared:jvmTest`, `NotificationPromptTest`): each condition false on its own → false; all true → true; a
member with everything but `reauthEnabled` (null) on → true; a member with every event off → false.

**Prefs, sign-out and reinstall** [R1-5, R1-6]. Both bits live in one shared store, `NotificationPromptStore`
(`shared.prefs`): `dismissed` (key `notification_prompt_dismissed`) and `requestedOnce` (key
`notification_permission_requested`). Android backs it with `AppPreferences` on DataStore; iOS with `UserDefaults`.
- **Sign-out clears `dismissed`**, so the next person on this phone gets their own chance at the card.
- **Sign-out keeps `requestedOnce`.** It isn't about the person: it records that this install has already asked the
  OS, and the OS permission survives sign-out. Clearing it would turn a denied-for-good Android phone back into
  `NotAsked` (mapper row 5), and the card would offer a **Turn on** that opens nothing. This is the one place I didn't
  follow "clear the prompt prefs on sign-out" as written.
- **Reinstall:** both platforms reset the notification permission on uninstall, and the app's prefs go with it, so
  both bits start false and the state really is `NotAsked`. That holds only if Android doesn't restore the prefs from
  a backup, so both keys are excluded from Auto Backup and device transfer (`data_extraction_rules.xml` /
  `full_backup_content`); otherwise a restored `requestedOnce = true` would misread a fresh install as `Blocked`.

```
┌ QsCard ──────────────────────────────────────────────┐
│ [Bell] Get budget alerts                             │  bodyStrong, heading
│        Know when a category goes over, and before    │  caption, muted
│        a bill is due.                                │
│ [ Turn on ]   Not now                                │  QsPrimaryButton (Medium) + QsTextButton
└──────────────────────────────────────────────────────┘
```
- `Turn on` → system dialog. Allowed → card gone, snackbar `Notifications are on. Change them in Accounts.`
  Denied → card gone (no second ask here; settings has the banner).
- `Not now` → card gone for good on this device.
- At 1.5× the buttons stack, full width (snapshot `notification_prompt_font150`) [R1-6].

## 3. States

### 3.1 Data states (shared `NotificationSettingsRepository`, `StateFlow<Loadable<NotificationSettings>>`)

| State | What shows |
|---|---|
| Loading, nothing cached | Top bar + `SkeletonList` shaped as three cards (frame K) |
| Error, nothing cached | `ErrorState("Couldn't load notifications", AppError.readMessage)` + Try again (frame L) |
| Error with cached settings (offline) | `InlineErrorBanner(AppError.readMessage, onRetry)` above the cards; controls stay live (frame M) |
| A save fails (switch, stepper, time, amount, category switch, Unmute, Remind me) | The repository rolls back **that one key** under the ordering rule below; snackbar with `AppError.message` (it's a save) [R1-1, R1-3] |
| Unmute succeeds | The row collapses out (`AnimatedRows`); snackbar `Groceries alerts are back on for December.` with **Undo**, which PUTs the mute for **the same month the row had** (carried in the action, not re-read) [R1-4]. Series: `Spotify reminders are back on.` + Undo (PUT the same series id) |
| Unmute or its Undo → 400 `month_closed` (the month is older than last month, e.g. the screen sat open for weeks) [R1-4] | Not an error: that mute has ended on its own. Drop the row, refetch, no snackbar |
| Member PATCH that touches `reauthEnabled` → 403 `owner_only` (role changed under them) | Roll back, snackbar `Only the family owner gets bank alerts.`, refetch (the card disappears) |
| Any per-item call → 404 (category deleted or merged, or a series id that no longer maps to the owner's data) [R1-1] | That key only: drop its row (sheet or main screen), no rollback of any other toggle, no snackbar (the thing is gone either way). Then refetch the settings and categories |
| Categories sheet while categories are loading | `SkeletonList` inside the sheet; read error → the sheet's `ErrorState` |

- **Writes are per key** [R1-1]. A key is one settings field (one partial PATCH), one category's off switch
  (`PUT` / `DELETE /v1/notifications/off-categories/{categoryId}`), one series' mute
  (`PUT` / `DELETE /v1/notifications/muted-series/{seriesId}`) or one month's category mute. All are idempotent, so a
  retry or a second phone doing the same thing is harmless. No write ever sends a whole list.
- **Ordering and rollback** [R1-3]. Per key the repository keeps the last **confirmed** server value, at most one
  request in flight, and at most one **pending** value (a newer tap replaces it).
  - Success: confirmed = the value that request sent. Then, if a pending value exists, send it.
  - Failure: if a pending value exists, show nothing yet and send it (it decides the outcome). Only when no newer value
    is pending does the key go back to the confirmed value, and only then does the snackbar show `AppError.message`.
  - So the UI never jumps back to an older value while the person's latest tap is still on its way.
  - Steppers use the same rule: five fast taps from 80% send 80→85 in flight and 100% pending (the middle values are
    replaced); if 85 fails, 100 is still sent; if 100 then fails, the stepper returns to the confirmed 80%.
  - Shared tests (`NotificationSettingsRepositoryTest`, `shared:jvmTest`): rapid A-then-B on one switch (B wins, one
    request each); A fails while B is queued (B survives, no snackbar); A fails, B fails (back to confirmed, one
    snackbar); A succeeds, B fails (back to A); stepper bursts (only first and last sent); two different keys failing
    independently (one rollback each); a 404 on one category toggle leaves the others' pending saves alone.
- **Refresh and month rollover** [R1-4]. The screen calls `refreshIfStale()` on `ON_RESUME`. It's stale when it loaded
  more than 5 minutes ago **or** the device date has changed since it loaded. The response carries the server's
  `mutesMonth` and only that month's `mutedCategoryIds`, so after a month ends the refetch drops last month's rows.
  Keys with a save in flight keep their optimistic value through the refetch. The same `ON_RESUME` re-reads the OS
  permission and channel state (the person may be back from system settings).
- Pull-to-refresh: none. It's Sync now everywhere else, and Sync now means nothing here.

### 3.2 OS permission and channel states (per device, never stored on the server)

All controls stay editable in every state: the settings follow the person to their other phones, and the server keeps
writing log rows (events §6), so granting later replays nothing. The banner is neutral (surface card, muted `BellOff`
icon, ink text). Not warning orange: that color is only for over budget, re-auth and Free to spend below $0.

| Platform state | Banner (frame) | Button → |
|---|---|---|
| Android 13+, `NotAsked` | `Turn on notifications` / `QualitySpend needs your OK to send the alerts below.` (A) | **Turn on** → `POST_NOTIFICATIONS` request |
| Android 13+, `CanAskAgain` (denied once) | same | **Turn on** → request again |
| `Blocked` (Android: denied for good or app notifications off; iOS `.denied`) | `Notifications are off` / `Turn them on in this phone's settings to get the alerts below.` (N) | **Open settings** → `ACTION_APP_NOTIFICATION_SETTINGS` |
| Android, app allowed but one event's channel blocked | No banner. That event's switch row becomes a `NavigationRow`: title as before, subtitle `Off in this phone's settings`, trailing `Off`, chevron → `ACTION_CHANNEL_NOTIFICATION_SETTINGS` for that channel (frame O) | the channel's system page |
| Android, Bank: one of its two channels blocked | Switch stays; its description reads `"Bank needs re-auth soon" is off in this phone's settings.` | (the row's switch still works) |
| Android 12 and below (no runtime permission) [R1-5] | Granted at install: no banner unless the person turned the app's notifications off (`Blocked`) | **Open settings** on Android, opens the app's settings page |
| iOS `.notDetermined` (`NotAsked`) | same as Android `NotAsked` | **Turn on** → `requestAuthorization([.alert, .sound, .badge])` |
| iOS `.denied` (`Blocked`) | same as Android `Blocked` | **Open settings** → `UIApplication.openNotificationSettingsURLString` |
| iOS `.ephemeral` [R1-5] | App Clips only; we ship none. Mapped to `Granted`, so it can never strand the screen | |
| iOS `.provisional`, or Deliver Quietly (authorized, alerts off) (`Quiet`) | `Alerts arrive quietly` / `They go to Notification Center without a sound or banner.` (P) | **Turn on alerts** → `requestAuthorization` (shows the real prompt) |
| Granted | No banner | |

**The permission state machine** [R1-5]. Android can't tell "never asked" from "denied for good" before the first
ask: both are "not granted, no rationale". So the app stores a per-device bit, `notification_permission_requested`,
set (and written to disk) **just before** it launches the system request. A shared pure function turns the platform's
raw inputs into one state:

`NotificationPermission.from(inputs: PermissionInputs): NotificationPermission`, in `shared.model`, with
`PermissionInputs.Android(sdkInt, runtimeGranted, shouldShowRationale, requestedOnce, appNotificationsEnabled,
blockedChannels)` and `PermissionInputs.Ios(status, alertsEnabled)`. Output: `Granted`, `NotAsked`, `CanAskAgain`,
`Blocked`, `Quiet`, each with `blockedEvents` (Android channels; empty on iOS). Test table (`shared:jvmTest`,
`NotificationPermissionTest`):

| # | Platform inputs | Result |
|---|---|---|
| 1 | Android sdk 32, app enabled | `Granted` |
| 2 | Android sdk 32, app disabled | `Blocked` |
| 3 | Android 33+, granted, app enabled | `Granted` |
| 4 | Android 33+, granted, app disabled in settings | `Blocked` |
| 5 | Android 33+, not granted, not requested | `NotAsked` |
| 6 | Android 33+, not granted, requested, rationale true | `CanAskAgain` |
| 7 | Android 33+, not granted, requested, rationale false | `Blocked` |
| 8 | Android 33+, granted, `over_budget` channel at `IMPORTANCE_NONE` | `Granted`, `blockedEvents = {OverBudget}` |
| 9 | Android, `bank_soon` blocked, `bank_stopped` not | `Granted`, `blockedEvents = {BankSoon}` (the partial Bank row) |
| 10 | Android, app disabled and channels blocked | `Blocked` (app-level wins; no per-row states) |
| 11 | iOS `.notDetermined` | `NotAsked` |
| 12 | iOS `.denied` | `Blocked` |
| 13 | iOS `.authorized`, alerts on | `Granted` |
| 14 | iOS `.authorized`, alerts off (Deliver Quietly) | `Quiet` |
| 15 | iOS `.provisional` | `Quiet` |
| 16 | iOS `.ephemeral` | `Granted` |

- One known blind spot (row 5): a person on Android 13+ who turned the app's notifications off in system settings
  before we ever asked reads as `NotAsked`. Tapping **Turn on** then returns "denied" without a dialog; the bit is now
  set and the state moves to `Blocked`, so it costs one tap and corrects itself.
- An Android 12 → 13 OS upgrade: the system decides the grant for existing installs; the mapper reads whatever it is.

- **When the app first asks** (never at launch, never on sign-in):
  1. Overview's one-time card (§2.7), once a budget exists. This is the main path: the moment alerts become useful.
  2. The settings screen banner, any time.
  3. Turning **on** any switch in settings, or `Remind me`, while the permission was never asked: the switch saves,
     then the system dialog shows. Denying it leaves the setting on (it still applies on the person's other phones)
     and the banner switches to `Notifications are off`.
- Opening the settings screen does **not** ask by itself: the banner explains first, then the person chooses.
- The Accounts row's `Off` trailing follows the same device state.

### 3.3 Role

- **Owner:** all five cards.
- **Member:** no Banks header or card at all [M]; `reauthEnabled` is `null` in their GET (events §5) [R1-2] and never
  sent in their PATCH. Everything else is identical: categories and series are the owner's data, but switches and mutes are theirs.
- Members see the same Categories and series lists (the data owner's), and the Remind me switch on their series sheet.

### 3.4 150% font (`isLargeFontScale()`; frames D, J at 150%)

- `QsLabeledSwitch`: text wraps beside the switch; the switch stays top-right (already true).
- Stepper rows (`Warn at`, `How early`): label on its own line, stepper under it, start-aligned (the 529 years-row
  pattern).
- `NavigationRow` value rows (`Categories`, `Smallest charge`, `Time`, `From`, `Until`): the value moves from
  `trailing` to `subtitle` (the 529 draw-start pattern), so the title keeps the width.
- `QsActionRow`: the Unmute button moves under the text, start-aligned, 48dp tall (the device-row pattern).
- Permission banner and Overview card: buttons full width, stacked.
- Top bar title wraps (built in). Time sheet rows are one short line even at 1.5×.

## 4. Copy

All of it from shared `NotificationSettingsDisplay` (same on iOS), except system names. No emoji, no "••", no "·" in
anything read aloud.

| Where | Text |
|---|---|
| Accounts row | `Notifications`; trailing `Off` |
| Screen title | `Notifications` |
| Section headers | `Budgets`, `Banks`, `Upcoming charges`, `Purchases to review`, `Quiet hours` |
| Over budget | `Over budget` / `When a category goes over its budget this month.` |
| Warn | `Warn me first` / `When a category reaches 80% of its budget.` (percent live) |
| Warn stepper | label `Warn at`, value `80%`, spoken `80 percent` |
| Categories row | `Categories`; trailing `All on` / `1 off` / `3 off` |
| Mute row | `Groceries` / `Muted for December`; button `Unmute` (TalkBack `Unmute Groceries`) |
| Bank | `Bank needs re-auth` / `When a bank stops syncing until you sign in again.` |
| Upcoming | `Upcoming charges` / `A reminder before a recurring charge is due.` |
| How early | label `How early`; values `Same day`, `1 day`, `2 days` … `7 days`; spoken `2 days before` / `On the day` |
| Smallest charge | row `Smallest charge`, trailing `Any amount` / `$25 or more` |
| Weekly | `Weekly charges` / `Also remind about weekly and every-2-weeks charges.` |
| Time row | `Time`, trailing `9:00 AM` |
| Muted series row | `Spotify` / `No reminders`; button `Unmute` (TalkBack `Unmute Spotify`) |
| Series helper | `To stop reminders for one charge, open it on Upcoming.` |
| Digest | `Daily reminder` / `Once a day, only when new purchases are waiting.` |
| Quiet hint | `It's during quiet hours, so it comes at 7:00 AM.` |
| Quiet hours | `Quiet hours` / `Alerts wait until quiet hours end.`; rows `From`, `Until` |
| Footer | `These settings follow you to every phone you sign in on. Times are in this phone's time zone.` |
| Categories sheet | `Budget alerts` / `Only categories with a budget can go over.`; muted description `Muted for December` |
| Amount sheet | `Smallest charge` / `Remind me only about charges this size or bigger.`; options above |
| Time sheets | §2.5; option subtitles `During quiet hours`, `Quiet hours end then`, `Quiet hours start then` |
| Series sheet | `Remind me` / `2 days before it's due. Just for you.` / `On the day it's due. Just for you.` / `Weekly charges are off in Notifications.` / `It's under your $25 minimum.` |
| Overview card | `Get budget alerts` / `Know when a category goes over, and before a bill is due.` / `Turn on` / `Not now` |
| Permission banners | §3.2 |
| Channel-off row | subtitle `Off in this phone's settings`, trailing `Off` |
| Snackbars | `Notifications are on. Change them in Accounts.` · `Groceries alerts are back on for December.` + `Undo` · `Spotify reminders are back on.` + `Undo` · `Only the family owner gets bank alerts.` · save failures: `AppError.message` |
| Load error | `Couldn't load notifications` + `AppError.readMessage` + `Try again` |

"December" is the server's `mutesMonth` (§7), never the device's month [R1-2].

## 5. Color and accessibility

- **Colors:** ground, surface, ink, muted, hairline; accent for switches (on track), the selected check, text buttons
  and the primary button; accent-soft is unused. **No warning, success, danger or series colors anywhere** on these
  screens: an off permission or a muted category isn't over budget or re-auth. Bell icons are ink (rows) or muted
  (banner), never colored for state.
- **Never color alone:** state is the switch's position plus TalkBack "on/off", the words "Muted for December",
  "No reminders", "Off in this phone's settings", "Off", and the check plus "Selected".
- **Contrast:** muted `#55575C` on surface `#FFFFFF` is 7.4:1, ink 17:1; dark theme uses the existing dark tokens
  (all ≥ 4.5:1). Disabled time options use muted text on surface (still 7.4:1; the state is in TalkBack and the
  subtitle, not in a faded color).
- **Targets:** every switch row, stepper button, Unmute button, value row and option is ≥ 48dp.
- **TalkBack / VoiceOver:**
  - Switch rows are one stop: `Over budget alerts, switch, on. When a category goes over its budget this month.`
    (`accessibilityLabel` adds "alerts"/"reminders" where the visible label is short: `Daily review reminder`,
    `Weekly upcoming charges`, `Quiet hours`).
  - Category sheet switches: `Groceries budget alerts, switch, on, muted for December`.
  - Steppers: `Fewer, Warn at` / `More, Warn at`; the value announces `Warn at, 80 percent` politely on change.
  - Value rows: `Time, 9:00 AM`, action `Change` (`onClickLabel`).
  - Mute rows: text is one stop (`Groceries, muted for December`), the button says `Unmute Groceries`.
  - Channel-off row: `Over budget alerts, off in this phone's settings`, action `Open settings`.
  - Section headers are headings (`SectionHeader`); the banner title is a heading.
  - Time options: `10:00 PM, not selected`; disabled `7:00 AM, disabled, quiet hours end then`.
  - The quiet-hours hint is a polite live region (it appears after a time change).

## 6. Platforms and shared

- **shared/**
  - `model/NotificationSettings.kt` (task 1): DTO, defaults, ranges. Task 2 adds the option lists the pickers read
    (`upcomingMinChoices`, `halfHourTimes`, `warnRange`, `daysBeforeRange`).
  - `repo/NotificationSettingsRepository` [R1-1, R1-3]: `StateFlow<Loadable<NotificationSettings>>`, `refreshIfStale()`,
    optimistic `update(field patch)`, `setCategoryOff(categoryId, off)`, `setSeriesMuted(seriesId, muted)`,
    `mute` / `unmute(categoryId, month)`. Per-key ordering and rollback as in §3.1.
  - `display/NotificationSettingsDisplay.kt`: every string in §4, value formatting (`2 days`, `$25 or more`, times with
    `is24Hour`), the Categories trailing, `isInQuiet(time, start, end)`, `arrivesAt(time, …)`, the series sheet's
    description and its ineligible reasons, and a `notificationsScreen(settings, categories, permission, role)` view
    mapper that both apps render (like `UpcomingViews`).
  - `model/NotificationPermission` + `PermissionInputs` and the mapper `NotificationPermission.from` (§3.2) [R1-5]. The
    apps only collect the raw inputs; shared decides the state, the banner and the rows.
  - `display/NotificationPrompt.shouldShow` (§2.7) [R1-6].
  - `prefs/NotificationPromptStore` (`dismissed`, `requestedOnce`; `MemoryNotificationPromptStore` for tests) [R1-5].
  - From task 3 (delivery.md §5) [T3]: `prefs/PushTokenStore` (`registeredToken`, `registeredAt`,
    `registeredDeviceId`; excluded from backup; cleared at sign-out, unlike `NotificationPromptStore`'s
    `requestedOnce`), `model/PushPayload` (payload keys, build/parse, allowlist), `QualitySpendApi.registerPushToken` /
    `clearPushToken`, and the `NotificationCopy` additions there (iOS's fixed `Mute for this month` label, the
    Mute all and "Muting…" strings). `shared/CONTRACT.md` gains `PushTokenStore` and the register-on-start rule in
    build N1 (the README API table and `ApiSpec` get the token endpoints in the same build).
  - **`shared/CONTRACT.md` is updated in the build** [R1-7]: `NotificationSettingsRepository` joins the Repositories
    list (with the per-key ordering rule and the 404 / `month_closed` handling), and `NotificationPromptStore` joins the
    Preferences section beside `BanksExpandedStore` and `SpendingGraphStore`: its two keys, that sign-out clears only
    `dismissed`, that Android backs it with `AppPreferences` on DataStore (excluded from backup) and iOS with
    `UserDefaults`.
- **Android:** `feature/notifications/` (`NotificationsUiState`, `NotificationsViewModel`, `NotificationsScreen`,
  `NotificationsSheets`). Permission via `rememberLauncherForActivityResult(RequestPermission())` in the Route;
  `NotificationManagerCompat.areNotificationsEnabled()` and `getNotificationChannel(id).importance == NONE` read on
  `ON_RESUME`. `AccountsRoute` gets `onOpenNotifications`.
- **iOS:** `Features/Notifications/NotificationsScreen.swift`, pushed from Accounts. `UNUserNotificationCenter
  .notificationSettings()` on appear and on `scenePhase == .active`. No per-event system switches on iOS, so the
  channel-off row never appears. Sheets are `.sheet` with `.medium/.large` detents; time sheet uses
  `ScrollViewReader` to center the selection. `Toggle` rows use the existing `QsLabeledToggle` mirror;
  `QsActionRow` gets a SwiftUI twin.
- **Web:** none [M] (events Q5).

## 7. Data needs

Everything in events §5 and §10 is new. Round 1 moved this design's API needs into events §5 itself [R1-1, R1-2], so
nothing here is an assumption any more:

| Need | Where it's specified | Used for |
|---|---|---|
| `GET` / `PATCH /v1/notifications/settings` (PATCH: scalar fields only) | events §5 | Every switch, stepper, time and amount |
| `PUT` / `DELETE /v1/notifications/off-categories/{categoryId}` | events §5 [R1-1] | The Budget alerts sheet |
| `PUT` / `DELETE /v1/notifications/muted-series/{seriesId}` (stored by merchant key, mapped at the edge) | events §5 [R1-1] | Remind me, Unmute on a charge |
| `PUT` / `DELETE /v1/notifications/mutes/{categoryId}/{month}`, 400 `month_closed` for older months | events §2.1, §5 [R1-4] | Unmute and its Undo |
| `mutesMonth` in the GET response (no device-month fallback) | events §5 [R1-2] | "Muted for December", the `{month}` of Unmute |
| `reauthEnabled: null` for members | events §5 | No Banks card |
| Per-device `NotificationPromptStore` (`notification_prompt_dismissed`, `notification_permission_requested`) | §2.7, §3.2 | Prompt card, permission mapper |
| Categories (order, archived) and Upcoming series (cadence, usual amount) | exist | Sheet lists and the series sheet's eligibility line |

## 8. Paparazzi snapshots (each light, dark, font150) and iOS twins

| Test class | Cases |
|---|---|
| `NotificationsSnapshotTest` (new) | `defaults_owner` (A), `everything_on` (B: warn on, 2 mutes, 1 muted series, quiet hint), `member` (C), `permission_not_asked`, `permission_blocked` (N), `channel_off` (O), `loading` (K), `error` (L), `stale` (M) |
| `NotificationSheetsSnapshotTest` (new) | `categories_sheet` (E, one muted, one off), `amount_sheet` (F), `time_sheet_reminder` (G, quiet subtitles), `time_sheet_quiet_start` (H, disabled end time) |
| `AccountsSnapshotTest` | re-record `accounts` (new row); new `accounts_notifications_off` |
| `OverviewSnapshotTest` | new `notification_prompt` (J): light, dark and **font150** (buttons stacked) [R1-6] |
| `UpcomingSheetSnapshotTest` | new `remind_on` (I), `remind_ineligible_weekly` |
| `DesignSystemSnapshotTest` / catalog | `QsActionRow` (normal and 1.5×), `OptionRow` disabled, `Bell` / `BellOff` icons |

iOS: `NotificationsSnapshotTests` with the same cases, plus `provisional` (P).

## 9. New components

- **`QsActionRow(title, subtitle, actionLabel, onAction, actionAccessibilityLabel)`** in `Rows.kt`: text (one
  TalkBack stop) + `QsSecondaryButton(size = Small)`; at 1.5× the button goes under the text. It's Accounts' private
  `DeviceRow` promoted, because Unmute is the second and third user. `NavigationRow` doesn't fit (the whole row is one
  click; here only the button acts), and `QsLabeledSwitch` would make unmute look like a setting rather than ending a
  temporary state. `DeviceRow` moves onto it (no visual change; its snapshots must still match).
- **`QsIcons.Bell`, `QsIcons.BellOff`**: stroke icons in the wireframes' style.
- **`PickerOption.enabled` + `OptionRow(enabled)`**: for the quiet-hours end/start rule. `MonthGridPicker` already
  has `isEnabled`; this is the list equivalent.

## 10. Open questions for Matt

1. **First permission ask:** the one-time Overview card once a budget exists (§2.7), or only from the settings screen
   and switches? **Recommend the Overview card.** Over budget and Upcoming are on by default, so without it most people
   never see an alert, and most never open settings.
2. **`Remind me` on the Upcoming series sheet** adds a card to an approved screen. Alternative: a "Charges" sheet in
   settings listing every series with switches (4 taps, and a long list). **Recommend the series sheet:** 2 taps, at
   the moment you look at the charge.
3. **Mute a category for this month from settings** (not only the permanent off switch)? Today it's only from the
   notification. **Recommend not in v1:** the switch covers "stop", the notification covers "this month".
