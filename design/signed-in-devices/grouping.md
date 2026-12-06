# Signed-in devices: grouping and self-cleaning (design plan, rev 2)

Status: plan, not built. Android first; web and iOS notes in §8.

**Update (Matt, 2026-12-06):** the account-wide "Sign out all other devices" row and its confirm were removed from
Android and web; the `sign-out-others` endpoint (null platform included) stays.
 Matt's fixed decisions: current device pinned at top
outside any group; others grouped by platform (Web / Android / iOS); groups of 2+ collapsed by default, a group of 1 is
a normal device row; an expanded group lists each device with its own Sign out plus a "Sign out all N <platform>" row
at the **bottom of the expansion** (never on the header); an account-wide "Sign out all other devices" below the groups;
backend platform filter on sign-out-others (atomic, never the current device); 60-day idle expiry (lazy in
`listDevices`, `touchDevice` treats stale as signed out, a fresh sign-in re-admits); grouping and labels in
`shared/display`, mirrored in `web/src/display`.

Rev 2 answers the council's must-fix list (items marked **[M-n]**). Q1 (bulk rows in ink, not danger) is accepted.

## 1. Goal and flows

The list fills with "Chrome on Mac" rows because a web device id lives in `localStorage` (`web/src/api/device.ts`): a
cleared profile or private window makes a new device. Goal: stale rows vanish on their own; what's left reads as a
handful of rows, and a pile of browsers goes in one action.

Taps counted from the Accounts tab with the Settings card on screen. "Signed-in devices" opens expanded by default (§2).

| Flow | Steps | Taps |
|---|---|---|
| Stale devices (60+ days idle) disappear | nothing: the next devices load drops them | 0 |
| Sign out every browser | **Web** header → **Sign out all 4 browsers** → confirm | 3 |
| Sign out one device in a group | Group header → its **Sign out** → confirm | 3 |
| Sign out a lone device (group of 1, or unknown platform) | **Sign out** → confirm | 2 |
| Sign out every other device | **Sign out all other devices** → confirm | 2 |
| Sign out this device | unchanged (**Sign out of this device** → confirm) | 2 |

Every sign-out keeps its confirmation (`QsConfirmDialog`, the DS component documented for signing a device out).
Optimistic: the dialog closes at once, rows leave, a snackbar confirms.

## 2. Layout (Accounts › Settings card, `QsListCard`)

Card order is unchanged: Hide balances, Rules, Manage categories, Family, **Signed-in devices**, Sign out of this device.
Only the expansion of the Signed-in devices row changes.

```
┌ QsListCard ───────────────────────────────────────────────────┐
│ [Devices] Signed-in devices                         8   ⌃     │ ExpandableNavigationRow (unchanged; trailing = all devices incl. this)
│      Pixel 9                                                  │ DeviceRow, current: no button
│      This device · active now                                 │
│      ───────────────────────────────────────────────────────  │ QsDivider (inset 48)
│      Web                                                 ⌄    │ ExpandableNavigationRow(subtitle, contentPadding start 0)
│      4 browsers · active now                                  │
│      ───────────────────────────────────────────────────────  │
│      Android                                             ⌄    │ group of 2, collapsed
│      2 devices · last active 3 days ago                       │
│      ───────────────────────────────────────────────────────  │
│      iPhone                                    [ Sign out ]   │ group of 1 = normal DeviceRow
│      iOS · active 3 hours ago                                 │
│      ───────────────────────────────────────────────────────  │
│      Devices unused for 60 days sign out on their own.        │ HelperText
│ [SignOut] Sign out all other devices                          │ NavigationRow(showChevron = false), ink
├───────────────────────────────────────────────────────────────┤
│ [SignOut] Sign out of this device                             │ NavigationRow (unchanged)
└───────────────────────────────────────────────────────────────┘
```

Web group expanded (1×):
```
│      Web                                                 ⌃    │ stateDescription "Expanded"
│      4 browsers · active now                                  │
│          Chrome on Mac                         [ Sign out ]   │ DeviceRow, inset 64
│          Active now                                           │
│          ───────────────────────────────────────────────────  │ QsDivider (inset 64)
│          Safari on iPhone                      [ Sign out ]   │
│          Active 3 days ago                                    │
│          ───────────────────────────────────────────────────  │
│          Chrome on Mac                         [ Sign out ]   │ duplicate names are told apart by the subtitle
│          Active 12 days ago                                   │   (and the TalkBack label, §6)
│          ───────────────────────────────────────────────────  │
│          Firefox on Windows                    [ Sign out ]   │
│          Active 41 days ago                                   │
│          ───────────────────────────────────────────────────  │
│          [SignOut] Sign out all 4 browsers                    │ NavigationRow(showChevron = false); icon at 64
│      ───────────────────────────────────────────────────────  │
│      Android ...                                              │
```

