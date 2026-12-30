# iOS app

SwiftUI app on the Kotlin Multiplatform core in `../shared` (`shared/CONTRACT.md` › iOS). Plan and phases:
[PLAN.md](PLAN.md). Done: I0–I7a (one I5 check is open; see the plan's status). Upload: `dev/upload.sh` (gates G1 and G2, PLAN.md §7a).

## Build and run

```bash
brew install xcodegen                      # 2.49.0, once
ios/dev/build-shared.sh                     # Shared.xcframework → ios/build/ (the scheme's pre-action also runs it)
cd ios && xcodegen generate && open QualitySpend.xcodeproj
```

Open `ios/QualitySpend.xcodeproj` (generated, git-ignored; edit `ios/project.yml`). Schemes: **QualitySpend** (Debug:
local backend `http://localhost:8080`, dev sign-in) and **QualitySpend Cloud** (production API, real sign-in only).
The simulator reaches the Mac's backend at `localhost`. Run `./gradlew :backend:run` first for real data.

```bash
ios/dev/test.sh                             # unit + snapshot tests on iPhone 17 / iOS 27.2 (verify)
ios/dev/test.sh --record                    # re-record snapshots, then look at the PNGs
ios/dev/test.sh --only QualitySpendSnapshotTests/SignInSnapshotTests
python3 ios/dev/export-icons.py             # after changing Android's QsIcons.kt
```

Snapshots: `QualitySpendSnapshotTests/__Snapshots__/`, light / dark / Dynamic Type AX1.

## Bills setup (B3)

Budgets › Bills follows `design/bills-setup/plan.md` and Android's B2, over shared `BillsRepository` and `BillsDisplay`:
suggested cards (Add, ×, Hide all, Show suggestions, all with Undo), Add a bill / Add withholding, the card sheet right
after Add (create or pick a label) and later (Name, Label, Remove with Undo, a chart that follows the label), the hints,
and the four-page walkthrough. `BillsModel` mirrors Android's view model; `billsUiState(…)` is its pure mapper, which
`BillsSnapshotTests` feeds from `FakeBillsRepository` households (Sun, Dec 20, 2026).

- **Edit mode (E-2,** `design/bills-setup/edit-mode.md`**)**: with cards, a section's tools (suggestions, Hide all, add buttons)
  show only after Edit. What shows is shared `billsSections` (`state.sections`), the mode shared `BillsEditing`
  (`BillsLocal.editing`): the model only sends its events. `stop()` and Budgets' view switch send `LeftBills`.
- **A new card is scrolled to once** (`revealCard`): after the sheet's `onDismiss` (`sheetClosed()`) and the tools' 200 ms,
  through the `ScrollViewReader` proxy Budgets passes in, clear of the message (`ToastCenter.height`). `cardKey` keeps a
  saved card in its pending one's place, so the scroll and VoiceOver's focus survive the id changing.
- **One sheet** (`BillsSheetHost`, presented by Budgets only on the Bills side): its content swaps between the card, the
  label list, New label, Rename, Add, a hint and the walkthrough, never a sheet over a sheet. Swiping it away closes
  everything, and leaves (so saves) a walkthrough that opened by itself.
- **`GuideSheet`** (`Features/Common`): every page is laid out at the sheet's width by a small `Layout` (`PagesLayout`)
  that is as tall as the tallest page; the shown page slides into place with `visualEffect` offsets and a horizontal
  drag (no paging `ScrollView`, which can't size itself to its tallest page). The sheet opens at the height that fits
  that page (`guideSheetChrome(height:)`); when the screen is shorter, the pages scroll above the pinned buttons, with
  "Scroll for more" only while the shown page runs past the bottom. `GuidePager` holds the page, the 300 ms Next guard
  and the VoiceOver move, and is what the tests drive. Reduce Motion switches pages at once.
- Bills' Undo messages stay 8 seconds (`ToastCenter.show(_:undo:seconds:)`).
- `export-icons.py` rewrites only the icon sets it generates; hand-added icons (`Tv`, `Bolt` and the other card icons) are kept.

## Selecting several on Transactions (S3)

`design/multi-select/plan.md` over shared `TransactionSelection`, `SelectionView` and `BulkDisplay` (Android's S2 is the
reference). `TransactionsModel` holds `selection`, `matching` (the server's count; one `summary` answer also feeds the total
bar) and `bulkSheet`, keeps the pager the ticks were made in (`held`, `keepDepth`), and runs the change.
- **Nothing moves when selecting starts**: select-all covers the search box, or at large text Select's row
  (`QsTopBar(stacksActions:)`; Cancel is `titleAction`, beside the title); the review intro keeps its space; the checkbox takes
  exactly the chevron's width. `testNothingMovesWhenSelectingStarts` measures it from Large to AX5.
- **Long press** is `QsHoldButton`: it times the button's own pressed state and adds no gesture, so scrolling and the swipe
  end it, and lifting the finger afterwards isn't a tap. Rows are buttons here (a `NavigationLink` would open);
  `TransactionDays(selection: nil)`, a category's month, keeps its links.
- **`BulkSheetContent`** is one sheet whose content swaps, drawn only from its item (`BulkSheetState`), so it stays whole while
  it slides away after selecting has ended.
- **`ToastCenter.show(until:)`** takes a message away early: a bulk change's Undo, once `openBulkUndo` is no longer that one.
- Tests page and hold the fakes from Swift: `FakeBackend.txnPageSize`, `hold` / `release(call:)`, `dropTransaction`,
  `reloadLists`.

## Push notifications (N4)

`design/push-notifications/delivery.md` §6.2 over the shared push code (`shared/CONTRACT.md` › iOS, N3/N4 entries).
- **`Core/Push/PushCenter`**: the `UNUserNotificationCenter` delegate and categories (set in `AppDelegate`'s
  `didFinishLaunching`, so a tap that launched the app arrives), APNs → `FirebaseMessaging` (swizzling off) → shared
  `PushTokenRegistrar` after every sign-in, and sign-out cleanup (store first, then shown notifications, APNs, FCM).
  **`NotificationResponder`** is the testable half: the recipient guard (`to` = the registered device row), taps and Fix
  connection → `AppRouter.open(NotificationRoute)` (guard and `MuteRequest` codec are shared), and Mute / Mute all /
  Undo (shared `MuteRunner`; one retry after 8 s with a passive "Muting…" notice, then the confirmation with Undo or
  the failure). All of it fits iOS's ~30 s for a background action; the confirmation isn't slept on but removed at the
  next foreground or launch once it's over 10 s old. If iOS ends the task early, its expiry handler completes cleanly.
- **No Apple team yet (gate G1):** Debug and Cloud (`.dev`) carry `aps-environment` (`QualitySpend.entitlements`);
  Release has nothing. Unsigned builds can't register with APNs, so `didFailToRegister` logs once and no token reaches
  the server. Real pushes need the team, the APNs key in Firebase, and a signed `.dev` build.
- **Simulator testing:** `ios/dev/push/send.sh <event> [CATEGORY_ID=… ITEM_ID=… SERIES_ID=… TRANSACTION_ID=…]` sends
  one of the `*.apns` samples with `xcrun simctl push`. Debug in the simulator accepts `to: "simulator"` while signed in,
  so taps and actions work without a registration. simctl can't set `apns-collapse-id`, so after a Mute the sample alert
  itself stays (on a phone it's removed by its `nid`).
- **Accounts › Notifications** (`Features/Notifications`): the row (Bell, trailing `Off` from shared
  `NotificationSettingsDisplay.entryTrailing`) opens one sheet; Starts / Ends swap in the time list (`QsSheetContent`'s
  back chevron returns; `SizedSheet(scrollTarget:)` centers the current time). The OS prompt is asked only from the
  sheet (banner, or turning a switch on while `.notDetermined`) and from Getting started's last page, always on a tap.

## Balance alerts (P3)

`design/balance-alerts/plan.md` over shared `BalanceAlertDisplay` and `NotificationOpening.account` (Android's P2 is the
reference). The owner's account sheet has the Near-limit / Low balance switch (`BalanceAlertItemView`; custom-amounts.md
C3: on saves shared `prefillCents` with the amount it held before it was turned off in this sheet, off clears, optimistic
with rollback through the per-account queue; Paused is only its description) with, while on, the amount field (never
auto-focused; announced when the switch turns it on), the "off for you" note and help lines. The amount and the Credit
limit (no Save button; Remove limit beside its helper, under it at AX sizes) save on the keyboard toolbar's Done
(`.keyboardDone()` in the sheet), blur and the sheet closing, by shared `AccountSettingsFields` (`AccountsModel`
`saveAlertAmount` / `saveLimit` / `clearLimit`; on close shared `saveClosingFields` queues the limit before the amount).
Bad text shows its field error (ink + glyph); on close it's dropped and Accounts' toast says "Alert amount not saved. …" /
"Credit limit not saved. …". A failed amount or limit save puts the typed text back with `.message` as its error while
the sheet is open, else toasts. The note's Turn on saves the person's switch and asks
for the OS permission once (`NotificationsModel.switchTurnedOnElsewhere`). A balance alert's tap opens Accounts scrolled to
the row with VoiceOver focus (`AccountsRequest.accountId`), never a sheet. Samples: `dev/push/credit_limit.apns`, `low_balance.apns`.

## Accounts in QualitySpend: a card per group

`design/account-list-hierarchy/plan.md` (option B). `AccountsInAppSection` is a title on the ground, one `QsListCard` per
group 12 apart, then Manage; `AccountsContent` adds the 24 above and below the section. A group's header is `ExpandableRow(groupHeading: true)`,
the top row of its card (52pt; at accessibility sizes the count goes under the title). It draws no line: the caller puts a
full-width `QsDivider` above every row under it. One kind of account is one card without a header.

## Getting started and Developer options (W3)

`design/onboarding/plan.md` over shared `WelcomeGuide.kt`, `ShellSheetOrder`, `DevOptionsUnlock` and `markGuideSeen`.
- **`Features/Onboarding`**: `WelcomeModel` is hosted once by `MainTabs` (`welcomeHost`) and opens by itself when shared
  `welcomeDue` says so. It waits for Join a family and Plaid Link, and skips a run that a notification tap
  (`AppRouter.openedFromNotification`) or Fix connection (`PlaidLinkController.fixStarted`) started. Seen is written
  when the alerts page opens or on any way out; replays (Accounts › Getting started, Developer options) never write it.
  Bills' guide waits while it's open. The pending set is `UserDefaultsPendingGuidesStore` (shared `iosMain`, key
  `pending_guides_<person>`); `IosGuides().pendingNow` reads it.
- **`GuideSheet`** takes `skip` (a header text button in place of ×, through `QsSheetContent.headerAction`), `finish` (the
  last page's buttons, stacked at large text), `closeLabel` and `onPage`. `BeforeAfter` and `GuideArrow` are in
  `Features/Common/GuidePictures.swift`.
- **`Features/DeveloperOptions`**: `DevOptions` is always on in Debug (`QS_DEV_AUTH`). Cloud and Release need 7 taps on
  the version line (`AppPreferences.devOptionsOn`, this device only). The screen holds the two walkthroughs, the design
  system catalog (Debug only; moved off Accounts) and the Show developer options switch (production only).

## Layout

| Folder | What |
|---|---|
| `QualitySpend/App` | `@main`, `AppContainer` (wiring: prefs, auth, Koin start, repositories, toasts), `AppRoot` (sign-in gate), `MainTabs`, `AppShellModel` (badges) |
| `QualitySpend/Core/Auth` | `AuthManager` (state; `TokenSource` is the shared `AuthProvider`), `FirebaseAuthGateway`, `SessionController` |
| `QualitySpend/Core/Settings` | `AppConfig` (Info.plist build settings), `AppPreferences` (UserDefaults) |
| `QualitySpend/Core/Shared` | Swift helpers over SKIE (`SkieSwiftStateFlow.observe`, `AppError.endsSession`); `Observers` (tasks that live as long as a pushed screen's model) |
| `QualitySpend/DesignSystem` | `Theme` (QsColors, QsType, spacing/radii, QsIcon), `Components`, `Catalog` |
| `QualitySpend/Features/Common` | Pieces two features share (`SpentGraph`, its gear, picker and saved choice; `GuideSheet`, a paged walkthrough) |
| `QualitySpend/Features/<Name>` | `XModel` (`@Observable`, `@MainActor`) + stateless `XScreen(state:onAction:)` + sheets |

Screens follow Android's pattern (`android/ARCHITECTURE.md` › How a screen is built): repositories → model →
immutable state → stateless screen; one action enum per screen; strings via `String(localized:defaultValue:)` with
keys from Android's `strings_*.xml`.

## Bridging notes (learned in I0)

- Swift implements `AuthProvider` as `__token(forceRefresh:completionHandler:)` (SKIE's name for the suspend function).
- Kotlin default arguments don't reach Swift: pass every parameter (e.g. `FakeQualitySpendData(includeReauthExample:…, thisDevice: .ios)`).
- `import Shared` with `@preconcurrency`: Kotlin types aren't `Sendable`; models are `@MainActor` and collect flows in `.task`.
- Kotlin enums arrive as Swift enums with camelCase cases (`ConnectionStatus.needsReauth`).
- The Space Grotesk 600 file's PostScript name is `SpaceGrotesk-Light` (kept from the variable source); it is the semibold.

## Not set up yet (needs Matt; none of it blocks I2)

- **Firebase iOS app**: done for `com.qualityspend.app.dev` (2026-12-09). `GoogleService-Info.plist` is git-ignored;
  each Mac needs a copy in `ios/QualitySpend/`. Without it Google / email say "isn't set up in this build yet".
- **Universal links** (email sign-in return, join links): need Associated Domains, so a team. ⛔ See PLAN.md §7a.
- **Apple sign-in** is hidden. Firebase's iOS SDK refuses the web flow Android uses (it stops the app), so iOS needs
  the native flow: the Sign in with Apple entitlement on a team, then `ASAuthorizationController` → Firebase
  `OAuthProvider.appleCredential`. That ties Apple users to a team: ⛔ gate G3. App Store review requires Apple
  whenever Google is offered, so it must land before G2.
