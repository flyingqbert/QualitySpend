# `:shared` contract (iteration 1)

The API the Android app (and later iOS) codes against. Everything here is in `commonMain`, package
`com.qualityspend.shared` unless noted. DTOs in `shared.api` are the wire format only: **apps use the
domain types below, never DTOs.**

## Wiring (Koin)

```kotlin
// App module provides these three; shared provides everything else.
single<AuthProvider> { FirebaseAuthProvider(...) /* or DevAuthProvider("matt") */ }
single { DeviceInfo(id = persistedUuid, name = "Pixel 9", platform = DevicePlatform.Android) }
single { ApiConfig(baseUrl = BuildConfig.API_BASE_URL) }

startKoin { modules(appModule, sharedModule) }        // real network
startKoin { modules(fakeSharedModule()) }             // previews / Paparazzi / UI tests: no network
```

- `sharedModule: Module` (`shared.di`) — `QualitySpendApi`, all repositories (incl. `FamilyRepository`; iOS `SharedRepositories().family`,
  and `UpcomingRepository` + `LocalDateTicker`; iOS `.upcoming`, `.dateTicker`; `NotificationSettingsRepository`) as singletons, and
  `AppClock` (`now()`, `today()`, `currentMonth()`; `SystemAppClock` = device time zone). Override `AppClock` in your
  module if needed. `sharedModule(engine = { MockEngine(...) })` for instrumented tests.
- `fakeSharedModule(backend: FakeBackend = FakeBackend())` (`shared.fake`) — the same repository interfaces
  backed by `FakeQualitySpendData` (the November 2026 sample data). Edits work in memory (categorize advances
  the queue, the Overview count follows). `backend.failNext = AppError.Offline` makes the next write fail (rollback
  previews). Tests: `txnPageSize` (lists load in pages), `hold(FakeCall)` / `release` (keep summaries, bulk saves or creates in
  flight), `dropTransaction(id)`, `reloadLists()`. Without Koin: `FakeBackend().transactions`, `.overview`, `.categories`, `.clock`, `.data` …
- Sample data: "today" is **Sat, Nov 28, 2026** (`data.today`, `data.now` = 3:00 pm Central), so headers read
  "Today · Sat, Nov 28", "2 days left", BCU "synced 2 min ago". Ids are constants on `FakeQualitySpendData`
  (`CAT_DINING`, `LABEL_KIDS`, `ITEM_SAMPLE` …). The 8 brief transactions are `data.briefTransactions`; 4 more
  earlier-November needs-review rows (Caribou Coffee, Walgreens, Speedway, Barnes & Noble, all bank-suggested)
  make the review queue 6. Devices: **Pixel 9 is "This device"** (the app runs on Android), iPhone 3 hours ago,
  Chrome on Mac 1 min ago, plus Chrome on Mac 12 days, Safari on iPhone 3 days, Firefox on Windows 41 days (4 browsers
  group as Web) and Pixel Tablet 3 days. The fake `signOutOtherDevices(platform)` honours the platform filter.
  `FakeQualitySpendData(includeReauthExample = false)` drops "Checking ••0000 · Sample bank".
- The HTTP engine is picked per platform (`OkHttp` on Android, `Darwin` on iOS, `CIO` on JVM).

```kotlin
interface AuthProvider {
    /** Current bearer token without "Bearer ", or null when signed out. forceRefresh after a 401. */
    suspend fun token(forceRefresh: Boolean = false): String?
}
class DevAuthProvider(name: String) : AuthProvider            // "dev-<name>", for "Continue as dev user"
data class DeviceInfo(val id: String, val name: String, val platform: DevicePlatform)
enum class DevicePlatform { Android, Ios, Web }               // header values: android | ios | web
DevicePlatform.fromWire(raw: String?): DevicePlatform?        // a Device.platform; null for null / blank / unknown
// The list is locked to the server's ClientPlatform (minus Other) by a backend test: add a platform on both sides.
data class ApiConfig(val baseUrl: String, val clientVersion: String? = null)  // e.g. "http://10.0.2.2:8080", BuildConfig.VERSION_NAME
```