Rules:
- **Current device** first, always, never in a group, no button ("Sign out of this device" is the card's last row).
- **Known platforms only group [M-1].** A device groups only when its platform is in the known set (§7: `DevicePlatform`,
  locked to the server's `ClientPlatform` minus `Other`). A device with a null, blank or unknown platform is **always a
  Single row** with its own Sign out and subtitle "Active 3 days ago" (no platform word); it never forms a group or a
  bulk row, and the platform filter can't target it (only "Sign out all other devices" covers it).
- **Entries** (singles and groups) ordered by their most recent activity, newest first; devices in a group likewise.
- **Group of 2+**: header title = platform name, subtitle = count noun + group's newest activity. Collapsed by default.
  No trailing count and no button on the header.
- **Group of 1**: a plain `DeviceRow` with today's subtitle ("iOS · active 3 hours ago") and Sign out.
- **Inside a group** the subtitle drops the platform ("Active 3 days ago").
- **Stale rows hidden on the client too [M-5].** The shared mapper drops every non-current device with
  `now - lastActiveAt >= IDLE_DAYS` (same boundary as the server, §7), so a cached list from before expiry never shows a
  row the server would revoke. Counts (header trailing, group nouns, bulk counts) use the filtered list.
- **"Sign out all other devices"** shows only with **2+ other devices** (accepted Q2). It sits inside the expansion,
  after the 60-day note.
- **Outer row** opens expanded by default (grouping caps it at ≤ 4 known entries + singles); explicit toggle kept.
- Group expansion is screen-local: `expandedDeviceGroups: Set<DevicePlatform>` in `AccountsUiState` `local`. A group
  that drops to 1 becomes a plain row; a group that disappears leaves the set; a group shrinking 3 → 2 stays expanded.
  Not persisted.

### Design-system changes (no new component)
- **`ExpandableNavigationRow`** gains `subtitle: String? = null` (muted caption, as `NavigationRow`) and
  `contentPadding: PaddingValues = PaddingValues(start = 16.dp, end = 12.dp)` so a nested header's title aligns with
  device names. Group headers have no icon (none fits; indentation carries the hierarchy). Catalog: with subtitle, nested.
- **`DeviceRow`** (private, `AccountsScreen.kt`) takes `indent` and an explicit `signOutLabel`; stacks at 1.5× (§4).
- Bulk rows reuse `NavigationRow(icon = QsIcons.SignOut, showChevron = false)`, ink, like "Sign out of this device".

## 3. States

| State | What shows |
|---|---|
| Loading (no cache) | Header trailing hidden; expansion shows `SkeletonList(rows = 2)` (today it shows nothing). |
| Load error, no cache | `InlineErrorBanner(AppError.readMessage, onRetry = refreshDevices)` inside the expansion. |
| Load error over cache | Same banner above the cached list; stale rows still filtered (§2). |
| Only this device | Current row + 60-day note. No groups, no "Sign out all other devices". Trailing "1". |
| Sign out (one / group / all others) | Optimistic: rows leave on confirm; then `refreshDevices()` replaces the cache with server truth. |
| Bulk Ok [M-8] | Snackbar uses the **server's `signedOut`**, not the optimistic count: shown 4, server 2 → "2 browsers signed out."; `0` → "Those devices were already signed out." The refresh reconciles the list (e.g. a device re-admitted meanwhile comes back). |
| Save failure | Rollback restores the exact pre-tap snapshot (not count-based); snackbar `AppError.message`. Expansion untouched. |
| One device already gone (404) | Success: row stays removed, "{name} is signed out.", then a refresh. Repo maps `AppError.NotFound` on `signOutDevice` to `Ok`. |
| This device expired | Not a screen state: its next call gets `device_signed_out` → Sign in (existing). |
| Family roles | None: devices are per person (`personId`). |
| Offline | As save failure. |

## 4. 150% font [M-9]
At `isLargeFontScale()`:
- **Nested inset drops to 48dp**: device rows and the "Sign out all N" row inside an expanded group sit at the same 48dp
  inset as the group header (1×: 64dp). Their dividers move to 48dp too, so every hairline in the expansion starts at
  48dp. Hierarchy stays readable from the header above and the bulk row closing the group; this buys back 16dp of width.
- `DeviceRow`: Sign out moves under name + subtitle, start-aligned; the button keeps its 48dp min touch height
  (`heightIn(min = 48.dp)` on the button slot), so the stacked row is text + 48dp.
- Group header: title and subtitle wrap; chevron top-aligned with the title.
- Bulk rows and the 60-day note wrap to at most **two lines**. Longest strings checked at 360dp width with the 48dp inset:
  "Sign out all 2 Android devices", "2 devices · last active 12 days ago", "Devices unused for 60 days sign out on their
  own." `accounts_devices_group_expanded_font150` must show no clipping, no ellipsis and no 3-line wraps; if one wraps to
  three, the fix is copy, not a smaller font.

## 5. Copy

Count-bearing strings come from shared (one plural rule for Android, iOS and web); fixed strings are Android
resources / web `ACCOUNTS` constants, as today.

| Where | Text |
|---|---|
| Group title | Web · Android · iOS |
| Group subtitle | 4 browsers · active now / 2 devices · last active today / … yesterday / … 12 days ago |
| Count nouns | Web: browser / browsers. Android, iOS: device / devices |
| Row subtitle in a group, or unknown platform | Active now · Active 3 hours ago · Active 12 days ago |
| Single known-platform row | unchanged: iOS · active 3 hours ago |
| Current device | unchanged: This device · active now |
| Group bulk row | Sign out all 4 browsers · Sign out all 2 Android devices · Sign out all 2 iOS devices |
| Group confirm | Title "Sign out 4 browsers?" · Body "They'll need to sign in again. This device stays signed in." · Confirm "Sign out" |
| Account-wide row | Sign out all other devices |
| Account-wide confirm | Title "Sign out 7 other devices?" · Body "Each will need to sign in again. This device stays signed in. Your bank stays linked." · Confirm "Sign out" |
| Single confirm | unchanged: "Sign out {name}?" / "It will need to sign in again. Nothing else changes." |
| 60-day note | Devices unused for 60 days sign out on their own. (number from `DevicePolicy.IDLE_DAYS`) |
| Snackbars | "2 browsers signed out." · "7 devices signed out." · "{name} is signed out." · "Those devices were already signed out." |
| Errors | load: `AppError.readMessage`; sign-out: `AppError.message` |

**Activity words [M-6]:** current device → always "active now". Others: `now - lastActiveAt < ACTIVE_NOW` (5 min) →
"active now" (4:59 yes, 5:00 and 5:01 no); same calendar day in the device zone (`AppClock.today()`) → "last active
today" (group) / `Formatters.ago` (rows); "yesterday"; else "N days ago" (expiry caps N below 60). `ACTIVE_NOW` equals
the server's touch throttle (`touchDevice` writes `last_active_at` at most every 5 minutes), so a device in use lags by
at most ~5 minutes: it may read "active 6 min ago", never stale. 5 minutes against a 60-day window can't push an active
device over `IDLE_DAYS`, and the current device is touched by the very request that lists it.

## 6. Color and accessibility
- No new colors. Group headers and rows: ink / muted. Bulk rows: ink (Q1 accepted); danger stays Delete-only.
- State never by color: expanded/collapsed = chevron direction + `stateDescription` "Expanded"/"Collapsed" + click label
  "Expand"/"Collapse" (existing `ExpandableNavigationRow`).
- TalkBack: group header merged "Web, 4 browsers, active now, Collapsed, button". Device row text merged; its button
  **"Sign out Chrome on Mac, active 12 days ago"** in groups and for unknown-platform singles (duplicate names stay
  distinguishable); known singles keep "Sign out {name}". Bulk rows read their text. Snackbars announced (polite).
  When a focused group leaves, focus moves to the "Signed-in devices" header.
- Targets ≥ 48dp everywhere (headers, buttons incl. stacked, bulk rows). Same tokens as today: ≥ 4.5:1 light and dark.

## 7. Data and API

### Platform set [M-1]
- **Server:** `ClientPlatform` (`backend/.../ClientVersion.kt`) minus `Other` is the known set, already exposed as
  `CLIENT_PLATFORMS` in `backend/.../openapi/OpenApi.kt:337`. The filter validates with `ClientPlatform.parse(raw)`:
  `null`/`Other` for a non-null value → 400. Auth.kt:145's own `setOf("ios", "android", "web")` switches to
  `ClientPlatform.parse` too (unknown still stored as today's fallback), so the backend has one list.
- **Clients:** shared can't see backend code, so the mapper uses the existing `DevicePlatform` enum (the values clients
  already send as `X-Device-Platform`) via a new `DevicePlatform.fromWire(String?): DevicePlatform?` (null for
  null/blank/unknown). No new list is written: a backend test asserts `ClientPlatform.entries - Other` wires ==
  `DevicePlatform.entries.map { it.header }`, so the two can't drift.

### `POST /v1/devices/sign-out-others` [M-2]
- New `@Serializable data class SignOutOthersRequest(val platform: String? = null)` in `Dtos.kt`.
- Route (`ApiRoutes.kt:108`): if the request has no body (`contentLength == 0`, or no `Content-Type` and an empty body)
  → `req = null`; otherwise `call.receiveNullable<SignOutOthersRequest>()`. Malformed JSON or a wrong-typed field throws
  `BadRequestException` → existing StatusPages 400 `bad_request`. **A parse failure never falls through to "all".**
- Meaning: no body, empty body, no `Content-Type`, `{}` or `{"platform":null}` → all other devices. A known platform →
  only those. Unknown or blank string → 400 `validation_error`, `field = "platform"`.
- One `UPDATE devices SET revoked_at = now() WHERE user_id = ? AND id <> :current AND revoked_at IS NULL
  [AND platform = ?]` (atomic; never the current device, never another person's rows). Response unchanged:
  `SignOutOthersResponse(signedOut)`.
- **Shared client:** `signOutOtherDevices(platform: DevicePlatform? = null)`: null sends **no body** (the existing
  body-less `send`, same request as today, so it also works against an older server); non-null sends
  `{"platform":"web"}` with `Content-Type: application/json`.
- **OpenAPI** (`OpenApi.kt`, not `ApiSpec.kt`): optional `requestBody` (`required: false`) with `platform` as an enum
  built from `CLIENT_PLATFORMS`, nullable; adds the 400 response. `ApiSpec.kt`'s endpoint entry gets the request type.

### Expiry [M-3, M-4, M-7]
- **Placement [M-4]:** the backend does depend on shared (`backend/build.gradle.kts`: `implementation(project(":shared"))`),
  so the rule lives in a non-display shared object, `shared/core/DevicePolicy.kt`:
  `IDLE_DAYS = 60`, `ACTIVE_NOW = 5.minutes`, and `fun isIdle(lastActiveAt, now) = now - lastActiveAt >= IDLE_DAYS.days`.
  The backend binds `DevicePolicy.IDLE_DAYS` as a SQL parameter (`make_interval(days => ?)`) and the touch throttle as
  `ACTIVE_NOW`; `display/DeviceList.kt` calls `isIdle`. Web gets the numbers through the golden export (`WebGolden`
  writes them into `display.json`; the web parity test asserts its copy matches).
- **Boundary:** idle ⇔ `last_active_at <= now() - IDLE_DAYS` in SQL ⇔ `now - lastActiveAt >= IDLE_DAYS` in shared.
  Exactly 60 days idle is expired, on both sides.
- **`listDevices`:** in **one `db.tx` with the select**, first
  `UPDATE devices SET revoked_at = last_active_at + make_interval(days => ?) WHERE user_id = ? AND id <> :current AND
  revoked_at IS NULL AND last_active_at <= now() - make_interval(days => ?)`, then the existing select. Idempotent (the
  `revoked_at IS NULL` guard; a second call changes nothing), scoped to the caller's `user_id`. `revoked_at` is the
  moment the device became idle, not the list time.
- **`touchDevice`:** effective revocation = `revoked_at ?: (last_active_at + IDLE_DAYS if idle)`. If it's set and
  `authTime` is null or not after it (the existing `authTime.isAfter(revokedAt)` check, UserService.kt:125) → for an
  idle row still unrevoked, write `revoked_at = last_active_at + IDLE_DAYS`, then return null (`device_signed_out`).
  Otherwise re-admit as today. Because `listDevices` writes the same instant, order doesn't matter: list-then-fresh
  sign-in re-admits (the new `authTime` is after `last_active_at + 60d`), and an old session stays out either way.
- **Concurrency:** both statements run under Postgres READ COMMITTED; the list's `UPDATE` re-checks its `WHERE` on the
  locked row, so a re-admit (`revoked_at = NULL, last_active_at = now()`) committed first makes it skip the row, and a
  re-admit after the list sees `revoked_at = last+60d` and passes `authTime.isAfter`. Either order ends admitted.
- `DELETE /v1/devices/{id}` on an expired/revoked device stays 404 (clients treat it as done).

### Shared
- `SessionRepository.signOutOtherDevices(platform: DevicePlatform? = null): ApiResult<Int>` (optimistic: drops
  `!current && (platform == null || DevicePlatform.fromWire(d.platform) == platform)`; rollback to the pre-call snapshot
  on Err; on Ok returns the server's `signedOut` and refreshes). `signOutDevice` maps `NotFound` → `Ok`.
- `shared/display/DeviceList.kt`:
```kotlin
fun deviceList(devices: List<Device>, now: Instant, today: LocalDate, zone: TimeZone): DeviceListDisplay
data class DeviceListDisplay(val current: DeviceRowDisplay?, val entries: List<DeviceEntry>,
                             val total: Int, val othersCount: Int, val signOutOthers: BulkSignOut?)
sealed interface DeviceEntry { data class Single(val row: DeviceRowDisplay); data class Group(val platform: DevicePlatform,
    val title: String, val subtitle: String, val rows: List<DeviceRowDisplay>, val signOutAll: BulkSignOut) }
data class DeviceRowDisplay(val id: String, val name: String, val subtitle: String, val signOutLabel: String)
data class BulkSignOut(val platform: DevicePlatform?, val count: Int, val rowLabel: String, val confirmTitle: String)
fun bulkSignOutDone(signedOut: Int, platform: DevicePlatform?): String   // snackbar from the server count
```
- **Fake data:** `FakeQualitySpendData.devices` adds web "Chrome on Mac" 12 days, "Safari on iPhone" 3 days, "Firefox on
  Windows" 41 days, Android "Pixel Tablet" 3 days. Fake `signOutOtherDevices` honours the platform filter.

**Android:** `AccountsUiState` holds `devices: DeviceListDisplay?`, `devicesLoading`, `devicesError`,
`expandedDeviceGroups`; `SignOutTarget` gains `Platform(BulkSignOut)` and `AllOthers(BulkSignOut)`; action
`ToggleDeviceGroup(DevicePlatform)`.

### Docs to update [M-10]
- `shared/CONTRACT.md`: line ~41 `DevicePlatform` (+ `fromWire`, locked to the server's `ClientPlatform`); the
  `Device(...)` line (~340: platform may be unknown → never grouped); SessionRepository block (~509–514:
  `signOutDevice` NotFound → Ok, `signOutOtherDevices(platform: DevicePlatform? = null)` returns the server count);
  the API signature `signOutOtherDevices(platform)` (null = no body); Display logic: `deviceList`, `bulkSignOutDone`,
  activity words; new `DevicePolicy` (IDLE_DAYS, ACTIVE_NOW, boundary); expiry rule next to `DeviceSignedOut` (~231):
  "a device idle 60+ days is signed out (`device_signed_out`); a fresh sign-in re-admits it"; fake-data line (~30)
  with the new devices.
- Root `README.md` API table: `GET /v1/devices` "Signed-in devices (drops devices idle 60+ days)"; `POST
  /v1/devices/sign-out-others` "Sign out every other device, or only one platform's (optional `{platform}`)".
- `android/ARCHITECTURE.md`: none needed (no new screen).

## 8. Platforms
- **Web** (`AccountsScreen.tsx` › `Devices`): same structure and copy. Group header is a `<button aria-expanded
  aria-controls>`; bulk rows are `NavigationRow`s; existing `ConfirmDialog` and toast. Desktop: section always open (as
  today); phone web matches Android. `web/src/display/device.ts` gains the `deviceList` port and `fromWire`; goldens
  carry the grouping fixtures and the `DevicePolicy` numbers. The web client sends no body for "all others".
- **iOS** (not started): same shared `deviceList`; `DisclosureGroup`-style headers with VoiceOver expanded trait.

## 9. Tests

**Backend:**
- Sign-out-others, one test per case [M-2]: no body; empty body; no `Content-Type`; `{}`; `{"platform":null}` → all
  others. `{"platform":"web"}` → only other web devices, never the current one even when it's web, never another
  person's. `{"platform":"other"}` / `"tv"` / `""` → 400 `validation_error` field `platform` [M-1]. Malformed JSON
  (`{"platform":`) and `{"platform":3}` → 400 and **nothing revoked**. Response count correct.
- Platform list lock: `ClientPlatform` known wires == `DevicePlatform` headers [M-1].
- Expiry [M-3, M-7] (rows aged by setting `last_active_at` directly in SQL): exactly 60 days → revoked with
  `revoked_at = last_active_at + 60 days`; 60 days − 1 s → kept; current device never revoked; second `listDevices`
  changes nothing; user A's `listDevices` never revokes user B's idle rows. `touchDevice`: idle row + old `authTime` →
  null and `revoked_at` written; `listDevices` then fresh sign-in (`authTime` = now) → re-admitted; fresh sign-in
  without a prior list → re-admitted; exactly-60-days with old `authTime` → null. Concurrency: `listDevices` and a
  re-admitting `touchDevice` run in parallel (two coroutines, repeated 50×) → the device always ends admitted and listed.
- DELETE on an expired device → 404.

**Shared:**
- `DeviceListTest`: current pinned and never grouped; group of 1 → Single; 2+ known → Group; null / blank / "tv" platforms
  → always Single with own label, never in a group or bulk row, even when 3 share the unknown value [M-1]; recency order;
  nouns and plurals; stale filter at the boundary: 59d 23h 59m shown, exactly 60d hidden, current never hidden [M-5];
  activity: 4:59 "active now", 5:00 and 5:01 not; current always "active now" even with an old `lastActiveAt` [M-6];
  today/yesterday across midnight in a non-UTC zone; `signOutOthers` null under 2 others.
- `DevicePolicy.isIdle` boundary (59d 23h 59m false, 60d true).
- Repo: platform sign-out drops only that platform, rollback restores the exact snapshot on Err; Ok returns the server
  count when it's lower than the optimistic one (4 removed, server says 2) and refreshes [M-8]; `signOutDevice`
  NotFound → Ok, row stays gone. API client: null platform sends no body, non-null sends JSON (MockEngine).
- `WebGoldenTest` fixtures for all of the above.

**App unit:** mapper (expansion: default collapsed, survives shrink to 2, dropped when the group is gone); VM: bulk Ok
with server count < optimistic → "2 browsers signed out." [M-8], count 0 → "Those devices were already signed out.",
Err → rollback + `.message`.

**Web:** vitest for the `deviceList` port against goldens; component test for `aria-expanded` and the confirm copy.

**Paparazzi** (`AccountsDevicesSnapshotTest`, each `_light`, `_dark`, `_font150`):
- `accounts_devices_grouped` (Web 4 and Android 2 collapsed, iPhone single, bulk row).
- `accounts_devices_group_expanded` (Web expanded, duplicate names, "Sign out all 4 browsers"; the `_font150` image is
  the §4 check: 48dp inset, stacked buttons, ≤ 2-line wraps, no clipping).
- `accounts_devices_unknown_platform` (an unknown-platform device as a Single beside groups).
- `accounts_devices_only_this`, `accounts_devices_loading`, `accounts_devices_error`.
- `accounts_devices_confirm_group`, `accounts_devices_confirm_others` (`QsConfirmDialog(inline = true)`).
- `DesignSystemRowsSnapshotTest`: `ExpandableNavigationRow` with subtitle, nested.
- Re-record `AccountsSnapshotTest` (fake data changed).

## 10. Open questions for Matt

1. ~~Bulk rows in danger red?~~ Settled: ink, per Design rules.
2. **Hide "Sign out all other devices" with only 1 other device?** *Recommend: yes (it repeats that row's Sign out).*
3. **Show the 60-day note?** It explains why rows vanish. *Recommend: yes, one muted line.*
4. **Outer "Signed-in devices" open by default** now that grouping caps its length? *Recommend: yes; keep the toggle.*