Every request sends `Authorization: Bearer <token>`, `X-Device-Id`, `X-Device-Name`, `X-Device-Platform`, `X-Time-Zone` (the device's IANA zone),
`X-Client-Platform` (= the device platform) and, when `ApiConfig.clientVersion` is set, `X-Client-Version`.
On `401 unauthorized` the client retries once with `token(forceRefresh = true)`.

## iOS (SwiftUI)

- Build: `./gradlew :shared:assembleSharedXCFramework` (macOS only) → `shared/build/XCFrameworks/{debug,release}/Shared.xcframework`
  (static `Shared` framework for `iosArm64`, `iosSimulatorArm64`, `iosX64`). Quick check: `:shared:linkDebugFrameworkIosSimulatorArm64`.
- Wiring from Swift (`shared.di`, iosMain): `IosKoinKt.startQualitySpend(auth:device:config:)` at launch
  (`startQualitySpendFake(backend: FakeBackend())` for SwiftUI previews and XCTest; no default args from Swift), then `SharedRepositories()` exposes every repository plus `clock`.
  Both must run before any repository is read and are safe to call repeatedly (previews, each XCTest `setUp`, fake after real):
  a running graph is stopped and replaced (`restartKoin`), so the last call wins; create a fresh `SharedRepositories()` after each call.
  Swift implements `AuthProvider` as a protocol: SKIE names the method `__token(forceRefresh:completionHandler:)`.
  Kotlin default arguments don't reach Swift (pass every parameter). `FakeQualitySpendData(thisDevice: DevicePlatform.Ios)` makes the iPhone "This device".
- SKIE 0.10.16 (pinned to the Kotlin version; analytics off) makes the API Swift-friendly: `Flow`/`StateFlow` →
  `AsyncSequence` (`for await x in repo.items`), `suspend fun` → `async throws`, sealed classes (`ApiResult`,
  `AppError`) and enums → exhaustive `switch onEnum(of: result) { case .ok(let v): … }`.
- Push (N4, iosMain): `startQualitySpend` also provides `UserDefaultsPushTokenStore` (the `PushTokenStore` keys in
  `UserDefaults`) and `PushTokenRegistrar`; `IosPush()` gives Swift the `registrar`, `registeredDeviceId()` (the recipient
  guard's synchronous read) and `muteRunner()` (over `setCategoryMuted`). Not on the fake graph. `SharedRepositories()
  .notificationSettings` is the settings repository.
- `RetirementMath.NAME_MAX` / `GoalMath.NAME_MAX` clash with the `<limits.h>` macro, so their ObjC name is
  `nameMaxLength` (`@ObjCName`); Swift still sees `NAME_MAX`. Avoid other C macro names (`PATH_MAX`, `INT_MAX` …) for public constants.
- iOS formatting/time zone come from `commonMain` (kotlinx-datetime); the HTTP engine is Darwin.

## Wire format

What every app (and the web) can rely on; `shared.api` DTOs are the source of truth.
- **Money** is integer cents (`…Cents: Long`), positive = spent, negative = refund/payment. Rates are basis points (`…Bp`).
- **Months** are `YYYY-MM` (`"2026-11"`); **dates** ISO `YYYY-MM-DD`; **instants** ISO-8601 UTC (`"2026-11-28T21:00:00Z"`).
- **Enums** are lowercase snake_case strings (`needs_reauth`, `one_time`, `day_of_month`); apps parse them leniently
  (an unknown value from a newer server maps to a safe default), the server strictly.
- **Ids** are opaque strings (UUIDs today). **Cursors** are opaque: send back `nextCursor` as `cursor`.
- **Paging**: lists that page take `limit` + `cursor` and return `{items, nextCursor}` (null = last page):
  `/v1/transactions`, `/v1/goals/{id}/entries`.
- **Errors**: `ErrorResponse(code, message, field?)`. `code` is stable and machine-readable; `message` is fine to show;
  `field` names the request field a validation error is about (`"goalCents"`, `"name"`, `"month"`), when known.
- **Pre-release: breaking changes are allowed until the first store release.** Until then the only installs are Matt's
  own debug builds, so a DTO or endpoint may change shape (update server, `shared` and this file together). The last
  pre-release break: `GET /v1/goals/{id}/entries` went from a bare array to `{items, nextCursor}`.
- **After the first store release, DTO changes are additive only**: new fields get a default (so an older server's
  response still decodes) and apps ignore unknown keys (so a newer server doesn't break older apps). Renaming, removing
  or changing a field's meaning needs a new field or path, or a minimum client version bump (below) in the same release.
- **Minimum client version**: the server can refuse old builds per platform (`MIN_CLIENT_VERSION_ANDROID`, `_IOS`,
  `_WEB`) with 426 `upgrade_required` → `AppError.UpgradeRequired` ("This version of QualitySpend is out of date. Update the app to keep
  going." for both `readMessage` and `message`). `X-Client-Platform` is an open enum (`ios`, `android`, `web` in the
  spec): any other value is "other" and never checked or refused; a request with no platform header isn't checked.

### Machine-readable contract (`api/openapi.yaml`)

For clients that can't use `shared` (the Next.js web app), the API is described by an OpenAPI 3.1 spec checked in at
`api/openapi.yaml`. It is **generated, never hand-edited**: `./gradlew :backend:openApi` builds it from the route table
`backend/.../routes/ApiSpec.kt` (method, path, query params, request/response DTO, status, 409 codes) and from these DTOs'
kotlinx.serialization descriptors (so `@SerialName`, nullability and defaults match the wire; `Long` is `int64`; string
fields with a fixed set of values, taken from the shared enums' `wire` values, are `enum` unions). Response schemas list
every property as required (the server writes defaults and nulls); request schemas require only properties without a default.
- **Adding or changing a route or DTO**: add its line to `ApiSpec.kt`, run `./gradlew :backend:openApi`, commit the YAML.
  `OpenApiSpecTest` (`:backend:test`) fails when the checked-in spec differs from a fresh generation, or when a registered
  `/v1` route isn't in `ApiSpec.kt` (or the table lists one the server doesn't have).
- **Golden JSON** (`shared/src/jvmTest/resources/golden/`): `DtoGoldenJsonTest` (`:shared:jvmTest`) serializes fixture
  overview, transaction, goal (with `derived`), goal-entries page, goal and retirement preview requests, bulk request/response,
  restore request/response, link-token request, Upcoming list and dismiss result, retirement (typed; linked, paused and
  released people with `eligibleAccounts`; a link result with `change`), and error DTOs and compares them to the checked-in files (and decodes them
  back), so a rename or removal fails loudly. For an intended change: `UPDATE_GOLDEN=1 ./gradlew :shared:jvmTest --tests
  '*DtoGoldenJsonTest*'`, review the diff, and regenerate the spec.
- **Web types**: `web/src/api/schema.d.ts` is generated from the spec (`pnpm api:types` in web/, openapi-typescript) and
  called through `openapi-fetch`; `pnpm check` regenerates it and fails on a diff (`pnpm api:check`).
- **Web golden files**: `./gradlew :shared:exportWebGolden` (or `pnpm golden`) writes `web/test/golden/*.json` (display
  strings for fixed inputs: money format/parse, dates, `ago`, `deviceSubtitle`; every `AppError` case's `readMessage` /
  `message`) and `web/test/fixtures/*.json` (`FakeQualitySpendData` as wire JSON, seen from "Chrome on Mac"). The web's
  TypeScript ports are tested word for word against them; `WebGoldenTest` (`:shared:jvmTest`) fails when they're stale,
  so changing a shared formatter or error message means re-exporting and keeping the web port in step.

### Web-facing transaction endpoints (W0.5)

Used by the web client through `api/openapi.yaml`; Android doesn't call them (its `TransactionsRepository` is unchanged).
DTOs are in `shared.api` (`QualitySpendApi.bulkUpdate` / `restoreTransactions`).
- `GET /v1/transactions` (and `/summary`): `category` repeats (any of several, `uncategorized` included), `excluded`,
  `categorySource` (repeats). List only: `sort=date|amount|merchant`, `order=asc|desc` (default desc; merchant asc,
  case-insensitive); ties go newest first (date, then `bankOrder`, then id), and the opaque cursor carries the order (a
  cursor from another order is 400 `field = "cursor"`; one from before V25 carries on from the next day).
- **Dates match the bank's list** (V25): a transaction's `date` is the day of the purchase (Plaid's `authorized_date`) when
  the bank reports one, else Plaid's `date`; so posting no longer moves a charge. `bankOrder` (lower = nearer the top)
  keeps the bank's order within a day: the bank lists a day's charges in the order Plaid sends them (checked against
  the real card), numbered in that order, each sync after the last. A bank linked before V25 re-reads its history once on its next sync (dates and order only).
- **Review queue** = `needsReview=true` in the default order, `limit=200` (the max page): date desc, `bankOrder` asc, id desc, which is
  exactly `transactionOrder` here (date, `bankOrder`, then id; UUID text order = Postgres uuid order). `ReviewQueue.count` is the loaded rows; the
  true total is `/summary?needsReview=true`. Overview's `needsReviewCount` counts only the month on screen on accounts
  with Count in Overview on (the Spent card's "6 transactions need review" link, `OverviewDisplay.spentCardLink`); its
  `needsReviewElsewhereCount` counts the shown accounts with it off, any month (no app shows it today).
  Its words (queue header, "1 of 6", the "Next: …" line, the sentence announced after Mark reviewed, "All caught up")
  are `display/ReviewDisplay` (web Review and iOS), exported to `web/test/golden/review.json`. **Intentional
  exception:** Android shows the overlapping lines from its own pluralized, localizable resources
  (`strings_detail.xml` `detail_next` / `detail_last` / `detail_caught_up`),
  so a wording change to the "Next: …" line, the last-one line or "All caught up" must edit both places.
  `reviewedAnnouncement`, `position` and `confirmLabel` have no Android equivalent today (Android could adopt
  `reviewedAnnouncement` for a TalkBack live region after Mark reviewed).
- **Overview** (`GET /v1/overview`): its sentences with a count, name or state (the Spent card's link via
  `spentCardLink(needsReviewCount, isCurrentMonth)`: "3 transactions need review" opening Transactions › Needs review for
  the month on screen, else "Recent transactions" on the current month, else none; re-auth title, Fix/Manage names,
  "Spent in November", Sync now's result, the error state's body) are
  `display/OverviewDisplay` (web Overview and iOS; Android takes `spentCardLink`'s state), exported with
  the cards' budget/goal/retirement/connection words to `web/test/golden/overview.json`. **Intentional exception:**
  Android shows the same words from its own pluralized, localizable resources (`strings_overview.xml`,
  `common_sync_*`), so a wording change must edit both places. `loadErrorBody` has no Android equivalent.
  The Spent card's graph: `OverviewDto.spendingDays` (null from an older server) has running totals by day for the month,
  through the person's today, and the whole month before, counted like `totalSpentCents` so the last one equals it.
  `display/SpendingChartDisplay.chart` turns them into the headline, daily amounts, day ticks, scrub readouts and
  screen reader text for every client; null = nothing to draw, so no graph and no gear.
- **Accounts**: the sentences with a name, count or state ("2 of 2 accounts active", Manage's and Sync now's names, a
  switch's "Show … in QualitySpend" and the last-account lock, "Credit card · Not in Overview", the credit limit helper,
  Link's and Fix's results, Sync now's re-auth result) are `display/AccountsDisplay`; Android's `AccountsUiState` builds
  its Kotlin-side labels from it. Exported to `web/test/golden/accounts.json` with `connectionTitle` /
  `connectionSourceText` / `connectionDetail`, `balanceDisplay` and `setAsideBreakdown` (from the server's `breakdown`)
  for each card and account shape; `web/test/fixtures/connections.json` (and Overview's fixture, from the same accounts)
  carries the server's `setAsideCents` and Free to spend fields. The web words `freeToSpendCents` and `breakdown` exactly
  as sent and never recomputes them; the local fallback in `setAsideBreakdown` / `freeToSpend` (goal edits not yet
  refreshed, or no server lines) is Android/iOS only. **Intentional exception:** the lines Android shows from `strings_accounts.xml` / `common_sync_fix`
  (fixed, linked, not in Overview, credit used, credit limit helper, Fix's name) must be edited in both places.
- **Connected banks summary** (2+ connections; Overview's account card and Accounts' Banks section,
  design/connected-banks/plan.md): `AccountsDisplay.banksSummary(connections, canManageBanks, syncing, now): BanksSummary?`,
  null for 0 or 1 connection (those screens stay as they are); `connections` may come in any order: it sorts them with
  `AccountsDisplay.sortConnections` (re-auth first, then the server's order; web's `sortConnections` is the same rule,
  and clients use it for the per-bank rows too). `BanksSummary(title, tone: BanksTone { Connected, Attention },
  status, detail, accessibilityLabel, pinned: List<PinnedBank(id, title, fixLabel, logo)>, showFix, ownerNoteCount)`; clients only
  render it. `title` = `banksTitle(n)` ("3 banks connected"); `status` = `banksAttention(k, n)` ("1 of 3 needs attention",
  "2 of 3 need attention") when any bank needs re-auth (tone `Attention`), else "Connected". "Needs attention" only ever
  means needs re-auth. `detail`, first match wins: `syncing` → "syncing…" (Accounts: any bank or Sync all; Overview passes
  false); then among **Connected** banks only (re-auth banks ignored): any `historyPending` → "syncing history…"; any never
  synced → "not synced yet"; every Connected bank has `bankCheckedAt` → the **oldest** → "updated 3 hours ago"; else the
  **oldest** `lastSyncedAt` → "synced 3 hours ago" (`Formatters.ago`); no Connected
  bank → null. `accessibilityLabel` = "title. status" plus ", detail" when there is one. `pinned` = the re-auth banks in
  that order (`connectionTitle`, `fixLabel`); `showFix` = `canManageBanks`; `ownerNoteCount` = 0 for an owner, else
  `pinned.size` (the client picks "it" / "them"). Exported (every field, with the input connections) to
  `web/test/golden/accounts.json` › `banksSummary` (`pinned` there omits `logo`: it's `bankLogo` of that connection).
- **Bank logos** (design/bank-logos/plan.md §7): `AccountsDisplay.bankLogo(connection): BankLogoModel?` is the one place
  the tile color is worked out. Null when `logoUrl` is null (the generic bank icon); else `BankLogoModel(url, tileArgb:
  Long /*0xAARRGGBB*/, hairline)` (`tileHex` = `#RRGGBB`): `brandColor` at 12% over white, each channel
  `round(255 + 0.12 × (c − 255))`, opaque and the same in light and dark; no or malformed (`^#[0-9A-Fa-f]{6}$`) brand
  color → `#FFFFFF` with `hairline = true`; a near-white plate (every channel ≥ `0xF8`) also gets `hairline = true`. `PinnedBank.logo` carries it. Clients fetch `url` (relative to the API base)
  with **no** auth header; a failed load silently shows the generic icon (never an error message). Exported as
  `bankLogo` (`url`, `tile`, `hairline`, or null) on every case of `web/test/golden/accounts.json` › `connections` and
  `overview.json` › `connections`, plus edge colors in `accounts.json` › `bankLogos`; web's port derives nothing else.
  Fake data: BCU and Sample bank have made-up logo URLs (`FakeQualitySpendData.LOGO_BCU` / `LOGO_SAMPLE`) and brand
  colors; the 529 plans have none.
- `POST /v1/transactions/bulk` (`BulkTransactionUpdate`): `ids` **or** `filter: TransactionFilterDto` (the list's filters as a
  body, resolved server-side over visible rows; 1,000 max, 400 `field = "filter"` above); changes `categoryId` (manual),
  `addLabelIds`, `removeLabelIds`, `markReviewed`/`reviewed` (`false` = back to Needs review), `excluded` (409
  `paid_from_savings` if any row is paid from savings). With `filter`, optional `expectedCount` = the count the client
  showed ("Select all 214 matching"): a different match count now is 409 `count_changed` (`AppError.CountChanged`, the
  server's sentence), nothing changed; `expectedCount` with `ids` is 400. `expectedCount` counts split purchases too.
  **A category skips split purchases**: their lines, category and review state stay, also when the request marks reviewed;
  labels and `excluded` in the same request still reach them. Without `categoryId` nothing is skipped. Response
  `{updated, previous: [TransactionSnapshotDto], splitsKept, reviewed}`: `updated` = `previous.size` = rows at least one
  part was applied to (even if it was already so); `splitsKept` = split purchases the category skipped; `reviewed` = rows
  this request moved out of Needs review. Every app sends `markReviewed` with a category.
  Its words (checkbox labels "Select Chipotle, $23.85", "3 selected", "Select all 214 matching", the category sheet's
  subtitle, `resultMessage`, the toasts and the Undo result) are `display/BulkDisplay`; the ones the web uses are exported
  to `web/test/golden/bulk.json`.
- **Selecting several on the phones** (design/multi-select/plan.md): `display/TransactionSelection.kt`, pure. State:
  `TransactionSelection?` (null = not selecting) and `MatchingCount?` (`summary(filter).count` with the filters it's for).
  `toggle` / `apply(offer, …)` for taps; `settled(filters, paged)` on **every** list change with that list's own filter
  (null = end selecting; its `message` is shown once); `view(filters, paged, matching, labels)` is everything drawn,
  including `target` for `bulkUpdate` (null = the buttons are disabled) and `offer` (null = no rows to offer). All matching
  without a count offers the loaded rows, so a count that can't be had is no dead end. `needsCount(filters, paged)`: when to
  ask for the count. `categoryRefusal`: say it instead of opening Set category (only split purchases). `tooMany`, then
  `caption`, then `searchCaption` (only when the search box is hidden) go beside the button. After a refused save,
  `restored(filters, paged, rowsGone)` is the selection to bring back.
- `TransactionDto.ruleId`: the rule that filed the row while `categorySource = rule` (null otherwise, or once that rule
  is deleted). Additive; Android ignores it. The web's single-row Undo sends it back in its restore snapshot, so a
  rule-filed row keeps its rule link.
- `POST /v1/transactions/restore` (`RestoreTransactionsRequest(items = previous)`): Undo. Each row is put back exactly
  (category, `categorySource`, `ruleId`, excluded, needsReview, labels), so a `manual` category stays manual. Rows that
  are gone, hidden or someone else's are **skipped and counted** (`{restored, skipped, items}`), never an error.
- `POST /v1/plaid/link-token` with `platform: "web"`: the server adds Plaid's OAuth `redirect_uri` from its
  `PLAID_WEB_REDIRECT_URIS` allow-list (per environment); the client never sends a URI. Android keeps sending
  `androidPackageName` (no `platform` needed).

## Derived values are server-computed

Matt's decision: **a new derived value (a total, a count, a status, a "left", a summary) goes in the server's response**, so
Android, iOS and the web show the same number without each re-implementing it. `shared` keeps math only where the UI must
move before the server answers (optimistic updates: review counts, a goal's saved amount, split balance) or where the
person is typing something not yet sent (Edit budgets' total, the goal editor's preview, the retirement editors). Existing
on-device math that the server's own rules share (`GoalMath`, `RetirementMath`) stays shared with the server, never forked.

**Retirement:** `GET /v1/retirement` returns `projection` (per person, household totals and the chart; null with nobody),
computed with the shared `RetirementMath` as of the user's month. `Retirement.household()` / `chart()` return the server's
values while they match the answers on screen and fall back to the same math on the device for an optimistic edit not
yet refreshed, a returns-slider preview or the editors' and wizard's previews. The web app reads `projection` directly.
"Puts in" is `contributionKind`: `percent` (`contributionBp` of salary) or `amount` (`contributionMonthlyCents` each
month, × 12 a year; the match covers it up to `matchUpToBp` of salary). Monthly, not per paycheck: the calculator has
no pay schedule. Both values are stored, so switching back restores the other; omitted on create = `percent`.
"Employer adds" is `matchKind` the same way: `percent` (`matchBp` of the contribution, up to `matchUpToBp` of salary) or
`amount` (`matchMonthlyCents` each month, whatever the person puts in; the cap doesn't apply and the apps hide it).

**Retirement balances from Plaid** (design/retirement-balances/plan.md). **The server owns** eligibility (the subtype list
and labels in `backend/.../service/Visibility.kt`, `RETIREMENT_ACCOUNTS`: shown investment accounts only), the overlay and
the sum; **shared owns** the words (`RetirementBalanceDisplay`). Each person's `balanceSource` is `typed`, `linked` (the
sum of `accountIds`' balances, never below $0, dated by the oldest snapshot: Plaid's `last_updated_datetime` when sent,
`balanceAsOf` true, else our sync time) or `paused` (a link isn't syncing; `paused.reason` in the order `reauth` > `hidden`
> `missing` > `no_balance`; the newer of the typed value and the last synced total is used, the typed one whenever a link
has no balance). `balanceCents` / `balanceUpdatedAt` (and so the projection) are that overlay, computed on every read
(GET, preview, link answers); the stored balance is written only at transitions: a typed save (409 `balance_linked` on a
`linked` person; clears `released`), unticking the last account, a move taking it, and release. An account counts for one
person (a DB constraint): `PUT /v1/retirement/people/{id}/accounts/{accountId}` moves it, releasing the other person
(`released.kind = moved`) if it was their last; unlinking a bank releases (`unlinked`) everyone linked to it and clears
**all** their links. Link writes take per-person row locks in id order. `eligibleAccounts` lists the household's shown
eligible accounts (`label`, `mask`, `unmarked`, `balanceCents` as reported (may be negative), `balanceDate`, `personId`,
`itemStatus`); a hidden linked account shows only as its person's `paused`. **Growth (Matt, Dec 17 2026):** when the
balance is synced data (linked; paused showing the synced total; typed again at the last synced total until a typed
save, `retirement_people.balance_synced`), `growsFrom` is its snapshot instant and the projection grows it to now at the
before-retirement return, `balance × (1 + r)^(days / 365)` on the exact elapsed time (`RetirementMath.growthYears` /
`startBalance`, the one place, used by the server and by device math through `RetirementPerson.growthYears`, which the
mapper fills from the client's clock). Typed balances (`growsFrom` null) count as entered today, and a future date never
grows: their projection is unchanged. "Today" (`parts.todayCents`, `balanceTodayCents`) stays the balance as shown; the
catch-up is part of growth, and the chart starts from the grown value. `growthYears` is computed when the plan is read
(server response, or the mapper with the client's clock), not ticking afterwards: an app left open for hours, or the
offline fake, projects from a slightly stale value until the next load (hours on a multi-day catch-up: negligible). A daily refresh (06:00 Central) queues the
ordinary sync for banks holding a linked account that haven't synced in 20 hours.

**Goals (W0.5 gap 3)**: every goal DTO carries `derived` (`GoalDerivedDto`), filled by the server's single goal read
(`goalViews`) with `SavingsGoalDto.withDerived(today, accountCanHold)` in `model/DerivedValuesMapping.kt`, i.e. the same
`localDisplay` / `localNextContribution` / `GoalMath` the apps run, as of the user's today: left, percent, effective
contribution, next contribution (date, amount, paychecks away, text), next increase, projected reach month and text,
paused-by-account, `canPause` / `canWithdraw` / `canPayFrom`, and the status, schedule, progress and increase lines with a
stable `statusKey` (`GoalStatusKey`) for clients that word them themselves. The mapper keeps them as `SavingsGoal.figures`
(`GoalFigures`, with the goal they came from as `basis`). `goal.display(today, accounts)` and `nextContribution(today, accounts)`
use them while the goal equals `basis`, `today` is their `asOf`, and the accounts passed (if any) give the same paused answer;
with accounts null, the server's paused-by-account is used instead of guessing. `GoalDisplay` gains `statusKey`, `canPause`,
`canWithdraw`, `canPayFrom` (the goal sheet reads these). Still local: optimistic copies (`withSaved`, `edited`, … keep stale
figures that no longer match `basis`), the fakes, and the editor's preview (`edited` / `newGoal` + the same display functions).

**Previews (W0.5 gaps 4–5)**, for the web; Android keeps its local math (the same `:shared` code): `POST /v1/goals/preview`
(`GoalPreviewRequest`) answers `goalPreviewDto(existing, draft, today, accountCanHold)`: the goal `edited(draft)` (or
`draft.newGoal`) with `derived`. `POST /v1/retirement/preview` (`RetirementPreviewRequest`: settings fields and per-person
overrides, or a new person) answers a `RetirementDto` with `RetirementMath.projectionDto`. Both run in a READ ONLY
transaction, are owner-scoped (404), validated like the writes, and share a per-user rate (~10/s; 429 `rate_limited`).
`QualitySpendApi` doesn't call them.

**Free to spend, budget month, bills (W0.5 gaps 6–8)**, same pattern: the server fills the derived DTO fields with the shared
functions in `model/DerivedValuesMapping.kt` (`AccountDto.withFreeToSpend(goals)`, `BudgetMonthDto.withFigures(today)`,
`BillMonthDto.withTotals()`, `List<BillPointDto>.toHistoryDto()`), and the mappers keep them on the models as `figures`
(`Account.freeToSpendFigures`, `BudgetLine.figures`, `BudgetMonth.figures`, `BillMonth.figures`, `BillHistory.summary`) with
the numbers they came from. The display functions below use them while the model still holds those numbers and fall back to
the same math otherwise (a copy edited in place, the fakes, an older server): `account.spendable` / `freeToSpend(setAside)`
(the server's when `setAside` is its total) / `setAsideBreakdown(goals)` (the server's lines while they name the same goals
and amounts as the loaded goals, or goals aren't loaded, so the sheet names each goal instead of one "Set aside" line; live
goals that differ, e.g. an add not yet refreshed, are worked out here); `BudgetLine.display()` (status, percent);
`BudgetMonth.spentInBudgeted` and `summary(today)` (left, percent, and days left when the server's `asOf` is `today`);
`BillMonth.billsTotal` / `withholdingTotal` / `left`; `BillHistory.stats()`. Still worked out on the device: bar fills
(`progress`, from the same numbers), the spending bar's shares, and the typing/optimistic cases listed above.

## Results and errors

Every suspend call that can fail returns `ApiResult<T>` (`shared.core`); nothing throws to the UI.

```kotlin
sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>
    data class Err(val error: AppError) : ApiResult<Nothing>
}
// helpers: onOk {}, onErr {}, getOrNull(), map {}

sealed interface AppError {
    val message: String       // = writeMessage (kept for existing callers)
    val writeMessage: String  // an edit failed: Offline → "You're offline. Changes weren't saved."
    val readMessage: String   // a load/refresh/sync failed: Offline → "You're offline. Try again.",
                              //   Server → "Couldn't load. Try again."; others same as message
                              //   (platform-neutral: the same words on Android, iOS and web)
}
  Offline              // no connection / timeout ("You're offline. Changes weren't saved.")
  Unauthorized         // token rejected after refresh → go to Sign in
  DeviceSignedOut      // code device_signed_out → this device was signed out elsewhere, or was idle
                       //   DevicePolicy.IDLE_DAYS (60)+ days → Sign in; a fresh sign-in re-admits it. Also: a device
                       //   id the server hasn't seen, whose sign-in is over 10 minutes old or from before the
                       //   person's latest device sign-out (a copied session can't return under a new id).
                       //   A known device's sign-in must be newer than that device's own last sign-out
  AccountDeleted       // code account_deleted → the account was deleted (here or elsewhere) → Sign in
  NotInvited           // 403 not_invited → sign-up is invite-only and this email isn't on ALLOWED_EMAILS → Sign in
  NeedsReauth(itemId)  // code needs_reauth → show "Fix connection"
  DuplicateName        // code duplicate_name (category/label name already used)
  DuplicateRule        // code duplicate_rule (same field + operator + value already has a rule)
  SplitMismatch        // code split_mismatch
  AlreadyLinked        // code already_linked
  NotFound
  Validation(message, field?)  // other 400s; message comes from the server and is fine to show; field = ErrorResponse.field
  CountChanged(message)  // 409 count_changed: "all 214 matching" is a different number now; nothing changed, ask for the count again
  UpgradeRequired      // 426 upgrade_required: this build is older than the server's minimum → ask to update
  Plaid(message)       // 502 plaid_error
  OwnerOnly(message)   // 403 owner_only: a family member tried an owner-only action (banks, account settings, family)
  InvalidCode(message) // 404 invalid_code: a family code that's wrong, expired, used or for another email
  HasBanks(message)    // 409 has_banks: unlink banks before joining a family
  AlreadyMember(message) // 409 already_member: invitee already in the family / joiner already in one
                       // 409 has_members, not_member and 429 rate_limited are Validation(server's message),
                       // as are 409 balance_linked / account_taken and 400 not_retirement (retirement links)
  Server(code, message)// anything else
```

`SessionRepository.events: SharedFlow<SessionEvent>` emits `SessionEvent.SignedOut(reason: AppError)`
whenever any call hits `Unauthorized`, `DeviceSignedOut` or `AccountDeleted`; the app navigates to Sign in on it.

## Loading state

```kotlin
data class Loadable<out T>(val value: T? = null, val loading: Boolean = false, val error: AppError? = null)
```

Repositories expose `StateFlow<Loadable<T>>`. They keep the last value in memory, so returning to a
screen renders instantly; `refresh()` keeps `value` and sets `loading = true` (pull-to-refresh spinner).
Screens call `refresh()` (or `ensureLoaded()`, which only fetches if nothing is cached) from their ViewModel.

## Domain models (`shared.model`)

- `Money(cents: Long)` (value class). Positive = spent, negative = refund/payment.
  `format()` → `"$2,219.36"`, `"-$12.00"`; `formatShort()` drops `.00` → `"$2,800"`; `Money.parse("23.85")`;
  `+ - compareTo`, `abs`, `isZero`. en-US only.
- Dates: `kotlinx.datetime.LocalDate`, `YearMonth` (kotlinx-datetime), `kotlin.time.Instant`.
- `Transaction(id, accountId, date, merchant, amount: Money, pending, categoryId: String? /*null = Uncategorized*/,
  categorySource: CategorySource /*Plaid, Rule, Manual, None*/, plaidCategory, excluded, needsReview, note,
  labelIds, splits: List<Split(categoryId, amount)>, paidFromGoal: PaidFromGoal?)` with `isSplit`, `isUncategorized`,
  `canPayFromSavings` (amount > 0 and not excluded), `countsInSpending` (not paid from savings; the server's
  `SPENDING_TRANSACTIONS`, used by Overview's optimistic uncategorized count). `PaidFromGoal(goalId, goalName, entryId, amount /*what the goal gave*/)`
  with `isPending`: paid from savings, so left out of budgets and Overview spending in full (still in Transactions).
- `Category(id, name, position, monthlyBudget: Money? /*null = No budget (track only)*/, rollover, archived)`.
  `Category.UNCATEGORIZED_ID = "uncategorized"` for filters.
- `Label(id, name)`.
- `Rule(id, field: RuleField /*Merchant, Amount, Account, PlaidCategory*/, op: RuleOp /*Contains, Is,
  StartsWith, GreaterThan, LessThan*/, value, categoryId, labelIds, position, enabled)`;
  `RuleDraft(field, op, value, categoryId, labelIds, enabled)`; `rule.conditionText()` → `Merchant contains “Holiday”`.
- `Connection(id, institutionName, status: ConnectionStatus /*Connected, NeedsReauth*/, lastSyncedAt, historyPending,
  accounts: List<Account(id, name, mask, type, subtype, shown, balance, available, creditLimit, manualCreditLimit, inOverview)>,
  logoUrl: String? = null, brandColor: String? = null, bankCheckedAt: Instant? = null)`; `bankCheckedAt` is when Plaid
  last pulled the bank (rows say "updated 3 hours ago" / "Bank checked 3 hours ago" from it, else "synced …" from
  `lastSyncedAt`, which is only when we last asked Plaid). `SyncResult(added, modified, removed, refreshing = false)`:
  `refreshing` = the server also asked the bank to check now (`OverviewDisplay.SYNC_CHECKING_BANK` when nothing new); `logoUrl` is the bank's logo relative to the API base, versioned
  (`/v1/institutions/ins_…/logo?v=…`, public, no auth header; null = generic bank icon); `brandColor` is Plaid's raw
  `#RRGGBB`, only with a `logoUrl` (shown through `AccountsDisplay.bankLogo`, below);
  `account.displayName` → `BCU Visa Signature ••4417`; `effectiveCreditLimit` = the typed-in limit, else the bank's.
  Balances are Plaid's cached ones, refreshed on every sync (null when the bank doesn't report them; credit `balance` =
  amount owed). Show them with `account.balanceDisplay()` (amount, "$4,587.62 available of $5,000.00" / "Over limit by …",
  credit-used fraction, TalkBack label) and `account.typeLabel`.
  `shown` = "Show in QualitySpend" (default true; stored on the server, `PATCH /v1/accounts/{id}`). An account that is off keeps
  syncing, but the server leaves its transactions out of the transaction list, review queue, Overview, budgets and
  rule "apply to past". Filters (e.g. the Account filter) should only offer accounts where `shown`.
  `setAside` = what the account's active and reached savings goals hold (server's sum; paused goals count).
  `inOverview` = "Count in Overview & budgets": off keeps the account's transactions in Transactions (list, search,
  review queue) but out of Overview and budgets (`TransactionFilter(overviewOnly = true)` mirrors that).
- `SavingsGoal(id, name, position, goal, accountId: String? /*null after its bank was removed: saving pauses*/, contribution,
  scheduleDay /*1–28 or GoalMath.LAST_DAY = 31*/, status: GoalStatus /*Active, Reached, Paid, Completed*/, saved,
  scheduleStart, scheduledThrough /*schedule bookkeeping for nextContribution: never show these*/, paycheck: PaycheckSchedule?,
  increase: AutoIncrease?, kept /*"Keep $150 in Couch": reached below its target, saves nothing more until it's met again,
  its goal amount is raised, or it's reopened; shows "Kept · not saving"*/, autoSave /*off: grows only by money added by
  hand (a bonus); no next contribution, projection, paycheck or increase; shows "Auto save off"; `contribution` keeps
  the last amount (0 if never set) for turning it back on, which saves from today without catch-up*/, savingPaused /*"Pause
  saving" (only `canPause`: active with Auto save on): the job sets nothing aside, no next contribution or projection,
  shows "Paused"; `setSavingPaused(id, false)` resumes from today (`withSavingPaused`), no catch-up. Not `isPaused`
  (a missing account)*/)` with `left` and `schedule` (`GoalSchedule.DayOfMonth` / `Paycheck`, from `paycheck`).
  `PaycheckSchedule(payer /*the server's merchant key*/, payerName, every /*1 = every paycheck, 2 = every other*/, counted
  /*paychecks seen since the schedule started*/, lastOn, cadenceDays /*the payer's latest deposit and usual gap: null = unknown*/)`;
  `AutoIncrease(plan: IncreasePlan(kind: IncreaseKind /*Percent (value in basis points) or Amount (cents)*/, value, everyMonths), nextOn,
  anchor /*the first increase: each one falls on anchor + k × everyMonths, so the 31st stays the month's end*/)`.
  `PaycheckCandidate(payer, name, cadenceDays?, recent: List<Deposit(date, amount)>)` (newest first) with `schedule(every)`.
  **`status.holdsMoney` (Active or Reached) is what every list and total filters on**, never a hand-written status list.
  Money is set aside on paper only; a goal is never a category (not in pickers, rules, spending or review).
  `SavingsEntry(id, goalId, kind: EntryKind /*Scheduled, OneTime, Withdrawal, Paid*/, amount /*+ adds, − takes*/, onDate,
  transactionId, note, createdAt, fromPaycheck)` with `isPending` (optimistic, not saved yet); `GoalDraft(name, goal, accountId?, contribution,
  scheduleDay, paycheck: PaycheckSchedule? /*null = day of the month*/, increase: IncreasePlan? /*null = off*/)`
  (`accountId` is required to create; null on an edit keeps the goal's account, so a goal whose bank was removed can be renamed).
- `GoalMath` (the server's contribution job uses it too): `LAST_DAY`, `MAX_CENTS` ($10M), `NAME_MAX` (40), `NOTE_MAX` (200),
  `scheduledDate(month, day)` (31 clamps to the last day), `nextScheduledDate(day, scheduleStart, scheduledThrough)` (one per
  calendar month; a goal that goes back to saving restarts from today, no catch-up), `periodKey(date)` → `"2026-12"`,
  `cappedContribution`, `statusFor(status, saved, goal)` (Paid/Completed never change: their ledger is closed),
  `canWithdraw`, `projectedReachDate(goal, today)`, `paidAmount(purchase, saved)` (min of the two); `goal.withSaved(delta, today)`,
  `goal.reopened(today)`, `goal.edited(draft, today)`. **What an edit resets is one shared rule, `GoalMath.scheduleEdit(before:
  ScheduleSide, after: ScheduleSide, accountChanged)` → `ScheduleEdit(restart, resetCount, moveIncrease)`**, used by the server's PATCH
  and `edited`: switching schedules, another payer, or another account for a paycheck goal restarts from today (deposits before it
  don't count) and resets the count; a new "every" resets the count (the next paycheck saves); turning the increase on or a new
  `everyMonths` moves the next increase (and anchor) to everyMonths from today (`startIncrease`); a new amount keeps the date.
  `draft.newGoal(today)`. Paychecks: `paycheckSaves(counted, every)` (the first counted saves, then every Nth), `paychecksUntilNext`,
  `expectedPaycheck(p, today, k)` (from `lastOn` + `cadenceDays`; null when unknown). Auto increase: `increased(contribution, plan)`
  (percent rounded half up to the cent), `applyIncreases(contribution, increase, scheduleStart, upTo)` (increases due before
  `scheduleStart`, i.e. while reached/completed/paused, are skipped, not caught up), `effectiveIncrease(goal, today)`, `plusMonths`.
  An increase due today counts as applied (the job applies it on its first run today). `upcoming(goal, today)`: the coming (date, amount) contributions with increases applied, which `projectedReachDate` and
  `nextContribution` use (empty for paychecks without a known cadence). `goal.canPayFrom` (holds money and has some), `goal.afterPaying(amount, today)` (emptied → Paid; a
  reached goal with money left is `kept`; one still saving keeps saving), `goal.afterUnpaying(amount, today)` (Paid reopens). `GoalPayment(transaction, goal, reachedBefore)` with
  `moneyLeft` and `asksKeepOrTakeOut` (only a goal that had reached its target asks; one still saving keeps what's left).
- Paused: `account.canHoldGoal` (shown checking/savings) and `goal.isPaused(accounts)` (active, and its account is missing,
  unknown or can't hold a goal). The server's job uses the same rule (`canHoldGoalSql`), so the apps show as paused exactly
  the goals it skips. `goal.display(today, accounts)` / `nextContribution(today, accounts)` take the accounts for this;
  pass null while accounts aren't loaded (or failed), so no goal is called paused on a guess.
- `Me(userId, email, displayName, deviceId, role: FamilyRole, familyOwnerName)`: **`userId` is the signed-in person**, not
  the family's data owner; `role` is `Owner` (own data, or a family's owner) or `Member` (sees and edits
  `familyOwnerName`'s data; null for an owner). Older servers without `role` read as `Owner`; an unknown role reads as `Member`.
  `Device(id, displayName, platform, lastActiveAt, current)`: `platform` is the wire string and may be one this build
  doesn't know (`DevicePlatform.fromWire` → null); such a device is never grouped or bulk-targeted by platform.
- `DevicePolicy` (`core/`, shared with the server): `IDLE_DAYS = 60`, `ACTIVE_NOW = 5.minutes` (the server's touch
  throttle), `isIdle(lastActiveAt, now)` ⇔ `now - lastActiveAt >= IDLE_DAYS` (exactly 60 days is idle; the server's
  SQL uses the same boundary and signs idle devices out lazily on `GET /v1/devices` and on their next request).
- `BudgetMonth(month, lines: List<BudgetLine>, totalBudget, spentInBudgeted, totalSpent, uncategorized)`;
  `BudgetLine(categoryId, categoryName, budget: Money?, carryIn, spent, remaining: Money?, rollover)`.
- `Overview(month, budget: BudgetMonth, needsReviewCount, uncategorizedCount, reviewPreview: List<Transaction>,
  connections: List<Connection>, goalsSummary: GoalsSummary(goals, count, totalSaved, totalGoal))` — one call
  (`GET /v1/overview`). `goalsSummary.goals` are the goals that hold money (the Saving card); the totals are the server's.
  `overview.savingGoals(live)` picks the card's goals and `overview.savingSummary(live)` its goals + totals:
  `GoalsRepository.goals` once something loaded it (so edits show at once; totals recomputed by `GoalsSummary.of`), else
  the server's summary as sent; `GoalsSummary.totalText()` is the card's "$4,700 saved of $8,000" (null without goals); Overview itself doesn't fetch `/v1/goals` (its goal
  sheets load goals when one opens; pull-to-refresh refreshes goals only if they're loaded).

- Bills (`Bills.kt`): `BillMonth(month, cards, balanceBefore?, suggestions: List<BillSuggestion(key, name)>, canRestoreSuggestions,
  labelUse: List<BillLabelUse(labelId, typeId, cardName, inUse)>)` with `bills`, `withholding`, `billsTotal`,
  `withholdingTotal`, `left` (null without a balance). `BillCard(typeId, name, kind: BillKind /*Bill, Withholding*/, amount?
  /*null: nothing that month, "—"*/, payee?, paid, fromLabel /*the month's transactions with labelId, not the sheet*/,
  labelId?, labelName?, endMonth? /*removed: the first month without it*/, labelFrom? /*null: every month*/)`; `pending`: just
  added, no answer yet (don't load its chart). `BillPoint(month, amount?, payee?, cardName?)`;
  `BillHistory(points, summary, continuesOn: BillContinuesOn(cardName, month)?)`. An older server's missing fields are empty or null.
  **`BillsRepository`** (a `month` argument is the month on screen; it sends the device's date as `today` itself):
  - `month(m)` / `refresh(m)` (cached; reloads on data changes), `history(typeId, month)` (12 months and the server's
    average/high/low, from `GET /v1/bill-types/{id}/chart`; not cached).
  - `newCard(month, kind, name, amount?, suggestionKey?)` → `NewBillCard` (with its `createId`), then `add(card)` →
    `AddedBillCard(typeId, result: BillAddResult /*New, Back; unknown = New*/, month)`. With a `suggestionKey` the card shows at
    once as `card.pendingId` ("pending-{createId}"), over any refetch; without one it shows when saved. No answer: sent once
    more, then rolled back, and `newCard` with the same values gives the same `createId` again, until a card is removed.
    `savedCardId(pendingId)`: the saved card's id (else null), there before the add puts that card in the months, so a screen can keep its place.
  - `rename(typeId, name, month)`, `setLabel(typeId, labelId?, month)`, `createLabel(typeId, name, month)` → the `BillCard`
    (no month's amount in it; pass it to `BillsText.labelSaved`). Not optimistic.
  - `remove(typeId, month)` → `BillRemoval` (Undo only if `canUndo`), `undoRemove(removal)`. Optimistic.
  - These four writes take a `pending` card's id too: they wait for its add and go out with the real id (a remove shows at
    once). If the add fails they return its error, and a sign-out ends the wait; neither sends anything. `setAmount` doesn't
    wait, so `BillCard.actions` hides the amount until then.
  - `hideSuggestions(month, key?)` (null: all) → `HiddenBillSuggestions`; `restoreSuggestions(hidden?)` is its Undo, or (null)
    "Show suggestions". Optimistic, except the latter: only the server knows what was hidden.
  - `setAmount`, `removeAmount`, `setBalanceBefore`: as before, shown when saved.
  - `markWalkthroughSeen()`: `SessionRepository.markGuideSeen("bills")` (pending set, retries: see Walkthroughs below).
  - After any change to cards, labels or suggestions, saved or failed, the loaded months refetch once. **Don't call `refresh`
    after them.** Errors are `.message`.
  Display (`BillsDisplay.kt`): `amountText`, `accessibilityText`, `BillHistory.stats()` (the server's average/high/low;
  `List<BillPoint>.stats()` works them out: over months above $0, average rounded down to the cent), `payeeChanges()`,
  `BillPoint.caption()`, `subtitle` (payee, "From last month", "Not posted yet", "No label yet", "Nothing posted"). Setup:
  `suggestedLabelName` (cut at 40), `BillMonth.labelChoices(typeId, cardName, labels)` (the Create / Use button and the label
  list, sorted: its own, usable, in use), `billNameInput`, `BillCard.actions(locked)`, `billsCanAdd(locked)`, `billsWalkthroughDue(month, me, sheetOpen)`,
  `BillSuggestion.icon` (a `BillIcon` each app draws; null for an unknown key),
  `billsSections(month?, locked, editing)` (`BillsEditing.kt`): what each section shows, from the tables in
  design/bills-setup/edit-mode.md §3: `bills` (`button` Edit / Done / null, `suggestions` with Hide all, `addBill`,
  `showSuggestions`, `empty`, `tapACard`), `withholding` (`shown`, `button`, `whatItIs`, `add`, `tapACard`) and
  `hintShowSuggestions` (the Bill cards hint offers Show suggestions: can restore and not locked, whatever the mode). It applies `billsCanAdd` and reads the month's suggestions itself: draw only what it says.
  `BillsEditing(month, sections)` is the mode (`isEditing(kind)`); a client holds the value and calls `on(BillsEditingEvent)` for each tap or
  navigation (`Toggled`, `AddStarted`, `SuggestionsShown`, `HideUndone`, `MonthChanged`, `Locked`, `LeftBills`; when to send
  each: §4), never for a server answer. Words: `BillsText.edit(button)`, `editSpoken(kind, button)`,
  `editAnnounced(kind, editing)`, `TAP_A_CARD`. `bills-setup.json` has every row (`sections`), event sequences (`editing`) and
  the words (`editText`).
  `BillsText` (snackbars and month strings; the walkthrough's pages `guide` and the hints' words `hint(BillsHint)`, with `BillsGuideExample` for its pictures; `labelSaved(card, justAdded, created)` picks the label snackbar); the chart's `cardDividers()` (indexes with a line after them),
  `spokenCaption(index, cardName)`, `earlierCardsLine()`, `BillHistory.continuesLine(cardName)`, `hasAmounts`. The web's copy is
  checked by `web/test/golden/bills-setup.json`. The web ports these rules rather than sharing them, so a change here goes
  through the golden files (`pnpm golden` in `web/`), which its tests replay.
  Withholding is set by hand (`setAmount`) and never from
  a label: a month without any withholding entries shows the latest earlier month's set (`carried`), and setting one saves
  that month's whole set. `setBalanceBefore(month, money?)` is the person's own snapshot; the math (`left`) needs it.
  The sheet's history is imported once with `backend/dev/import-bills.py`.
  Fakes: `FakeBillsRepository` is the real repository over `FakeBillsServer`, which follows the server's rules.
  `FakeBackend.billsServer` is the imported November (`FakeBills.sample()`); set `FakeBillsServer()` before first use for a first
  visit, or build one from `FakeBillCard`s. `gate` holds changes under way, `calls` lists requests, and
  `FakeBackend.setSeenGuides(emptyList())` makes the walkthrough due.
  **The server's rules** (design/bills-setup/plan.md §2; the cases are in `web/test/golden/bills-rules.json`, written by the
  backend's `BillsRulesGoldenTest` with `./gradlew :backend:billsRulesGolden`; the fakes follow them):
  - *A card shows* from the month it was added until the month it was removed from (`BillCardDto.endMonth`, the first month
    without it), with or without an amount. One that was never added by hand (an old import) shows only in a month with an
    amount, or the month after one. Removing, adding again, Undo and moving a label never change an earlier month.
  - *Amounts:* the imported entry, else the label's posted transactions from `labelFrom` on (null: every month), else the
    typed one. Nothing counts in a month the card isn't on the screen, and typing an amount there is 404.
  - *One label, one card:* picking a label another card on the screen uses is 409 `label_in_use`; one from an old card counts
    from where that card ended, or the month on screen if that's later (`labelFrom` says which). `BillMonthDto.labelUse`
    lists every card using a label (`inUse: true`: show the label as taken by `cardName`, unless `typeId` is the card being
    edited). `inUse: false` means the label is free to pick and `cardName` is an old card (removed, or an import off the
    screen) whose months the picking card's chart will show: offer it as "From your old … card". At most one per label, and
    only when no card uses it. A label not listed is free, with no old months to show.
    The suggestion calls (`/v1/bill-suggestions/dismiss`, `/restore`) return 204: refetch the month.
  - *The chart goes by the label:* months before `labelFrom` come from the card that held the label then, with `cardName` when
    it has another name. `BillHistoryDto.continuesOn` is where a removed card's label went (`/chart` only).
  - *`today`:* clients send their local date (`?today=YYYY-MM-DD`) on every Bills call that returns a month, and on
    `PATCH /v1/bill-types/{id}`. It only picks which months get `suggestions` (its month and the next) and the month of a
    PATCH without one. The server uses its own date in America/Chicago when it's missing or more than 2 days off.
  - *Adding* sends a random `createId`; the same one again returns the card as it is (200, not 201). `result` is a string:
    treat an unknown one as `new`. *Remove* returns `previous`, which *restore* (Undo) takes back.
  - New 409s are `AppError.Validation` with the server's sentence: `name_until` (`field = "name"`), `label_in_use`,
    `card_removed`, `undo_name_taken`, `undo_label_taken`, `undo_changed`. `duplicate_name` stays `DuplicateName`.
  - `MeResponse.seenGuides` (null from an older server: show no walkthrough) and `PUT /v1/me/guides/{bills|welcome|welcome_web}`
    are the person's own; cards, labels and hidden suggestions are the household's. Both roles can do everything in Bills.

- Family (`model/Family.kt`): `Family(role, owner: FamilyPerson(id, name, email, isYou), members: List<FamilyMember(id, name,
  email, joinedAt, isYou)> /*oldest first*/, invites: List<FamilyInvite(id, email, expiresAt)> /*pending; empty for a member*/)`
  with `capabilities` and `deleteAccountDeletesFamilyData` (an owner with members: Delete account's confirm must say the family's
  data goes too); `displayName` = name, else email, else "Someone". `CreatedInvite(id, email, code /*8 chars, no dash; shown
  only now*/, joinUrl /*the QR payload*/, expiresAt)`. **Screens gate on `FamilyRole.capabilities` (`me.role.capabilities` or
  `family.capabilities`), never on the role**: `FamilyCapabilities(canManageBanks /*link, Fix, remove*/, canEditAccountSettings
  /*show/hide, Count in Overview, savings, credit limit*/, canManageFamily /*invite, withdraw, remove*/, canJoinFamily,
  canLeaveFamily)`. Owner: all but leave; member: only leave. **`me` null/error means gate nothing owner-only and show
  loading/retry**: use `FamilyCapabilities.of(me.value)` (`None`, all false, while `me` has no value), never a fallback
  role; clients call `SessionRepository.refreshMe()` on `me` when it's empty or failed. Everything else (review, categorize, split, labels, budgets,
  rules, goals, bills, retirement, Sync now) both roles do.

## Display logic (`shared.display`) — pure functions, unit-tested; use them so iOS matches

- Transactions and detail (Android and iOS both use these): `display/TransactionRows` (`TransactionRowModel`,
  `Transaction.toRowModel`, `List<Category>.nameLookup()`, `transactionDayRows` → day-grouped rows),
  `display/CategoryOptions` (`PickerOption`, `categoryOptions`, `inlineCategoryOptions` capped at `INLINE_MOST_USED` by
  `categoryUsage`), `display/TransactionFilters` (`TxnView`, `TxnFilters.toFilter()`, `narrowed`) and
  `display/SplitText` (amount text ↔ cents, `balance`, `autoAmount` for the auto line, `line` → `Split`).
  `Formatters.money(cents)` is for Swift, where `Money` is a bare Int64.
- One category's month (a Budgets › Spending row, opened; Android and iOS; web ports it in `web/src/display/categoryMonth.ts`): `display/CategoryMonthDisplay`:
  `filter(categoryId, month)` for the pager (`spendingOnly`, so list, graph and budget line agree), `summary(budget, …)` →
  `CategoryMonthSummary` (spent, "of $350" / "Track only · no budget", percent, status, carried over, bar's spoken name and
  state), `dayRows` and `emptyTitle` / `emptyBody`. A split purchase shows only the part filed there
  (`Transaction.amountIn`, `toCategoryRowModel`: "$38.20", "Part of $64.19 · rest in Kids & school"). The graph is
  `SpendingChartDisplay.chart(categoryDays, …)` with the same `SpendingGraphStore` choice as Overview's.
  Reload the list when the days' totals change: an edit elsewhere can add a purchase the pager never loaded.
- Year in review (Overview's calendar button; Android and iOS; web ports it in `web/src/display/yearReview.ts`): `SpendingYear(year, months: List<SpendingMonth(month,
  total)>, total, firstYear)` and `display/YearReviewDisplay`: `switcher(year, firstYear, today)` → `YearSwitcherModel` (the
  years the arrows go to, null = off: never past this year or before `firstYear`, and no going back until a year has loaded;
  keep the last known `firstYear` while the next year loads), `model(year, today)` → `YearReviewModel` (heading "Spent in
  2026 so far", exact total, `emptyText`, twelve `YearMonthCard`s: whole dollars (`Money.formatWhole`), "so far" on the
  current month, no amount and `canOpen = false` for one that hasn't started, exact amount in `accessibilityText`).
  Tapping a card returns to Overview on that month. `TITLE`, `BACK_LABEL` and `LOADING_LABEL` are the screen's words.
  Show the server's total, never the sum of the cards: on purpose, a purchase dated in a month that hasn't started counts in
  the total while its card shows no amount.
- Overview (Android and iOS): `display/OverviewRows` (`BudgetMonth.monthSummary` → `MonthSummaryModel(monthName,
  daysLeft, totalSpent, totalCaption)`: the Spent card's heading, days left, total and caption; no budget figures, the
  month's budget total lives on Budgets' Total budget card), `BudgetLine.toOverviewRow` → `BudgetRowModel`, `syncRows`
  (re-auth first) → `SyncRowModel`, `recentDayRows` for the Recent sheet). Android's `OverviewUiState` keeps typealiases
  to these. Web ports `totalBudget`/`totalBudgetCaption` in `web/src/display/budgets.ts` from `budgetSummary` (no new
  money math; `fill` is the server percent capped, checked against `progress` to 2dp in `golden-budgets.test.ts`, every
  other field exact).
- Budgets › Spending (Android and iOS): `display/BudgetsRows` (`BudgetMonth.budgetsContent(today, uncategorizedCount)` →
  `BudgetsContent`: rows, track-only rows, the spending bar, `totalBudget: TotalBudgetModel?` and `daysLeftText` ("2 days
  left", "Last day", null for another month: the month switcher's subtitle).
  `BudgetMonth.totalBudgetModel(today)` → `TotalBudgetModel(spentText, ofText, leftText, over, progress, percent, caption,
  barLabel "Total budget, November 2026", barState "78% of budget used, $615.63 left", accessibilityText "$2,184.37 of
  $2,800, 78%, $615.63 left. Sum of all 7 category budgets.")`. Rules (plan §3a): shown only when `hasBudgets`
  (`totalBudget > 0`; all $0 → null). Every amount is copied from `summary(today)` (no new math): total is the server's
  `totalBudgetCents` and left is `leftCents`, both **without** rollover carry-in, so the rows' remainders (which include
  carry-in) add up to card left + Σ carry-in. Spent includes lines budgeted at $0. `totalBudgetCaption(lines)`: N = lines
  budgeted above $0; N ≥ 2 "Sum of all 7 category budgets", N = 1 "Only Groceries has a budget" (the name verbatim, built
  by concatenation, never a format string; show it as plain text: Android `Text(String)`, iOS `Text(verbatim:)`), plus
  `TOTAL_BUDGET_UNCOUNTED` ". Spending in categories without a budget isn't counted." when a no-budget line has spending
  (Uncategorized isn't a line). Golden `budgets.json` › `months[]` carries `daysLeftText` and `totalBudget` (null, or the
  model's fields) for the cases november, shapes, empty, over, single, singleSuffix, zeroBudget, allZero, rollover,
  noBudgets, pastMonth.
- Manage categories (iOS; Android keeps its own list): `display/CategoriesRows` (`manageCategoryRows(all)` → active in the
  person's order with `canMoveUp/Down`, archived by name; `Category.budgetCaption` "$900 a month · Rolls over";
  `movedIds(ids, id, delta)` for the up/down arrows, null at an end; `activeNameClash` for "Use Groceries";
  `budgetInputText` / `budgetChangedTo(budget)` so Swift never touches `Money`).
- Rules (Android and iOS): `display/RulesRows` (`ruleRows(rules, categories, labels, accounts)` → `RuleRowModel` numbered
  from 1, condition text, category and label names, `canMoveUp/Down`; iOS also takes `ruleSavedMessage(updated)` and
  `rulesRanMessage(updated)`). Search: `showsRuleSearch(count, query)` (from `RULES_SEARCH_MIN` = 6 rules, or while a
  search is typed) and `filterRuleRows(rows, query)` (every word in the condition, category or labels; case and quotes
  ignored; rows keep their run numbers). Web ports both (`display/rules.ts`, golden `rules.json` › `filter`).
  Android's `RulesViewModel` keeps a typealias to `RuleRowModel`.
- Accounts (Android and iOS): `display/AccountsRows` (`accountsRows` → bank cards and balance rows in groups,
  `accountSettingsModel` → one account's sheet, `plan529Section` → its 529 Projection, `Hideable<T>` + `AccountsPeek` for
  Hide balances). `Plan529Chart.valueCents` is `values` for Swift, where a list of `Money` is opaque.
- Family (Android and iOS): `display/FamilyRows` (`familyRows(family, now, timeZone)` → people and invites).
- `BudgetLine.display(): BudgetLineDisplay(spentText "$389.40", ofText "of $350", statusText "Over by $39.40" |
  "$157.82 left" | "No budget", status: BudgetStatus /*Under, Over, NoBudget*/, progress: Float 0..1 (capped),
  percent: Int (uncapped, 111), accessibilityText "Dining out, $389.40 of $350, over by $39.40, 111% of budget")`.
  Remaining includes rollover carry-in.
- `BudgetMonth.summary(today)` → `BudgetMonthSummary(spentText "$2,184.37", ofText "of $2,800 · 78%", leftText "$615.63 left",
  over, progress, percent, totalSpentText, totalCaption, daysLeftText "2 days left", rolloverText "3 of 7 roll over.")`; `BudgetMonth.topCategories(n = 4)` (budgeted, by spent desc).
- `Formatters`: `dayHeader(date, today)` → `"Today · Sat, Nov 28"`, `"Yesterday · Fri, Nov 27"`, `"Tue, Nov 24"`;
  `ago(instant, now)` → `"just now"`, `"2 min ago"`, `"3 hours ago"`, `"yesterday"`;
  `monthTitle(ym)` → `"November 2026"`, `monthShort(ym)` → `"Nov 2026"`; `daysLeft(ym, today)`, `daysLeftText` → `"2 days left"`.
- `groupByDay(transactions, today): List<DayGroup(date, header, items)>`.
- `connectionSubtitle(c, now)` → `"Connected · synced 2 min ago"` / `"Needs re-auth"`;
  `deviceSubtitle(d, now)` → `"This device · active now"`, `"iOS · active 3 hours ago"`.
- Signed-in devices (`DeviceList.kt`): `deviceList(devices, now, today, zone): DeviceListDisplay(current, entries,
  total)`. The current device is pinned (`current`, never grouped); other devices idle
  `IDLE_DAYS`+ are dropped (counts use the filtered list); `entries` newest first: 2+ devices on a known platform →
  `DeviceEntry.Group(platform, title "Web", subtitle "4 browsers · active now", rows, signOutAll: BulkSignOut)`, else
  `DeviceEntry.Single(row)` (a lone known device keeps "iOS · active 3 hours ago"; unknown platforms always single,
  "Active 3 days ago"). `DeviceRowDisplay(id, name, subtitle, signOutLabel)`: in groups and for unknown platforms the
  label carries the activity ("Sign out Chrome on Mac, active 12 days ago"). `BulkSignOut(platform, count, rowLabel,
  confirmTitle)`: "Sign out all 4 browsers" / "Sign out 4 browsers?", "Sign out all 2 Android devices". No
  account-wide "Sign out all other devices" row (removed 2026-12-06; the API's null platform still works).
  Activity words: current → "active now"; others under `ACTIVE_NOW` → "active now"; group subtitles by calendar day in
  `zone` ("last active today / yesterday / 12 days ago"); rows use `Formatters.ago`. `bulkSignOutDone(signedOut,
  platform)` → snackbar from the **server's** count: "2 browsers signed out.", "7 devices signed out.", 0 → "Those
  devices were already signed out." Exported to `web/test/golden/devices.json` (policy numbers in `display.json`).
- `splitBalance(total, lines)` → `SplitBalance(allocated, remaining, fullyAllocated, text "Fully allocated" | "$0.99 left to assign" | "$1.00 over")`.
- Goals: `goal.scheduleText(today?)` → `"$200 on the 1st"`, `"$200 on the last day"`, `"$100 every paycheck"`, `"$100 every other
  paycheck"`, `"$100 every 3 paychecks"` (with `today`, the contribution after increases already due); `goal.nextContribution(today, accounts)`
  → `.text` `"Next: $210 on Mar 1"` / `.inlineText` `"next $210 on Mar 1"`; paychecks `"Next: $100 around Dec 11"` (expected from the
  payer's cadence) or, without one, `"Next: $100 on the next paycheck"` / `"Next: $100 in 2 paychecks"` (null once reached/completed or paused);
  `goal.increaseText(today)` → `"Increases 5% every 3 months · next on Mar 1"` (`IncreasePlan.text()` without the date; `percentText(250)` →
  `"2.5%"`); `candidate.subtitle()` → `"Every 2 weeks · last $2,150 on Nov 28"` / `"2 deposits · last $40 on Nov 3"` (`cadenceText(days)`); dates 300+ days out show
  the year (`aheadDateText`: "next on Nov 28, 2027", "Next: $200 around Nov 26, 2027");
  `goal.projectionText(today)` → `"Reaches $1,200 by Nov 2027"`; `goal.display(today, accountUsable)` → `GoalDisplay(savedText
  "$1,700", ofText "of $5,000", statusText (schedule | "Paused: pick an account" | "Goal reached" | "Completed"), progressLine
  "$3,300 to go · next $200 on Dec 1", progress, percent, reached, paused, accessibilityText, barLabel, barState, increaseText)`;
  `entry.display(today)` → `EntryDisplay(title "Monthly" | "Paycheck" | "Added" | "Taken out" | "Paid", amountText "+$500.00", dateText "Aug 14", note)`.
  Paid from savings: `paidFromGoal.text` → `"Paid from Couch"` (list chip, detail row), `.amountText` → `"$212.63"`,
  `.accessibilityText` → `"Paid from Couch, $212.63 from savings, left out of budgets"`; `goal.pickerSubtitle(purchase)` →
  `"$1,700 saved"` or, short of the purchase, `"$100 saved · covers $100 of $212.63"`; `payment.moneyLeftDisplay()` →
  `MoneyLeftDisplay(title "$150 left in Couch", keepText "Keep $150 in Couch", takeOutText "Take $150 out", stillInText
  "$150 still in Couch")` (amounts keep cents when not whole).
- Count-ups (`CountUp.kt`): `target.countUpFrom(from, fraction)` → the amount shown part-way through an animated total
  (Free to spend, goal totals); whole-dollar targets step in whole dollars, fraction 1 is exactly the target.
  `savingTotalText(saved, goal)` → `"$1,240 saved of $8,000"` (what `GoalsSummary.totalText()` returns).
- Goal editor and sheet (`GoalFormDisplay.kt`; error words stay per platform): `Money.plainShort()` ("1700", "1700.50"),
  `IncreasePlan.valueText()` (250 bp → "2.5"), `positiveAmountText("50")` → "$50"; `GoalInput.day` / `paycheckEvery` /
  `increaseValue` (a percent reads like money) / `increaseMonths` / `amountProblem` (`Missing`, `TooLarge`) / `nameProblem`
  (`Blank`, `TooLong`); `goalAccountOptions(connections)` / `editorAccountOptions(connections, currentId)` (a hidden current
  account first, `unavailable`); `goal.accountName(accounts)`, `goal.canTakeOut`, `goal.freesText`;
  `GoalHistoryWindow.of(loaded, showingAll, serverHasMore)` (5 lines, "Show all (N)", "Show all" while pages are left).
  The whole form check: `GoalFormInput` (the editor's typed text; `GoalFormInput.from(goal)`) → `input.check(accountRequired)`
  = `GoalFormCheck(problems: Map<GoalFormField, GoalFormProblem>, draft: GoalDraft?)`, a draft only when there are no
  problems. Android's `GoalForm.validate()` maps the problems to its strings; the web's port is golden-tested
  (`GoalsGolden.kt`, which also covers the create body, `changesFrom`, the panel strings for Couch and Summer trip,
  history lines, paycheck subtitles, the pay picker and "left in" texts).
- Rule editor (`RuleFormDisplay.kt`; error words stay per platform): `RuleDraft.problems(): List<RuleProblem>` — `Value`
  (blank) or `Amount` (an amount rule's value isn't a dollar amount ≥ 0), then `Then` (no category and no label). Empty means
  Save (and the keyboard's Done) can go; the value is trimmed. `RuleDraft.saveValue()`: the value to send (trimmed, an
  amount as "50.00"; null while `problems()` isn't empty). `RuleField.operators()`: each field's operators in picker order.
  `RuleDraft.normalized(previousField)`: after an edit, the operator stays valid for the field (else its first) and a new
  field clears the value. All exported to `web/test/golden/rules.json` (`RulesGolden.kt`).
- Set aside / Free to spend (`SetAsideDisplay.kt`): `account.spendable` (depository: `available ?: balance`; null for
  cards/loans), `account.goalsIn(goals)`, `account.setAsideIn(goals?)` (live from goals, else `account.setAside`),
  `account.freeToSpend(setAside)`, `Money.formatSigned()` ("−$120.00", true minus). `account.setAsideBreakdown(goals?)` →
  `SetAsideBreakdown(lines, freeLabel "Free to spend", freeText, free?, over, overText "$120.00 more set aside than in the
  account", accessibilityText)`. The lines start from the row's headline (Balance) and add up to Free to spend: "Balance
  $7,184.07", "Pending ($50.00)" when available is lower (a neutral `Adjustment` "Bank adjustment +$20.00" when it's
  higher; "Available (balance not reported)" first when only available is reported), each goal "Couch ($1,700.00)" (or one "Set aside" line with the
  server's total while goals aren't loaded), and Free to spend "Not reported yet" without a balance. Null only when nothing is
  set aside. `account.balanceDisplay(setAside)` adds `setAsideText` "$1,700.00 set aside" and swaps the detail for "$434.07
  free to spend" (`freeOver` below $0).
- Edit budgets: `typedBudgetTotals(rows: List<TypedBudget(amountText, rollover)>)` → `TypedBudgetTotals(total, totalText
  "$2,800.00", budgetedCount, rolloverCount)` (blank, invalid or negative amounts count as no budget).
  Accounts: `List<Connection>.shownAccountCount()` (shown accounts across every connection; the last one can't be turned off).
- `BudgetLine.overBudgetNote()` → `"Dining out is over by $39.40 this month"`; `uncategorizedCaption(1)` → `"Not in any budget · 1 transaction"`.
- Retirement (`RetirementDisplay`): `personCard(person, projection, today, zone)` (age, "Balance today", "Works to Sep 2035 ·
  waits 4 yrs · draws 40 yrs", timeline TalkBack, "At withdrawals, Sep 2039", Today / Added / Growth in compact money),
  `together(people, household)` (2 people only), `income(household, settings)` (the dock: both views before/after tax, the
  "28% tax" link), `overview(retirement, today)` ("Retirement savings today", "$12,751/mo after tax starting in 2041"; null with
  nobody), `chartReadout` / `chartScrubReadout` / `chartDescription` / `chartTable`, `chartValueAxis` (round gridlines:
  "$0", "$2M", "$0.5M", "$250K") / `chartYearTicks` (today's year, then every 20th; a wider gap at large text),
  `chartSeries` (stacked band tops, stop / withdrawal markers, drag readouts), `stopSummary`, `ageTodayText`, and the
  editors' sentences: `payText` ("$102,948 · 4%, employer 75% up to 4%"), `paySummary(form)` ("$7,206 a year goes in: …"),
  `withdrawalFixText` / `withdrawalFixButton` ("Start at 62"), `visitMessage` (the Undo snackbar: "Kelly stops working Jul 2038").
  `RetirementScreenDisplay`: `lanes(household)` (timeline phase shares on one scale), `returnsChanged(settings)`,
  `taxChoices(settings)` (presets 15–32% + "Other"), `withdrawalAgeStepper` / `yearsStepper` (enabled − / +),
  `latestStopMonth`, `stopShownYear`, `canWorkLonger`, `withdrawalStartsAtAge(birthMonth, withdrawalAge, projection)`
  (the "Jul 2041, at 60" vs "at the stop date" label). `RetirementDisplay.review(draft, settings, projection, monthly,
  today)` builds the wizard's review from a given projection (the web's comes from a preview); `review(draft, settings,
  today)` projects on the device and calls it. Exported to `web/test/golden/retirement.json` and
  `web/test/fixtures/retirement-previews.json` (`RetirementGolden.kt`).
- Hide balances (`HiddenAmounts.kt`; per-device pref, key `HiddenAmounts.PREF_KEY` "hide_balances", default off).
  `AmountVisibility { Shown, Hidden }`; every amount-bearing Account balance and Retirement display function takes
  a required `visibility: AmountVisibility` (no default, so a forgotten argument can't leak; callers pass `Shown` explicitly): `balanceDisplay`, `setAsideBreakdown`, `overSetAsideText`, and
  `RetirementDisplay.personCard` / `balanceDescription` / `balanceText` (person card and settings row "Balance today") /
  `parts` / `payText` / `together` / `income` / `overview` / `chartReadout` / `chartScrubReadout` / `chartDescription` /
  `chartSeries` / `chartValueAxis` / `chartTable` / `balanceSpoken` / `paySpoken` / `chartReadoutSpoken` / `chartScrubSpoken`. New ones must too, and join `HiddenAmountsTest`'s list. Hidden: every
  amount is `HiddenAmounts.TEXT` "$••••" (no sign, no cents, never sized to the amount; `PER_MONTH` "$••••/mo"), spoken
  `SPOKEN` "hidden" ("BCU Visa Signature ••4417, credit card, balance hidden, available hidden"); no spoken string has "•".
  Masked visible text has its spoken form built at the source (never by rewriting visible text): `balanceSpoken`,
  `paySpoken`, `chartReadoutSpoken`, `chartScrubSpoken` / `RetirementChartSeries.scrubSpoken`, `RetirementTable.spokenRows`,
  `RetirementPersonCard.atWithdrawalSpoken`, `RetirementPartDisplay.spoken`, `RetirementTogether.*Spoken`,
  `RetirementIncome.amountsDescription`.
  Words, bars and warnings stay: "Over limit by $••••", "More set aside than in the account" (`overLimit` / `freeOver` /
  `over` unchanged); `chartValueAxis` keeps the same ticks with "" labels; table years, ages and dates stay; parts keep
  `amount` (bar widths) with masked `text`; `SetAsideBreakdown.free` is null; `income.liveDescription` is "" (skip the live
  region). Masked: account balances and everything from them, and all Retirement amounts; not spending, budgets, bills,
  transactions or goals' saved amounts. Editors (Balance and Pay sheets, credit limit field, the Add person wizard and
  `review`) always show real values. **A null pref (not read yet) means hidden**: `HiddenAmounts.visibility(pref, peeking)`
  is Shown only for `false`, or `true` while that group peeks; map masked models only, never real strings first. Peek:
  one Eye per group; shows for `PEEK_MILLIS` (5 000 ms, scaled by the platform's accessibility timeout); one group at a
  time (`togglePeek(peeking, group)`: same group masks it); everything masks again on background / leaving the screen /
  rotation and on any pref change; peek state is never persisted.
  - Web: `web/src/display/hiddenAmounts.ts` is the port (`amountVisibility`, `togglePeek`, `HIDDEN_AMOUNTS`); the pref is
    localStorage `hide_balances` (`web/src/shell/hideBalances.ts`, synced across tabs by the `storage` event). The static
    HTML and first paint are masked (null = hidden until hydration reads it). `PEEK_MILLIS` isn't stretched by an
    accessibility timeout on web (there is none); a hidden tab (`visibilitychange`) masks. The web goldens pin the hidden
    output (`hidden` / `overviewHidden` / `hiddenAmounts` / `hiddenVisibility` in `web/test/golden/`).
- Retirement input (`model/RetirementInput.kt`, shared by person settings and the Add person wizard, same limits as
  `RetirementMath.problem`): `parseAmount` / `parsePercent` ("2.5" → 250 bp), `amountText` / `percentText`, `birthRange`
  (18 to 100 today, not after the stop month), `stopRange` (this month to when withdrawals start), `withdrawalFixAge`,
  and `RetirementPayForm` (typed pay fields → `validate()` with an error sentence per field, `values()` → `RetirementPay`; `withSalary` … `withPension` type into one field and clear its error).
- Retirement sheets (`display/RetirementSheets.kt`): `retirementSheetUi(...)` → what each open sheet draws, person settings
  included; draft edits `withName` / `withBirth` / `withStop` / `withWithdrawalAge` / `withYears`. Add person
  (`display/RetirementWizardDisplay.kt`): `retirementWizardView(answers, settings, today)` → the step's title, content and button;
  `retirementWizardView(answers, settings, today, retirement, canLink, now, zone)` also offers the plan's accounts on the
  balance step to the owner (`Balance.accountsFirst`, `body`, `sections`, `total` once any is ticked) and words the review's
  balance "$1,007,700.58 · synced from 2 accounts". `RetirementWizardAction.ToggleAccount(accountId)` ticks one
  (`answers.accountIds`); while any is ticked the balance is `RetirementWizard.tickedTotal(answers, accounts)` (clamped sum),
  worked out from the plan's `eligibleAccounts` each time the view or the draft is built (never stored, so a sync
  mid-wizard can't stale it): `draft(a, today, accounts)` / `readyToSave(a, today, accounts)`.
- Retirement balances from Plaid (`display/RetirementBalanceDisplay.kt`): `sheet(retirement, personId, canEdit, ownerName,
  now, zone)` → the Balance sheet per state (title, subtitle "Updated Nov 3, 2026" / "Synced 3 hours ago" / "Balance as of
  Dec 16" / "Last synced Dec 9", `order` FieldFirst or AccountsFirst (released people), `focusField` (keyboard up only for
  typed people who've typed before), release `note`, `paused` block (re-auth: status line, body, "Fix {Bank}" for the owner,
  "Ask {Owner} to fix it in Accounts." for members; else one InfoNote sentence), field label and helper, Linked `total`,
  account `sections` (rows with title "{label} ••{mask}", subtitle "{Bank} · synced 3 hours ago" / "· balance as of Dec 16" /
  "· counted for Kelly" / "· needs re-auth" / "· hidden in Accounts", amount as reported (a real minus), TalkBack, "Move to
  {Name}" action), helper, Save; a released person's field reads "Or type it in"). Editors show real amounts. Also `caption`
  (person card; `isReauth` → ConnectionStatusText), `settingsSuffix` / `settingsWithSuffix(settingsUi, person, now, zone)`
  (person settings' Balance today row: "$1,007,700.58 · synced 3 hours ago", the amount masked like the card),
  `wizardTotal`, `cardDescription` (TalkBack, masked like the other Retirement amounts), `snackbar(after, personId,
  accountId, change)`, `linkOutcome(after, personId, accountId, linked, change)` → `RetirementLinkOutcome(text, undo:
  RetirementUndo?)` (the snackbar and its Undo for a tick, untick or Accounts' pick: a move undoes to `movedFrom`, an untick
  that typed the person in again relinks it; Undo is `link(undo.personId, undo.accountId)`, skipped if that person is
  gone), `releasedNote`, `wizardReview` / `wizardSections` / `tickedTotal` (clamped like the server),
  `countsToward(retirement, accountId, canEdit)` (Accounts' "Counts toward retirement" row and picker: plain names + "Not
  counted"). Dates: `relative` / `syncedText` ("Balance as of" only when the date is Plaid's; never colored).
- Upcoming (`UpcomingDisplay`; web port `upcomingWords.ts` against `web/test/golden/upcoming.json` +
  `web/test/fixtures/upcoming.json`; the views below have their own web port, `upcomingViews.ts`, see § Upcoming): **words only**, see § Upcoming below for what the server decides. `dateText(item, today,
  fresh)`, `cadenceText` ("Every 2 weeks", "Every 28 days"; null without a cadence), `amountText` ("$15.49" / "about $84"),
  `subtitle(item, today, fresh, onCard)` (late: "Late · expected Dec 3" on the card, "Expected Dec 3 · Monthly" on the screen;
  unknown: "Last charged Feb 9 · labeled Recurring"), `accessibilityText` (dates spelled out, "about 84 dollars"),
  `totalText(list, fresh)` / `sectionTitle(section, list, fresh)` (no total when stale or zero), `cardEmptyText`, `sections`,
  `sheetModel` (next charge, usually, how often, the range note "over the last N charges" from the server's `recentCount`, the late / unknown / pending notes, one spoken summary),
  `dismissedMessage` / `restoredMessage` and the copy constants (`TITLE`, `SEE_ALL`, `NOT_RECURRING`, `INFO_NOTE`, …).
  Date words on a fresh list: single = "Today" / "Tomorrow" / weekday within 6 days ("Mon, Dec 14") / "Dec 14"; range =
  "Dec 16–19", "Dec 30–Jan 2", "Tomorrow–Dec 19" when it starts tomorrow; around = "Around Dec 22"; by (today is inside the
  range) = "By Dec 19", "By tomorrow", "Today" when it ends today. A date 183+ days away in another year adds the year
  ("Mar 2, 2028"). `fresh = false` (stale): no relative words ("Fri, Dec 11", "By Dec 19"), no totals.
- Family (`FamilyDisplay.kt`): `InviteCodes.normalize(raw)` (any case, dashes/spaces dropped; null unless 8 characters from
  `ALPHABET`, which has no 0/O/1/I/L: the server's rule), `format(code)` → `"K7MP-2QXR"`, `typed(raw)` (the code field as you
  type: `"abcde"` → `"ABCD-E"`, other characters dropped, 8 max), `fromPayload(scanned)` (a QR/link `…/join?code=K7MP2QXR`, any
  host, or a bare code → the code; null otherwise), `joinUrl(code)`. `FamilyDisplay.expiryText(expiresAt, now)` → `"Expires in
  6 days"`, `"Expires in 1 day"`, `"Expires in 5 hours"`, `"Expires in 12 min"`, `"Expired"` (rounded down).
- 529 projection (`model/Plan529.kt`, `display/Plan529Display.kt`; design/529-projection/projection.md §7.1). `Plan529`
  (growthBp, monthlyContributionCents, drawStartMonth, drawYears) is independent of the wire DTO. `Plan529Math.project(plan,
  balance, today)` (null balance → null; negative → $0) simulates month by month from today's month (from `AppClock`):
  **draw first** (start of month), then growth at `(1 + g)^(1/12)` (effective annual rate exactly g), then the contribution
  (only before the draw start month). Draws are annuity-due, even, half-up cents; **the last draw takes the whole remaining
  balance (half-up) and the balance is then exactly $0**. Points: today, then each month to the last draw month, a draw
  month twice (before and after its draw). Phases Growing / Drawing (next draw counts this month's if it's a draw month) /
  Ended. Only + − × ÷ (Newton for the 12th root), so JS and the JVM agree bit for bit. The backend validates with the
  raw overload `problem(growthBp, monthlyContributionCents, drawStartMonth: String, drawYears, today, slackMonths)` (the
  stable entry point; it passes `SERVER_SLACK_MONTHS` = 1); `problem(plan, today)` delegates to it, so apps and server agree; `drawStartRange(today)` = 120 months back to 480 ahead;
  `exampleDrawStart(today)` = August of today's year + 10. `Plan529Input.parseContribution` (blank = $0, max $100,000).
  `Plan529Display.view(plan?, balance?, today, visibility)` (null plan = the example) → Ended / NoBalance / Projection with
  readout, chart (ticks, markers, scrub readouts, description), summary, table; `inputs`, `memberValues`. Web port
  `web/src/display/plan529.ts`, golden `web/test/golden/plan529.json` (`Plan529Golden.kt`).
  **Wire:** `AccountDto.plan529: Plan529Dto?` (`growthBp`, `monthlyContributionCents`, `drawStartMonth` "YYYY-MM",
  `drawYears`; null = not set up) on every account in `GET /v1/connections`, Overview's connections and the PATCH answer,
  so family members read the owner's plans there; `AccountDto.toDomain()` → `Account.plan529` (a malformed month maps to
  null). `PATCH /v1/accounts/{id}`: `plan529` (always the full object) sets it, omitted = unchanged, `clearPlan529: true`
  clears (both = 400 `invalid`, field `plan529`). Owner-only (members get 403 `owner_only` for every field), 404 for
  other people's accounts, 400 `not_529` ("Only 529 plans have a projection.") unless `Account.group` is 529 plans,
  400 `invalid` with `field` and the `Plan529Math.problem` message otherwise (server today = the user's stored zone, ±1
  month slack). Stored in `account_529_plans` (V18; deleted with the account). Goldens `account-529.json`,
  `account-update-plan529.json`.
  **Apps:** `ConnectionsRepository.setPlan529` (below). Fakes: `FakeQualitySpendData(include529Example = true)` adds
  "Kids 529 ••5521" (plan saved: $32,410, Aug 2031, 4 years, 6%, $250/mo) and "Sam 529 ••7710" (none).
- Adopted by web only so far (Android hasn't adopted these yet; iOS should use them):
  `RetirementDisplay.payMatchApplies(contributionText)` (the employer match fields are off while "Puts in" is 0%; blank
  is 0; an invalid percent leaves them on; golden `retirement.json` › `matchApplies`), and
  `OverviewDisplay.syncOutcome(added, syncedNames, failedNames, firstReadMessage, reauthNames)` (Sync now's toast across
  banks: "Synced 3 new from BCU, but Checking failed: …", "Nothing new from BCU, but …", "BCU needs reconnecting" /
  "2 banks need reconnecting" when every bank needs re-auth; golden `overview.json` › `words.syncOutcomes`). The caller
  aggregates per bank (sync every bank not already `needs_reauth`; a `needs_reauth` answer counts as re-auth, not failure).

- App lock (design/app-lock/mobile.md §3–4; Android and iOS, no web version): `display/AppLock`, an immutable state machine
  like `DevOptionsUnlock`. Keep one value for the whole process, starting from `AppLock.Start` (Swift has no default
  arguments). `view` (`Waiting` plain ground / `SignedOut` / `Open` / `Covered` / `Locked`) is the only thing that decides
  what shows; hold notification taps, join links and Link tokens until it is `Open`.
  - The signed-in shell isn't built until the first `Open`; after that it stays, hidden, while locked. On `SignedOut` with
    `on == true`, keep the old screens hidden until Sign in has replaced them. Android does this; iOS must too.
  - Client event order (§3.2). Times come from a clock that ignores date changes and counts during sleep (Android
    `SystemClock.elapsedRealtime()`, iOS `ContinuousClock`; not `TimeSource.Monotonic`):

    | Call | Android | iOS |
    |---|---|---|
    | `loaded(on)` | each distinct non-null `AppLockStore.appLock` (`distinctUntilChanged`) | same |
    | `auth(signedIn, hasScreenLock, method)` | auth known, then each change. Never report "signed out" while the session is still being restored: the next "signed in" would count as a sign-in | same |
    | `returned(now)` | first of our activities started | `willEnterForeground` |
    | `active()` | `MainActivity` resumed | `didActivate` |
    | `inactive()` | `MainActivity` paused | `willDeactivate` |
    | `left(now)` | last of our activities stopped, not a rotation | `didEnterBackground` |
    | `closed()` | `MainActivity` destroyed while finishing | n/a |

    A trip away is `inactive`, `left`, `returned`, `active`. `returned` without a `left` (cold start) does nothing, and
    `active` / `inactive` do nothing between `left` and `returned`. 60 s away or a negative time locks.
  - Make every call on the main thread; iOS's `LAContext` reply arrives on another one, so hop first.
  - After every call: if `shouldAsk`, call `ask(AppLockAsk.Unlock)`, then open the prompt with the new `askId`. The Unlock
    button and the switch (`TurnOn` / `TurnOff`) call `ask` themselves, and a new ask replaces the old one.
    With no screen lock, a switch tap still calls `ask`, then `answered(askId, NoScreenLock)` without opening a prompt.
  - Hand the prompt's end to `answered(askId, answer)` with the number it was opened with. An answer to an old ask, or to
    one already answered, does nothing. Report it after `returned` when closing the prompt also brings the app back: a
    `Verified` sent while away is still timed from `left`.
    `askId` restarts at 0 in a new process: drop a result restored after process death, never match it by number.
  - The credential-screen loop: the prompt can itself leave the app, so ask, `left`, Cancelled, `returned`, `active` would
    ask again on every cancel. The model stops it: after Cancelled, LockedOut, Failed or NoScreenLock while away, that one
    `returned` doesn't ask by itself; the next trip does. Interrupted still asks again.
  - After `active()`, if `staleAskId` is set, wait `LATE_ANSWER_MILLIS` (500 ms), then `noAnswer(thatId)`. Never time any other ask.
    `noAnswer` does nothing unless active: cancel the timer on `inactive()` and start it again on the next `active()`.
  - `loaded`, `auth` and `answered` return `AppLockStep(next, save, snackbar, needsScreenLock)`: keep `next`, write `save` to the
    store if not null, show `snackbar` if not null, and show the "Set a screen lock first" dialog if `needsScreenLock`.
    The switch shows `on`, so it moves only after `Verified`.
  - iOS covers the window when `view` is `Covered` or `Locked`, or `coversWhenInactive`. That stays false
    for our own Turn on / Turn off prompt until `active()` or `left()`, whichever side of `didActivate` the answer lands
    on. `PushCenter`'s notification permission request also skips the inactive cover (the app's own check), never `Covered`.
  - `note == NoScreenLock` replaces Unlock with Open Settings and Sign out (iOS: Sign out only).
  - Words: `AppLockText`, by `AppLockMethod` (`Android`, `FaceId`, `TouchId`, `Passcode`) where the platforms differ;
    `note(lock.note, method)` is the lock screen's note.

### Walkthroughs (Bills' "How to use Bills", Getting started; design/onboarding/plan.md §1.1–1.4, §7.1)

- Guide ids: `Me.GUIDE_BILLS` ("bills"), `Me.GUIDE_WELCOME` ("welcome", Android and iOS), `Me.GUIDE_WELCOME_WEB`
  ("welcome_web", the web). A phone's `welcome` covers the web; the web's `welcome_web` never covers the phones.
- `SessionRepository.markGuideSeen(guide)` at the guide's write point, in this order: the guide goes into this person's
  `PendingGuidesStore` set, `Me.seenGuides` has it at once, then `PUT /v1/me/guides/{guide}`. Show no error. Replays
  (Accounts › Getting started, Developer options) never call it. Each `refreshMe()` that succeeds puts this person's
  pending guides into `Me.seenGuides` and sends them again. What each answer means:

  | Answer | Action |
  |---|---|
  | 2xx | saved: clear the pending entry; Ok |
  | 400 (older server: unknown guide) | treat as seen: clear pending, keep it in `Me.seenGuides`, never retry; Ok |
  | 401 | keep pending; sent again after this person's next sign-in (`refreshMe`) |
  | offline, timeout, 5xx | keep pending; sent again on the next `refreshMe` (app start / `me` load) |
  | `seenGuides` null in `GET /v1/me` | older server: show no walkthrough; pending entries stay and retry |
  | unknown strings in `seenGuides` | newer server: ignored |

- Display (`WelcomeGuide.kt`): `WelcomePlatform` (`Phone` 5 pages / `Web` 4; `.guide`, `.lastPage`),
  `welcomePages(canManageBanks, canJoinFamily, ownerName, platform)` (from `FamilyCapabilities`, never the role),
  `welcomeDue(me, platform, pendingSeen, shellBusy)`, `welcomeSkip(page, permission, platform)` ("Skip to alerts" jumps
  to the last page; plain "Skip" closes when Granted and on the web; null on the last page: × "Close"),
  `welcomeFinish(permission, platform)` (note, primary + `WelcomeFinishAction`, secondary "Not now"),
  `WelcomeSeen.writesOnPage` / `writesOnLeave` (the write point: the last page opening or the first way out; never on a
  replay), `WelcomeText` (every word; Android's strings.xml is tested against it), `WelcomeGuideExample` (made-up
  pictures). `ShellSheetOrder` (`ShellSheet` NotificationRoute > Reauth > JoinFamily > Welcome > BillsGuide;
  `blocks(sheet, busy, thisRun)` is `welcomeDue`'s `shellBusy`; a run started from a notification tap or a re-auth
  skips the welcome until the next plain start; `next(open, waiting, thisRun)`). `DevOptionsUnlock` (immutable;
  `tap(atMillis, alreadyOn)` → `DevOptionsTap(next, snackbar, turnOn)`: 7 taps each within 2 s, countdown from tap 4;
  `visible(debugBuild, optedIn)`, `showsSwitch(debugBuild)`) and `DevOptionsText`. Golden `web/test/golden/welcome.json`.
- Fakes: `FakeBackend.setSeenGuides(emptyList())` makes them due; `FakeBackend.guidePuts` lists every PUT (a replay must
  add none); `FakeBackend.pendingGuides` is the device's pending set; `failNext` fails one PUT (kept pending).

## Notifications (push; design/push-notifications, builds N1a–N3: data, API, copy, payload, token registration, routes)

- `QualitySpendApi`: `registerPushToken(token)` / `clearPushToken()` (the **current** device only; 409
  `push_token_conflict` means retry later; 400 `push_unsupported` from the web), `notificationSettings()`,
  `updateNotificationSettings(NotificationSettingsUpdate)` (scalar fields only, null = unchanged, `clearWarnPercent`
  turns the warning off; a member sending `reauthEnabled` gets `AppError.OwnerOnly`), `setCategoryAlertsOff(categoryId,
  off)`, `setSeriesMuted(seriesId, muted)` and `setCategoryMuted(categoryId, month, muted)`. All per-item calls are
  idempotent 204s; one key per call, never a whole list.
- `NotificationSettingsDto`: every scalar setting (times are `"HH:mm"`, 30-minute steps), `reauthEnabled` (null for a
  member, always), `offCategoryIds`, `mutesMonth` (the server's idea of the caller's month: label mutes with it and send
  it to unmute; never the device's month), `mutedCategoryIds` (that month only) and `mutedSeries` (`MutedSeriesDto(id,
  merchant)`; the id round-trips to the muted-series calls). Golden files `notification-settings*.json`,
  `push-token-request.json`.
- `model/NotificationSettingsRules`: the defaults and allowed values both apps' pickers read and the server validates
  with (`warnRange` 50–95 step 5, `WARN_PRESELECTED` 80, `daysBeforeRange` 0–7, `upcomingMinChoices` with default 2500,
  `halfHourTimes`, `check(update)` → the first bad `(field, message)`, `quietHoursProblem(start, end)`).
- Errors a client will meet: `month_closed` (400, the mute's month is older than last month: treat it as "already
  ended", not as a failure), `not_found` (404, the category or series is gone or not the family's: drop that row),
  `owner_only` (403). These map to `AppError.Server(code)`, `NotFound` and `OwnerOnly`.
- `display/NotificationCopy` (N1b): every notification string (events.md §2, §4.4; delivery.md §5), built on the server
  from current data and used by the apps for local notifications and registration: `overBudget`, `budgetWarn`,
  `budgetMany`, `reauth` (+ `endingIn`), `upcoming(entries, today)` (absolute dates, full weekdays, "to" not "–"; ≤ 6
  `lines`), `reviewDigest`; each returns `NotificationText(title, body, publicTitle, publicBody, lines, action)`. Action
  labels: `muteAction(name)` (short label past 14 characters), `muteActionIos(many)`, `MUTE_ALL`, `FIX_CONNECTION`,
  `UNDO`; the mute flow's `muteDone`, `muteAllDone`, `muteFailed`, `muteAllFailed`, `muting`, `mutingAll`, `unmuting`,
  `UNDO_FAILED`; Android `channelNames` and iOS `iosCategories` (placeholder, summary format). Spending amounts only:
  nothing takes a balance.
- `model/PushPayload` (N1b): the push data map, `build()` on the server and `PushPayload.parse(map)` in the apps (null for
  an unknown `v` or `type`, an unknown channel or a missing key). `KEYS` is the allowlist (events.md §7), `CHANNELS` the
  Android channel ids; `PushType` carries each type's iOS category, thread id and passive level; `PushActionKind` is
  `mute` / `mute_all` / `fix`. `nid` is the notification id (the same on every device and resend); `to` is the recipient
  device row id (the apps' recipient guard). Worst case stays under `MAX_BYTES` (2 KB).
- **Which parse each app uses** (N3a): Android gets every key as FCM `data` and parses with `PushPayload.parse(map)`.
  iOS gets an `aps.alert` (title, body) plus only `PushPayload.ROUTING_KEYS` (v, type, nid, to, categoryId(s),
  categoryName, month, itemId, seriesId, transactionId) beside it, built by `payload.routing()`, and parses those with
  `PushPayload.parseRouting(userInfo)` → `PushRoute` (null for an unknown version or type, or no `nid` / `to`; extra keys
  such as `gcm.message_id` are ignored). Its text comes from `aps.alert`, never from the routing map.
- `repo/PushTokenRegistrar` (N2; `PushTokenRegistrarImpl(api, store, clock)`): the **register-on-start rule** both apps
  follow. After sign-in and on every app start while signed in, the app reads its push token and calls
  `sync(token, Me.deviceId)`: it posts `POST /v1/devices/push-token` only when nothing is stored, the token or the device
  row changed, or the stored registration is `MAX_AGE` (7 days) old (`needsRegistration`), and stores the registration
  only after the server accepted it (a failure stores nothing, so the next start retries). Registration doesn't depend
  on the notification permission. `tokenRefreshed(token)` (the platform's new-token callback) registers only when this
  install is registered, for the stored device row. `unregister()` sends `DELETE /v1/devices/push-token` when registered
  ("Sign out of this device", best effort; revoking the device clears it on the server anyway). `signedOut()` runs
  first at every local sign-out: it clears the store, and an answer still in flight is dropped (`Superseded`).
- `model/NotificationRoute` (N3, Android display): where a tap opens the app. `NotificationRoute.tap(PushRoute)`:
  E1 single → `CategoryMonth(categoryId, month)` (over Budgets › Spending; missing ids → `Budgets(month)`), E1 combined →
  `Budgets(month)`, E2 → `Accounts()` (the body never launches Link), E3 one → `Upcoming(seriesId)`, several →
  `Upcoming()`, E4 → `Review(transactionId)`. `fix(route)` → `Accounts(fixConnectionId = itemId)` (re-auth's Fix
  connection only); `muteFailed(ids, month)` → the category's month, or Budgets for Mute all. `encode()` / `decode(map)`
  carry it through intent extras or a local notification's `userInfo`. `PushPayload.route()` is the Android payload's
  `PushRoute` (equal to `parseRouting(build())`).
- `display/PushNotifications` (N3): `PostedNotification` (tag = `nid`, channel, title, body, public version, lines,
  `whenMs`, silent, autoCancel, timeout, `tap: NotificationRoute`, one `NotificationAction`: `Open` (Fix connection),
  `Mute` or `Undo` with a `MuteRequest(nid, categoryIds, month, categoryName)`). `fromPayload(payload)` is the Android
  payload → notification mapping; `muting` / `unmuting` / `muteDone` (Undo, 10 s timeout) / `muteFailed` / `undoFailed`
  are the mute flow's states on the same tag; `accept(payload, registeredDeviceId)` is the recipient guard.
  `muteRequest(route)` (iOS, N4): the `MuteRequest` a remote alert's Mute / Mute all acts on, from its routing keys
  (budget alerts with ids and month; otherwise null), since iOS's action comes from the category, not the payload.
- `repo/NotificationOpening` (N3): `MuteRunner(setMuted, signedIn, now).run(req, undo, tappedAt)` → `MuteStep.Show` /
  `Remove` / `Retry` (each category in turn; idempotent, so a retry repeats them all). `NotificationOpening
  .fixConnection(itemId, connections, session)` → `FixConnectionOutcome.Launch(itemId)` / `AlreadyConnected(message)`
  ("BCU is connected again.") / `Ignore` (a member, or the item is gone); it waits up to `ME_WAIT_MS` for `me`.
  `NotificationOpening.series(upcomingRepo, id)` → `SeriesOpenOutcome.Open(id)` or `Gone(merchant)` (`.message`),
  refetching once when the cached list lacks the series. `NotificationOpening.account(accountId, connections)` (a
  balance alert) → `AccountOpenOutcome.Reveal(accountId, groupKey)` (scroll to the row, opening its group first if
  closed; owner and member alike, never a sheet) / `Gone(message)` (gone or hidden) / `Ignore` (accounts couldn't load).
  The apps' ViewModels read the route argument once and call these.
- `NotificationMutes`: the background mute/undo calls retry `retryable(error)` (offline, 5xx) for `RETRY_WINDOW_MS`
  (1 hour) after the tap, then show `AppError.message`; `alreadyEnded(error)` (`month_closed`) means nothing is left to do.
- `NotificationCopy` additions (N3): `unmutingAll(count)`, `channelDescriptions` (Android channel descriptions),
  `reconnected(institution)`, `seriesGone(merchant?)` ("Netflix isn't coming up anymore."; "That charge" when the
  series isn't in the list at all).
- `repo/NotificationSettingsRepository` (P3; settings-sheet.md, settings.md §3.1): `settings: StateFlow<Loadable<NotificationSettings>>`
  (`NotificationSettings` = `NotificationSettingsDto`), `refresh()`, `refreshIfStale()` (null = no request; stale when
  nothing is cached, after `STALE_AFTER` 5 min, or once the device's date changed), `setEnabled(NotificationSwitch, on)`
  and `setQuietTime(QuietEdge, "HH:mm")`. Each is one field's PATCH, optimistic, with the **per-key ordering rule**
  (`LatestWinsSaves`): one request in flight per key and at most one pending (a newer tap replaces it); a failure rolls
  back to the last confirmed value only when nothing newer is pending, and only then returns Err (show `.message`). A
  refresh keeps the on-screen value of a key with a save pending. A member's `Reauth` fails locally, and a 403
  `owner_only` rolls back, returns `OwnerOnly("Only the family owner gets bank alerts.")` and refetches. Quiet start =
  end or a time off the half hour fails locally (`Validation`). Cleared at sign-out. Per-category and per-series calls
  (`setCategoryOff`, mutes) aren't in the repository yet: v1's sheet has no such controls.
- `model/NotificationSwitch` (`OverBudget`, `Reauth`, `CreditLimit`, `LowBalance`, `Upcoming`, `ReviewDigest`, `QuietHours`: `read` / `write` /
  `update(on)`, Android `channels`) and `QuietEdge` (`Start`, `End`, `other`). `NotificationSettingsRules.defaults(isOwner,
  mutesMonth)` for fakes and previews.
- `model/NotificationPermission` (settings.md §3.2): `NotificationPermission.from(PermissionInputs.Android(sdkInt,
  runtimeGranted, shouldShowRationale, requestedOnce, appNotificationsEnabled, blockedChannels) | PermissionInputs.Ios(
  status: IosAuthorization, alertsEnabled))` → `status` (`Granted`, `NotAsked`, `CanAskAgain`, `Blocked`, `Quiet`) and
  `blockedChannels` (`NotificationChannelId`; Android only, and only while the app itself is allowed). `canShow`,
  `shouldAskOnSwitchOn` (`NotAsked`: turning a switch on asks the OS). The apps collect the raw inputs on resume (Android
  also reads the rationale in the permission launcher's result). Ask the OS only on a tap, never at launch: from the
  notifications UI, or Getting started's last page (**Turn on notifications**; design/onboarding/plan.md §2.2.1 maps
  every state; below Android 13 there is no prompt: `Granted`, or `Blocked` when turned off in settings).
- `display/NotificationSettingsDisplay` (P3): every word of the Accounts row and sheet and what shows: `sheet(settings,
  permission, is24Hour)` → `NotificationsSheetView` (loading / error `readMessage` with `LOAD_ERROR_TITLE` / `staleError`
  / `content`: `banner` (`PermissionBanner` with `Request` or `OpenSettings`), `events` (`NotificationEventRow.Toggle`,
  or `ChannelOff` when every channel of the event is off in the phone's settings; a member gets no `Reauth` row), and
  `quietHours` (switch + `QuietTimeRow`s only while on)); `timeList(settings, edge, is24Hour)` (48 half-hour
  `PickerOption`s, the current one selected, the other edge's time `enabled = false` with "Quiet hours end then" /
  "Quiet hours start then", `selectedIndex` to scroll to); `timeLabel(time, is24Hour)`; `entryTrailing(settings,
  permission)` ("Off" when this phone can't show any: permission not granted, or every event off here or in the phone's
  settings; else null). `PickerOption.enabled` (default true) is new for the time list.

### Balance alerts (design/balance-alerts/plan.md, build P1: server, wire, shared)

- **E5 Near credit limit** (`credit_limit`) and **E6 Low balance** (`low_balance`): `PushType.CreditLimit` /
  `LowBalance` (iOS categories `CREDIT_LIMIT` / `LOW_BALANCE`, `.active`, no actions), Android channels `credit_limit`
  ("Near credit limit") and `low_balance` ("Low balance", `NotificationChannelId.CreditLimit` / `LowBalance`). The
  payload adds one key, `accountId` (in `KEYS` and `ROUTING_KEYS`; `PushRoute.accountId`). A tap opens
  `NotificationRoute.Accounts(accountId = …)`: Accounts scrolled to that account's row, focused, never a sheet (owner
  and member alike); a gone or hidden account shows `BalanceAlertDisplay.ACCOUNT_GONE`.
- **Amounts are per account (the household's), set by the owner** (design/balance-alerts/custom-amounts.md):
  `AccountDto` / `Account.creditAlertLeftCents` (cards and credit lines: alert when this much credit or less is left; a
  card gets 10% of its limit, rounded to $10, the first time it has a limit) and `lowBalanceCents` (checking, savings,
  money market, cash management; Off by default); null = Off. Each person only chooses whether they hear them:
  `NotificationSettingsDto.creditLimitEnabled` / `lowBalanceEnabled` (default true, members too;
  `NotificationSwitch.CreditLimit` / `LowBalance`, shown after Bank needs re-auth). `PATCH /v1/accounts/{id}` errors
  (400, each with `field`): `bad_request` (a value and its clear), `invalid` (outside $0.01–$1,000,000), `above_limit`
  (an amount not less than the card's limit after this PATCH), `no_limit` (an amount on a card with no limit),
  `not_credit`, `not_depository`; all map to `AppError.Validation` with the server's sentence (`BalanceAlertLevels.Errors`).
- `model/BalanceAlertLevels`: `MIN_CENTS`..`MAX_CENTS` (the V35 CHECKs; a backend test checks they agree),
  `LOW_DEFAULT_CENTS` ($500), `defaultLeftCents(limit)` (10% rounded to $10, at least $10, else 10% to the cent; null
  when nothing fits under the limit), `isPaused(amount, limit)` (amount ≥ limit: kept, never fires),
  `canHaveCreditAlert(type, effectiveLimit)`, `canHaveLowBalanceAlert(type, subtype)`, `REARM_MIN_CENTS`, `Errors`.
  `model/BalanceAlertInput.parse(text, limit)` → `Ok(cents)` / `Error(message)` (the field's validation, same
  sentences as the server) and `text(cents)` ("500", "300.50").
- `model/BalanceAlertMath`: integer-cents math the server decides episodes with and `Account.balanceDisplay` uses for
  "… available of …" (`creditLeftCents`: manual limit wins; BCU's `available = 0` with no limit is "not reported") and
  `spendable` (`spendableCents`: depository `available ?: current`). Near-limit past when `left ≤ amount`, re-armed at
  `min(amount + max(amount / 10, $25), limit)`, at the limit when `left ≤ 0`; low past when `spendable < level`,
  re-armed at `level + max(level / 10, $25)`. `credit(inputs)` / `low(inputs)` → `Reading(past, rearmed)` or null
  (can't be measured, Off, or paused).
- `display/BalanceAlertDisplay` (for the account sheet): `sheetItem(account, settings?)` →
  `BalanceAlertSheetItem.Control` (kind, title, description "When $500 or less of credit is left." / "When a sync brings
  it below $500." / the off subtitle / `paused(limit)`, `on`, `fieldLabel`, `fieldText`, `placeholder`, `paused`, and
  while on the `offNote` (only once settings loaded and the viewer's switch is off) and two `help` lines) or `Helper`
  ("Add a credit limit to get a near-limit alert.") or null. `prefillCents(account, kind, remembered)` is what turning
  the switch on saves (the amount last typed this session, else the default); `parse(account, kind, text)`;
  `SAVE_FAILED`, `TURN_ON_FAILED`, `AMOUNT_NOT_SAVED`, `LIMIT_NOT_SAVED`, `ACCOUNT_GONE`; snackbar text
  `saveFailed(AppError.message)` / `turnOnFailed(AppError.message)` ("Couldn't save the alert. …").
  `amountNotSaved(error)` / `limitNotSaved(error)` (bad text when the sheet closed: Accounts' snackbar).
  `AccountSettingsModel.balanceAlert` carries `sheetItem(account)` for the owner (null on a member's read-only sheet),
  with the form's typed `alertText` and `alertError` as the control's `fieldText` / `fieldError` while it's on: under the
  credit limit for cards, after the switches for checking and savings; `withAlertSettings(settings)` adds the
  off-for-you note.
- `display/AccountSettingsFields` (one save model for the sheet's fields, §3.3: keyboard Done, blur, the sheet closing;
  no Save button): `alert(account, text?)` / `limit(account, text)` → `FieldCommit.Unchanged` (nothing to send: same
  value, alert off, no field), `Save(cents)` (the limit's null = Remove limit, the field cleared) or `Invalid(error,
  closedMessage)` (show `error` under the field; closing drops the text and shows `closedMessage` on Accounts).
  `AccountSettingsForm` holds `limitText` / `limitError`, `alertText` (null = the saved amount) / `alertError` (a
  parse error, or a failed save's `AppError.message` until edited) and `rememberedAlertCents` (what the switch turns
  back on with, `prefillCents(…, remembered)`); there is no Save-limit state. Every platform closes through
  `ConnectionsRepository.saveClosingFields(accountId, saveLimit, limitCents, kind, alertCents)`: the limit is queued
  before the amount, so the amount is checked against the new limit (both are queued before either is sent; it returns
  `ClosingSaves(limit, alert)`, null = nothing to save, each result its own field's). `accountWithManualLimit(account, cents)` is
  the account with the limit just typed in (checking the amount against it; Swift never builds `Money`).
- `NotificationCopy` additions: `accountName(institution, type, subtype, mask, name)` ("BCU card ending in 4417"),
  `nearLimit(name, leftCents, atLimit)` ("It has $500 or less of credit left."), `lowBalance(name, levelCents,
  isOwner)`. Inputs are an amount and flags, never a balance (events.md §7: alert amounts may appear, balances never;
  lock screens show neither name nor amount).
- Server (for reference): one writer of the episodes, `BalanceAlertEpisodes.recompute(tx, accountIds, mode)` under the
  item's sync lock; it also reconciles (a never-set card gets its default on its first limit, silently; an owner's Off
  is sticky, `credit_alert_off`); sync starts send (an account's first look, `credit_alert_checked_at` null, is
  silent), edits and baselines are always silent; the
  log key is `(person, event, accountId, since)`; quiet hours defer; the send-time re-check drops a row whose episode
  ended, whose level is Off, or whose account is hidden, missing, gone or not USD.

## Preferences (`shared.prefs`)

Per-device UI state whose contract is shared; each platform supplies only the storage.
- `BanksExpandedStore`: whether the connected banks summary is open, per screen (`BanksScreen.Overview` "overview",
  `BanksScreen.Accounts` "accounts"). `isExpanded(screen): Flow<Boolean>` (false when nothing is stored = collapsed),
  `suspend setExpanded(screen, expanded)`. Stored as a string set of the open screens' ids under
  `BanksExpandedStore.PREF_KEY` = "banks_expanded". The flag is the only truth: it isn't cleared when the bank count
  drops to 1, so 2 → 1 → 2 comes back as it was. `MemoryBanksExpandedStore(initial)` for tests and previews. Android:
  `AppPreferences` on DataStore; web: `expandedBanks.ts` on localStorage is a port (same key and ids); iOS later:
  `UserDefaults`.
- `SpendingGraphStore`: which graph the Spent card shows: `SpendingGraph.Total` "total" (the default), `Daily` "daily" or
  `None` "none", under `SpendingGraphStore.PREF_KEY` = "spending_graph"; an unknown id is the default.
  `MemorySpendingGraphStore(initial)` for tests and previews. Android: `AppPreferences`; web: `spendingGraph.ts` on
  localStorage (the id in a one-item JSON array); iOS: `AppPreferences.spendingGraph` (`UserDefaults`, same key and ids).
- `PushTokenStore`: the push token this install last registered, `PushTokenRegistration(token, registeredAt,
  deviceId)` (`deviceId` is the server's device row, `Me.deviceId`, which push payloads carry as `to` for the recipient
  guard), or null. `registration()`, `setRegistration(r)`, `clearRegistration()`; keys `push_registered_token`,
  `push_registered_at` (epoch ms), `push_registered_device_id`. Written only by `PushTokenRegistrar`; cleared at every
  sign-out; excluded from backup. `MemoryPushTokenStore(value)` for tests. Android: `AppPreferences` (DataStore); iOS
  later: `UserDefaults`, same keys. No web version (the web has no push).
- `NotificationPermissionStore`: `requestedOnce: Flow<Boolean>` and `setRequestedOnce()`, key
  `notification_permission_requested`. Set (and written) just before the app launches the OS permission request, so
  Android can tell "never asked" from "denied for good". **Kept at sign-out** (the OS permission survives it); excluded
  from backup and device transfer. `MemoryNotificationPermissionStore(initial)` for tests. Android: `AppPreferences`
  (DataStore); iOS: `UserDefaults`, same key.
- `PendingGuidesStore` (design/onboarding/plan.md §1.3): per device, per person, the walkthroughs closed here whose
  "seen" the server hasn't confirmed. `pending(personId): Flow<Set<String>>`, `add(personId, guide)`,
  `remove(personId, guide)`; key `pending_guides_` + person id. Written by `SessionRepository.markGuideSeen` only.
  **Kept at sign-out** (keyed by person, so the next person never sends someone else's; a 401 retries after this
  person's next sign-in). `MemoryPendingGuidesStore(initial)` for tests (`all` is the whole map; pass the same one to a
  new repository to "restart"). Android: `AppPreferences` (DataStore string set); iOS: `UserDefaults`; web:
  `localStorage`; same key. Until the app's Koin module provides one, `sharedModule` uses a `MemoryPendingGuidesStore`.
- `AppLockStore` (design/app-lock/mobile.md): whether App lock is on. `appLock: Flow<Boolean?>` (null until storage has
  been read; nothing stored = false) and `suspend setAppLock(on)`, key `app_lock`. Written only from `AppLockStep.save`.
  **Kept at sign-out**, so signing out and in again doesn't open the app. `MemoryAppLockStore(initial)` for tests and
  previews (`null`, then `load(stored)`, plays a slow read). Android: `AppPreferences` (DataStore); iOS (AL3, not built yet): a
  `UserDefaults` implementation beside the other iosMain preference stores, same key. No web version.

## Repositories (`shared.repo`)

All are interfaces with a real implementation and a fake. All methods are `suspend` and main-safe.

```kotlin
interface SessionRepository {
    val me: StateFlow<Loadable<Me>>
    val devices: StateFlow<Loadable<List<Device>>>
    val events: SharedFlow<SessionEvent>
    suspend fun refreshMe(): ApiResult<Me>              // call after sign-in: registers this device; re-sends pending guides
    suspend fun markGuideSeen(guide: String): ApiResult<Unit>  // walkthroughs: pending first, then Me.seenGuides, then the PUT (below)
    suspend fun refreshDevices(): ApiResult<List<Device>>
    suspend fun signOutDevice(id: String): ApiResult<Unit>   // optimistic remove; NotFound (already gone) → Ok, row stays gone
    // Optimistic: drops every other device, or only `platform`'s; Err → back to the exact pre-call list; Ok → the
    // server's signedOut count (may be lower than the rows removed) and a refresh. API: null sends no body (works on
    // any server), a platform sends {"platform":"web"}.
    suspend fun signOutOtherDevices(platform: DevicePlatform? = null): ApiResult<Int>
    suspend fun deleteAccount(): ApiResult<Unit>   // not optimistic; on Ok the app deletes the Firebase user and signs out
    fun clear()                                           // on sign-out: drops every repository cache
}

interface ConnectionsRepository {
    val connections: StateFlow<Loadable<List<Connection>>>
    suspend fun refresh(): ApiResult<List<Connection>>
    suspend fun createLinkToken(fixItemId: String? = null, androidPackageName: String? = null): ApiResult<String>
    suspend fun exchange(publicToken: String, institutionId: String?, institutionName: String?): ApiResult<Connection>  // then checks the new bank for ~4 min; reloads when its first sync lands
    suspend fun syncNow(itemId: String): ApiResult<SyncResult>  // then refreshes transactions/overview
    suspend fun syncAll(): ApiResult<SyncResult>                // pull-to-refresh = "Sync now" for every connected item
    suspend fun reauthComplete(itemId: String): ApiResult<Connection>
    suspend fun remove(itemId: String): ApiResult<Unit>
    suspend fun setAccountShown(accountId: String, shown: Boolean): ApiResult<Account>
    suspend fun setAccountInOverview(accountId: String, inOverview: Boolean): ApiResult<Account>  // off = Transactions only
    suspend fun setCreditLimit(accountId: String, limit: Money?): ApiResult<Unit>     // typed-in limit; null clears (settings queue)
    suspend fun setPlan529(accountId: String, plan: Plan529?): ApiResult<Unit>
        // 529 projection (projection.md §7.2): every save sends the full plan (null → clearPlan529). Optimistic, one save in
        // flight per account; edits made meanwhile replace the single queued save (latest wins, generation numbers). A
        // failure rolls back to the last confirmed plan only if nothing newer is queued or in flight; Err only then
        // (show `.message`). A refresh while a save is pending keeps the optimistic plan. Fake: FakeBackend.planSaveGate.
        // LatestWinsSaves web twin: web/src/data/latestWins.ts (`useSavePlan529`) — change both.
    suspend fun setBalanceAlert(accountId: String, kind: BalanceAlertKind, cents: Long?): ApiResult<Unit> // switch; null = Off
    suspend fun saveBalanceAlertAmount(accountId: String, kind: BalanceAlertKind, cents: Long): ApiResult<Unit> // typed amount
        // Balance alerts (design/balance-alerts/custom-amounts.md §5.4): one per-account settings queue
        // (repo/AccountSettingsQueue) carries the alert switch, its amount and the credit limit: one PATCH at a time, one
        // field each (`creditAlertLeftCents` / `clearCreditAlert`, `lowBalanceCents` / `clearLowBalance`,
        // `creditLimitCents` / `clearCreditLimit`), optimistic (values = confirmed + in flight + queued), a queued save of
        // the same field replaced in place, a save that changes nothing dropped. An amount never turns an alert on: it is
        // dropped when the alert is off by send time. A failure rolls that field back to confirmed + still-queued saves;
        // Err only when that leaves it rolled back: show BalanceAlertDisplay.SAVE_FAILED + `.message`. A refresh keeps
        // pending values. No reload.
        // AccountSettingsQueue web twin: web/src/data/accountSettingsQueue.ts (`useQueueAccountSetting`), replayed step for
        // step against BalanceAlertsGolden's `queue` scenarios; AccountSettingsFields' twin is web/src/display/balanceAlerts.ts
        // (`alertFieldCommit` / `limitFieldCommit`, golden `alertCommits` / `limitCommits`) — change both.
    suspend fun devResetAndResync(removeRules: Boolean, removeLabels: Boolean): ApiResult<DevResetOutcome>
        // DEBUG + LOCAL BACKEND ONLY (POST /v1/dev/reset): delete transactions (opt. rules, labels), re-sync from scratch.
        // Not optimistic: on success drops cached transactions, then reloads lists, review queue, budgets, overview
}

data class TransactionFilter(month: YearMonth? = null, from: LocalDate? = null, to: LocalDate? = null /*inclusive*/, categoryId: String? = null /*or UNCATEGORIZED_ID*/,
    accountId: String? = null, labelId: String? = null, needsReview: Boolean? = null, pending: Boolean? = null,
    search: String? = null, overviewOnly: Boolean = false /*only accounts counted on Overview*/, pageSize: Int = 50,
    spendingOnly: Boolean = false /*`spending=true`: only what budgets count; a split by its lines alone*/)
    // Swift can keep leaving spendingOnly out (a second constructor without it).

interface TransactionPager {           // one per list/filter; rows come from the shared cache
    val filter: TransactionFilter
    var keepDepth: Boolean             // true: reloads go as deep as the list was (200 a page) and swap in once; a failed page
                                       // keeps the old list. Set while selecting, until no bulk save is running
    val state: StateFlow<PagedState>   // PagedState(items, loading, loadingMore, endReached, error, loaded)
                                       // hot while collected (WhileSubscribed 5s); create one per filter in the ViewModel
    suspend fun refresh()
    suspend fun loadMore()             // no-op when endReached or already loading
}

interface TransactionsRepository {
    fun pager(filter: TransactionFilter): TransactionPager
    suspend fun summary(filter: TransactionFilter): ApiResult<TransactionSummary>  // every match: count, purchases − refunds
    fun observe(id: String): Flow<Transaction?>
    suspend fun get(id: String): ApiResult<Transaction>
    val reviewQueue: StateFlow<ReviewQueue>   // ReviewQueue(items, count, loading, error); loads up to 200
    suspend fun refreshReviewQueue()
    fun nextToReview(afterId: String): Transaction?   // the next item, or null when the queue is empty

    // Optimistic: the cache, every pager, the review queue and the Overview update immediately;
    // on error they roll back and the error is returned.
    suspend fun categorize(id: String, categoryId: String?, markReviewed: Boolean = true): ApiResult<Transaction>
    suspend fun markReviewed(id: String, reviewed: Boolean = true): ApiResult<Transaction>
    suspend fun setLabels(id: String, labelIds: List<String>): ApiResult<Transaction>
    suspend fun setNote(id: String, note: String): ApiResult<Transaction>          // "" clears
    suspend fun setExcluded(id: String, excluded: Boolean): ApiResult<Transaction>
    suspend fun setSplits(id: String, splits: List<Split>): ApiResult<Transaction>  // empty = un-split; validates sum locally → SplitMismatch
    suspend fun restore(previous: Transaction): ApiResult<Transaction>  // "Undo": puts a snapshot back (a non-manual category is re-decided by rules/bank)

    // Several at once. BulkTarget.Rows(ids) | Matching(filter, expectedCount, loadedIds); BulkChange.SetCategory (also marks
    // reviewed, skips split purchases) | AddLabel | RemoveLabel. Matching changes only loadedIds before the server answers,
    // and reloads lists after. Errors: CountChanged (ask for the count again), NotFound(BulkDisplay.ROWS_GONE); both reload.
    suspend fun bulkUpdate(target: BulkTarget, change: BulkChange): ApiResult<BulkOutcome>  // (updated, reviewed, splitsKept, undo)
    // BulkOutcome.undo is null when nothing changed or one of the rows was edited while it was saving: offer Undo only when
    // resultMessage(…).canUndo and undo != null.
    suspend fun undoBulk(undo: BulkUndo): ApiResult<BulkUndone>   // (restored, skipped)
    val openBulkUndo: StateFlow<BulkUndo?>   // null once one of its rows is edited again (even if that fails), another "all
        // matching" change starts, a rule runs over past purchases, categories are merged, or a hidden Upcoming merchant is
        // brought back (it labels charges): take the Undo message away. A sync doesn't close it. New writes that change a
        // transaction's category, labels or review state must report to `TransactionStore.bulk` (repo/BulkEdits.kt).
}

interface CategoriesRepository {
    val categories: StateFlow<Loadable<List<Category>>>     // active, display order
    val allCategories: StateFlow<Loadable<List<Category>>>  // incl. archived (Manage categories)
    suspend fun refresh(): ApiResult<List<Category>>
    suspend fun create(name: String, monthlyBudget: Money?, rollover: Boolean): ApiResult<Category>
    suspend fun rename(id: String, name: String): ApiResult<Category>
    suspend fun setBudget(id: String, monthlyBudget: Money?): ApiResult<Category>  // null = No budget (track only)
    suspend fun setRollover(id: String, rollover: Boolean): ApiResult<Category>
    suspend fun setArchived(id: String, archived: Boolean): ApiResult<Category>
    suspend fun reorder(ids: List<String>): ApiResult<Unit>     // optimistic; ids = active order, archived appended
    suspend fun merge(id: String, intoId: String): ApiResult<Unit>
    fun nameOf(id: String?): String                             // "Uncategorized" for null
}

interface LabelsRepository {
    val labels: StateFlow<Loadable<List<Label>>>
    suspend fun refresh(): ApiResult<List<Label>>
    suspend fun create(name: String): ApiResult<Label>
    suspend fun delete(id: String): ApiResult<Unit>
    fun nameOf(id: String): String?
}

interface RulesRepository {
    val rules: StateFlow<Loadable<List<Rule>>>
    suspend fun refresh(): ApiResult<List<Rule>>
    suspend fun create(draft: RuleDraft, applyToPast: Boolean = false): ApiResult<RuleSaved>  // RuleSaved(rule, applied: ApplyResult?)
    suspend fun update(id: String, draft: RuleDraft, applyToPast: Boolean = false): ApiResult<RuleSaved>
    suspend fun setEnabled(id: String, enabled: Boolean): ApiResult<RuleSaved>  // optimistic
    suspend fun delete(id: String): ApiResult<Unit>
    suspend fun reorder(ids: List<String>): ApiResult<Unit>
    suspend fun applyToPast(id: String): ApiResult<ApplyResult>   // ApplyResult(matched, updated)
    suspend fun applyAll(): ApiResult<ApplyResult>                // "Run all rules"; rule-filed rows leave Needs review
    /** "Always categorize Chipotle as Dining out": merchant-is rule, applied to past. */
    suspend fun alwaysCategorize(merchant: String, categoryId: String): ApiResult<RuleSaved>
}

interface BudgetsRepository {
    fun month(month: YearMonth): StateFlow<Loadable<BudgetMonth>>
    suspend fun refresh(month: YearMonth): ApiResult<BudgetMonth>
    suspend fun setMonthOverride(month: YearMonth, categoryId: String, amount: Money?): ApiResult<BudgetMonth>
    suspend fun clearMonthOverride(month: YearMonth, categoryId: String): ApiResult<BudgetMonth>
    // One category's running totals by day (GET /v1/budgets/{month}/{categoryId}/days); the last is its `spent`.
    // Reloads after any edit while collected; one nobody collects is dropped instead and loads again when opened.
    fun categoryDays(month: YearMonth, categoryId: String): StateFlow<Loadable<SpendingDays>>
    suspend fun refreshCategoryDays(month: YearMonth, categoryId: String): ApiResult<SpendingDays>
}

interface OverviewRepository {
    fun overview(month: YearMonth): StateFlow<Loadable<Overview>>
    suspend fun refresh(month: YearMonth): ApiResult<Overview>
    // Year in review (GET /v1/spending/years/{year}): each month equals that month's Overview total. Cached per year;
    // reloads after any edit while collected, one nobody collects is dropped instead and loads again when opened.
    fun spendingYear(year: Int): StateFlow<Loadable<SpendingYear>>
    suspend fun refreshSpendingYear(year: Int): ApiResult<SpendingYear>
}

interface GoalsRepository {
    val goals: StateFlow<Loadable<List<SavingsGoal>>>               // every goal, display order (filter on status.holdsMoney)
    suspend fun refresh(): ApiResult<List<SavingsGoal>>              // also reloads every ledger already loaded; a refresh
                                                                     // asked for while one runs shares its request
    fun entries(goalId: String): StateFlow<Loadable<List<SavingsEntry>>>  // newest first: the pages loaded so far
    suspend fun refreshEntries(goalId: String): ApiResult<List<SavingsEntry>>    // the first page (50); resets paging
    fun entriesPaging(goalId: String): StateFlow<EntriesPaging>     // EntriesPaging(hasMore, loadingMore, error)
    suspend fun loadMoreEntries(goalId: String): ApiResult<List<SavingsEntry>>  // appends the next page; no-op when none
                                                                     // left or one is loading; a refresh meanwhile wins
    suspend fun create(draft: GoalDraft): ApiResult<SavingsGoal>     // not optimistic; DuplicateName for a used name
    suspend fun paycheckCandidates(accountId: String): ApiResult<List<PaycheckCandidate>>  // not cached; the editor's paycheck picker
    suspend fun update(id: String, draft: GoalDraft): ApiResult<SavingsGoal>      // optimistic; sends only what changed
    suspend fun setStatus(id: String, status: GoalStatus): ApiResult<SavingsGoal> // Completed = Mark complete, Paid = "Take $X out", Active = reopen a completed/paid goal
    suspend fun delete(id: String): ApiResult<Unit>                 // optimistic
    suspend fun addMoney(goalId: String, amount: Money, note: String? = null): ApiResult<SavingsEntry>  // optimistic
    suspend fun takeOut(goalId: String, amount: Money, note: String? = null): ApiResult<SavingsEntry>   // > saved → Validation, no request
    suspend fun removeEntry(goalId: String, entryId: String): ApiResult<SavingsGoal>                   // optimistic; "Remove this entry"
    suspend fun restoreEntry(goalId: String, entry: SavingsEntry): ApiResult<SavingsEntry>             // optimistic; undo a removal
    suspend fun payFromGoal(transactionId: String, goalId: String): ApiResult<GoalPayment>  // optimistic on purchase + goal; budgets refresh
    suspend fun removePaidFromGoal(transactionId: String): ApiResult<GoalPayment>            // optimistic undo; a paid goal reopens
    fun goal(id: String): SavingsGoal?
}
```

Scheduled contributions come only from the server (after each sync and hourly). Paychecks: each new posted deposit from
the payer into the goal's account (on/after the schedule start) counts once; every Nth (starting with the first) sets the
contribution aside, keyed by that posted deposit's id (pending deposits wait until they post). Every matching deposit counts, so a
bonus or a second same-day deposit from the payer shifts the rhythm. Switching to paychecks counts deposits from today on. When the
bank removes a counted deposit, its contribution is soft-removed (restoring it is 409 `paycheck_removed`, shown with its message like `purchase_removed`), it stops
counting and `counted` steps back one, so a deposit re-sent under a new id saves once. Known limits: if the removed
paycheck isn't the latest one counted (or was counted before a reset of `every`/payer), stepping back can shift the
every-N rhythm by one, so one contribution moves to the next paycheck; and if the removal drops a Reached goal back to
saving, it saves from today (no catch-up), so a re-sent deposit dated earlier doesn't count. Due auto increases raise
`contribution` first (on the job's run; the apps show them via `effectiveIncrease`) and stop once the goal is reached or closed. Saving pauses while a goal's account is
hidden or its bank removed, and resumes from that day with no catch-up: so hiding and showing the account again within one
month, after that month's scheduled day passed while hidden, skips that month. Ledger writes on a goal that doesn't
hold money fail (`goal_closed` → `Validation`; `already_paid` → `Validation`). Paid from savings lives in `GoalsRepository`
(it shares the transactions cache, so the purchase updates everywhere at once): a refund, an excluded row, a purchase already
paid or an empty goal fails locally (`payProblem`). Removing or restoring a "Paid" ledger line from the goal sheet updates its
purchase too, and deleting a goal clears "Paid from" on its cached purchases (budgets refresh). The fake leaves a paid purchase out of November's category spending and the uncategorized count. The fake's `remove(itemId)` clears the
removed accounts from goals, like the server. Failed optimistic adds reverse only their own amount. Pull-to-refresh on
Budgets refreshes goals (and open ledgers) after `syncAll()`. Fake data: "Couch" ($1,700 of $5,000, $200 on the 1st, 7 ledger lines) and "Summer trip"
($3,000 of $3,000, reached), both in "Checking ••0000" (`GOAL_COUCH`, `GOAL_TRIP`); paycheck candidates for that account:
"Acme Corp Payroll" (`PAYER_ACME`, every 2 weeks, last $2,150 on Nov 27) and "Venmo" (2 deposits, no cadence).

### Family
`FamilyRepository.family: StateFlow<Loadable<Family>>`; `refresh()`; `invite(email)` (owner; not optimistic: on `Ok` the
pending invite is listed, replacing one for the same email; `AlreadyMember`, `OwnerOnly`, `Validation` field `email`);
`cancelInvite(id)` and `removeMember(personId)` (owner; optimistic, put back in place on failure, except `NotFound`: already
gone); `join(code)` (typed or scanned, any form; a malformed code is `InvalidCode` with no request, since the server allows 3
tries a second; server errors `InvalidCode`, `HasBanks`, `AlreadyMember`, `Validation` for has_members / rate_limited);
`leave()` (member; `Validation` for not_member). **Join and leave swap the whole data set**: on `Ok` every repository cache is
dropped (`clear()` without `SessionEvent.SignedOut`), `family` keeps the joined family, and `SessionRepository.me` reloads
(new `role`; retried once). If `/me` still fails, join/leave still return `Ok` (the server has swapped) and `me` stays
empty with its error: owner-only controls stay off (`FamilyCapabilities.of(null)` = `None`) until a `refreshMe()` succeeds.
The app then returns to Overview, which reloads. Fake data: Matt owns the family, Kelly (`FAMILY_KELLY`) joined
Nov 20, Sam's invite (`INVITE_SAM`) "Expires in 6 days"; every fake invite's code is `INVITE_CODE` ("K7MP-2QXR").
`FakeBackend.setFamily(data.memberFamily)` is Kelly's member view (`me.role = Member`, `familyOwnerName = "Matt"`),
`data.soloFamily` an owner alone; the fake's `join` answers `HasBanks` while sample banks are linked.

### Retirement
`RetirementRepository.retirement: StateFlow<Loadable<Retirement>>` (`settings` + 0–2 `people` by position); `refresh()`,
`updateSettings(settings)` and `updatePerson(id, draft)` (optimistic, sends only what changed, rolls back unless something
newer replaced it; Undo = `updatePerson(id, snapshot.toDraft())`), `setBalance(id, balance)` (always sent, so "updated" moves),
`addPerson(draft)` (on `Ok`; a third fails locally "Two people max."), `deletePerson(id)` (optimistic, restored on failure),
`link(personId, accountId)` / `unlink(personId, accountId)` (owner only; optimistic with `Retirement.withLink` /
`withoutLink`, which work the tick, the move and the totals out like the server; serialized by a Mutex, so a tick's
optimistic copy, call and rollback finish before the next starts; on failure rolled back and the plan refetched, offline
too (409 `account_taken` then shows who has it); the server's plan replaces the cache on success; return
`RetirementLinkChange(movedFrom, releasedPersonId)` for `RetirementBalanceDisplay.linkOutcome`). `setBalance` on a Linked person fails locally with
"This balance syncs from linked accounts." (`AppError.Validation`; the server's 409 `balance_linked`). The wizard's
`RetirementPersonDraft.accountIds` is client-only: the extension `RetirementRepository.addPersonAndLink(draft)` creates
with the ticked, clamped sum, then one `link` per account → `RetirementAdded(person, notice: RetirementLinkOutcome?)`.
Failure policy: a failed create is the `Err`; a failed link doesn't stop the rest, the person stays typed at the ticked
sum, and the first failure's message is the notice (no Undo); else the notice is the last move's outcome. The app shows
the notice on Retirement after the wizard closes (Android: a nav result on Retirement's back-stack entry).
Validation is `RetirementMath.problem(...)`, shared with the server. The math (`RetirementMath`, a port of the reference calc.js
that reproduces Matt's sheet to the cent) runs on device: `project(person, settings, today)`, `household(...)` (both income
views, `fullFrom` = when everyone draws, Together sums), `series(...)` / `chart(...)`, `yearlyContribution(...)` (also for
typed answers not saved yet: the pay editor's live sum), `earliestWithdrawalAge(birth, stop)` (the "Start at 62" fix). Withdrawals start the month the person
turns `withdrawalAge`, never before the stop month (or today); the employer match is capped at the contribution %. Fake data:
Matt (born Sep 1979, stops Sep 2035) and Kelly (born Jul 1981, stops Jul 2037), 7% / 5%, 28% tax (`PERSON_MATT`,
`PERSON_KELLY`); `FakeBackend.setRetirement(...)` for the empty and one-person states. `retirement` offers four accounts
(`retirementAccounts`: Fidelity 401(k), Vanguard Roth IRA (as of) and IRA, an unmarked Empower account), none linked;
`retirementLinked` has Matt Linked to two and Kelly Paused on Vanguard's re-auth.

### Upcoming
`UpcomingRepository.list: StateFlow<Loadable<UpcomingList>>` (`GET /v1/upcoming?today=<device's local date>`).
- **The server decides, apps format.** Status (`upcoming` / `late` / `unknown`), section (`late` / `next30` / `later` /
  `unknown`), date bounds and `dateKind`, `onCard` (Overview card's rows: ≤ 4, ≤ 1 late, in `items` order: `cardItems`),
  `dropAfter`, and the next 30 days' `total` / `totalApprox` all come from `UpcomingPlanner` on the server. Shared never
  recomputes them; `UpcomingList.section(s)` / `cardItems` only filter. Unknown wire values read as `Unknown` status, `Later`
  section, `Unknown` date kind, no cadence, `Detected` source. The enums (`UpcomingStatus`, `UpcomingSection`,
  `UpcomingDateKind`, `UpcomingCadence`, `UpcomingSource`, `shared.model`) are also the server's, so their `wire` values
  can't drift; `api/openapi.yaml` lists them.
- **Today tolerance.** The server uses the client's `today` when it parses and is within ±2 days of its UTC date (else its
  own) and echoes the one it used in `UpcomingList.today`.
- **Stale.** `isStale(localToday)` = a list is cached and not `list.isFreshFor(localToday)` (the one stale rule; nothing cached is never stale). Show a
  stale list with `fresh = false` (absolute dates, no totals) and the load error until a refetch succeeds. The repository
  refetches on a date change while `list` is collected (`LocalDateTicker.dates`: `ClockDateTicker` reads the clock every
  30 s and emits on change; the fakes' `FixedDateTicker` never moves) and on any data change (sync, labels, rules, via the
  cache coordinator). Apps also call `refreshIfStale()` on foreground and resume (fetches when nothing is cached or stale;
  null = no request). Failed loads keep the cached list with `Loadable.error`: show `AppError.readMessage`.
- **Ids are opaque** (`s_` + 16 characters, from the owner and merchant key): never parse them. A stale id answers 404
  (the merchant key was re-keyed or the series is gone): the repository refetches and the series reappears with its new id.
- **Not recurring = a hide flag only.** `dismiss(id)` hides the merchant from Upcoming and stops the server labeling its new
  charges Recurring; existing labels are untouched. Optimistic: the row leaves `items` and joins `dismissed` at once, and comes
  back in place if the call fails (show `.message`). `restore(id)` (Undo / Bring back) is optimistic too: Undo puts the row
  back where it was; a merchant hidden earlier just leaves `dismissed` until the refetch shows it. Both are idempotent on the
  server (last write wins between family members) and refetch on success for the server's new total and card rows; a fetch
  that started before an edit doesn't overwrite it. Restore also marks cached transactions stale (it labels charges).
- **Views (`display/UpcomingViews.kt`, Android and iOS):** which parts show in each state, so apps only draw.
  `upcomingCard(source, localToday, isCurrentMonth)` → `UpcomingCardModel?`: null unless it's the current month and the list
  has series (also null while loading with nothing cached); a fresh list gives the total, the server's card rows and
  `emptyText`; a refresh error over a fresh list changes nothing; a stale list gives no rows and no total, with `error`
  (refetch failed: readMessage + Try again) or `refetching` (one placeholder row, never a header-only card); nothing cached
  + error gives `error` only. `upcomingScreen(source, localToday)` → `UpcomingScreenModel` (`loading` / `error` with nothing
  cached, `staleError` over cached rows, `empty`, non-empty `sections` with titles and rows, `dismissed`).
  `upcomingSheet(list, id, localToday, charges, categoryName, labelName)` → `UpcomingSheetView?` (summary from
  `UpcomingDisplay.sheetModel`, charges as `TransactionRowModel`s, `chargesLoading` / `chargesError`); null once the
  series left the list (close the sheet). Rows are `UpcomingRowModel` (`upcomingRow`: subtitle, amount, spoken text).
  `localToday` is the device's date (`LocalDateTicker`). The web reads the response as-is and ports the words
  (`upcomingWords.ts`) and these views (`web/src/display/upcomingViews.ts`: `upcomingCard`, `upcomingScreen`, `upcomingRow`;
  its sheet picks the item and charges itself). There `UpcomingSource { value, readError }` stands in for
  `Loadable<UpcomingList>`: the query's data (kept across a failed refetch) and the last error's `readMessage` (or null);
  `upcomingCard(null, …)` is shared's null source. Both ports are tested against `web/test/golden/upcoming.json`:
  `views.lists` (`sample`, `nothingDue`, `empty` as wire lists), `views.cards` / `views.screens` (each case's list,
  offline error or none, `localToday`, current month, and shared's model; `views.errorKind` is `offline`).
  `web/test/fixtures/upcoming-charges.json` is `GET /v1/upcoming/{id}/charges` per sample series (`FakeUpcoming.charges`
  mapped to `TransactionDto` in `UpcomingGolden.kt`: no splits, rule or paid-from) for the e2e mock.
- `charges(id)`: the sheet's newest 6 charges (not cached; they go into the shared transaction cache so the detail screen
  opens at once). `NotFound` once the series is gone.
- Fake data (`FakeUpcoming`, `FakeQualitySpendData.upcoming`): the mockup's series moved to Sat, Nov 28: Spotify late
  (expected Nov 20), Little Sprouts Daycare tomorrow (weekly), Netflix Tue, Dec 1, Xcel Energy Dec 3–6 (about $84), AT&T
  around Dec 9, State Farm Dec 21, Amazon Prime later, Costco Membership date unknown; Venmo and YMCA hidden; "About $2,356 in
  the next 30 days". `FakeBackend.setUpcoming(Loadable(...))` for the empty, loading, error and stale states; `failNext` makes
  the next dismiss or restore fail.

### Review queue (the "≤ 2 taps" flow)
`reviewQueue.items` = transactions with `needsReview`, newest first. `categorize(id, cat)` marks reviewed by
default, removes the row from the queue immediately, and the detail screen opens `nextToReview(id)`
("Next: 5 more to review" = `queue.count - 1`). Suggested category = the transaction's current
`categoryId` when `categorySource` is `Plaid` or `Rule` (one-tap confirm = `markReviewed(id)`).

### Cross-repository freshness
After any transaction/category/rule/budget mutation succeeds, the internal `CacheCoordinator` marks
budgets and overview stale and refreshes the months that are currently observed (in the background).
Optimistic local patches cover what the user sees immediately (review count, row category, chips).

### Notes for the app
- `Transaction.suggestedCategoryId` gives the one-tap confirm; `categorize(id, null)` moves a row to Uncategorized.
- `CategoriesRepository.create/rename` check duplicate names locally first (`DuplicateName`), then the server.
- `CategoriesRepository.reorder(ids)` takes the **active** categories in their new order. `POST /v1/categories/reorder`
  must list every category once (archived too, else 400), so the repository appends the ids it wasn't given (the
  archived ones) in their current order: archived always sort after active. Apps never add them. The web's
  `CategoryWriter.reorder` does the same.
- Category edits: Android saves an edit as one call per changed field (`rename`, `setBudget`, `setRollover`); the web
  sends one `PATCH /v1/categories/{id}` with only the changed fields (`categoryUpdate`). Both are valid server calls.
- State flows are updated from Ktor's threads; collect them with `collectAsStateWithLifecycle()` as usual.
