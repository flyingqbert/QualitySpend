# Android app architecture

Jetpack Compose, single Activity, on the Kotlin Multiplatform core in `../shared`. Anything that
isn't Android UI (API client, repositories, domain models, money/date formatting, review-queue and
budget display logic) lives in `:shared` so the SwiftUI app reuses it. Read `../shared/CONTRACT.md`
for the repository interfaces.

## Packages (`android/app/src/main/java/com/qualityspend/app/`)

| Package | What's in it |
|---|---|
| `QualitySpendApp`, `MainActivity` | Koin start; the one Activity (edge-to-edge, email-link deep links): a `FragmentActivity` (the biometric library needs one) with two ComposeViews, the app and App lock's screen |
| `di/` | `appModule` (AuthProvider, DeviceInfo, ApiConfig, app services) and `viewModelsModule` |
| `navigation/` | `Routes.kt` (type-safe routes + the 4 tabs), `AppNavHost`, `AppRoot` (sign-in gate, Scaffold, tab bar, snackbar host), `AppShellViewModel` (review badge) |
| `core/auth/` | `AuthManager` (Firebase + debug dev user; implements shared `AuthProvider`), `FirebaseAuthGateway`, `SessionController` (server session ↔ local sign-out) |
| `core/push/` | Push, N2 (token registration only; display, channels and the recipient guard come in N3): `PushTokenSync` (calls shared `PushTokenRegistrar` from `SessionController`: `signedIn(Me.deviceId)` after sign-in and on every start, `unregister()` on "Sign out of this device", `signedOut()` first at every local sign-out, which also deletes the token at FCM), `FirebasePushTokenSource` (`FirebaseMessaging` token; null without `google-services.json`, so everything is skipped), `QsMessagingService` (only `onNewToken`; incoming messages are dropped). The manifest removes the `POST_NOTIFICATIONS` permission firebase-messaging merges in until N3 |
| `core/applock/` | App lock (design/app-lock/mobile.md §3, §6.2; the rules and words are shared `AppLock` / `AppLockText`). `AppLockController` (Koin single, main thread): the one `AppLock` for the process, fed in CONTRACT.md's event order; it saves the setting, opens the prompt, times a leftover ask, and exposes `open`, which held arrivals wait for. `AppLifecycle` counts our started Activities (Plaid Link on top or a rotation isn't leaving). `ScreenLockPrompt` / `SystemScreenLockPrompt`: one library prompt at a time (androidx.biometric 1.1.0 on API 28+; the phone's credential screen on 26-27 and when the library is stuck); it lives in the Activity's ViewModel store, and the credential screen's ask number in the controller. `AppLockWindows` hides the app view and every sheet and dialog window |
| `feature/applock/` | `AppLockScreen` (Sign in's layout; stateless) and `AppLockRoute`, drawn in MainActivity's second ComposeView, over the hidden app |
| `core/images/` | `BankLogoLoader` (bank logos: no-auth OkHttp client + disk and memory caches; see Design system rules) |
| `core/plaid/` | `rememberPlaidLinkLauncher` (Plaid Link via Activity Result API), `PlaidLinkController` (link/fix flow shared by Overview and Accounts; its result is a `UiMessage`) |
| `core/settings/`, `core/device/` | DataStore prefs (device id, dev user, server override), device name. Per-device prefs whose contract lives in shared `prefs/` (`BanksExpandedStore`, key "banks_expanded": Overview and Accounts remember the connected banks summary open per screen; `PushTokenStore`, the registered push token; `PendingGuidesStore`, walkthroughs left whose seen the server hasn't confirmed, per person) get their DataStore backing in `AppPreferences`, bound in `AppModule` (`PendingGuidesBindingTest`) |
| `ui/designsystem/theme/` | `QsColors` (light/dark), `QsTypography`, `QsShapes`, `QsSpacing`, `QualitySpendTheme`, `QsTheme.*` accessors |
| `ui/designsystem/icons/` | `QsIcons`: the wireframes' stroke icons as ImageVectors |
| `ui/designsystem/components/` | Every reusable piece: buttons, cards, rows, chips, progress, inputs, sheets, states, tab bar, pull-to-refresh. Added for Retirement: `QsSlider` (labeled slider: value on the right, range labels under it, one TalkBack stop; save in `onValueChangeFinished`), `MonthGridPicker` / `MonthGridPickerSheet` (year stepper over a 4 × 3 month grid; tap picks, `isEnabled` dims months), `QsStepper` (− value +, 48dp buttons, each tap saves), `QsStepProgress` (a flow's pill segments, decorative). `BalanceAreaChart` (balance-over-time area chart: stacked `BalanceSeries`, `BalanceMarker` dots, drag-to-scrub index, `xTicksLarge` at 1.5×, `yLabelChars` keeps the plot still when Hide balances blanks the value labels) with `MarkerDot` / `ChartKeyItem` for its key: Retirement and the 529 projection. `MonthGridPicker` also takes a `hint` month (outlined, not selected). `MonthAmountGrid` (+ `MonthAmountGridSkeleton`): a year as neutral month cards with amounts, 3 columns or as many as fit at the person's text size |
| `ui/designsystem/catalog/` | Catalog pages of all components (previews + snapshots) |
| `feature/common/` | Shared by screens: `UiText` / `UiMessage` (snackbar text from resources), `MessageEffect`, `syncMessage()` (Sync now results), `FeatureSheet`, nav-arg helpers (`toArg` / `parseMonthArg`) |
| `feature/common/SpentGraph.kt` | The month's spending graph, its gear (`GraphGear`) and `GraphPickerSheet`, shared by Overview's Spent card and a category's month; one remembered choice (`SpendingGraphStore`) |
| `feature/transactions/` (selecting several) | design/multi-select/plan.md (S2): the rules, words and everything drawn come from shared `TransactionSelection` / `SelectionView` / `BulkDisplay`. `TransactionsViewModel` holds `selection`, `matching` (the server's count; one `summary` answer also feeds the total bar) and `bulkSheet`, and keeps the pager the ticks were made in (`held`, `keepDepth`) so going to another filter and back finds the list as deep as it was. `BulkSheets.kt`: Set category, Labels, New category, New label; a tap applies and ends selecting. Nothing above or in the list may move when selecting starts: select-all takes the search box's 48dp (at large text, Select's row), the intro keeps its space, and `TransactionRow(selected)` puts the checkbox in exactly the chevron's width (`TransactionsSelectingTest` measures it). `transactionDays(selection = null)`, a category's month, has none of it |
| `feature/budgets/CategoryTransactions*` | A Budgets › Spending row's pushed screen (`CategoryTransactionsRoute(categoryId, month)`): budget, graph and the purchases that add up to it (words and rows from shared `CategoryMonthDisplay`; rows via `transactionDays` from `feature/transactions`) |
| `feature/yearreview/` | Year in review (`YearInReviewRoute(year)`, from the calendar button in Overview's top bar): the year's total and a card per month (words and year bounds from shared `YearReviewDisplay`). A card returns to Overview on that month: `returnToOverview` puts it in Overview's `savedStateHandle`, its Route hands it to the VM once and clears it |
| `feature/<name>/` | One folder per screen: `XUiState.kt` (state, actions, pure mapper), `XViewModel.kt`, `XScreen.kt` (Route + Screen + previews); sheets and big sections in their own files next to it (`AccountSheets.kt`, `OverviewCards.kt`, …), each under ~350 lines |
| `feature/goals/` | Savings goals, not a screen: `SavingSection` (Budgets › Saving rows, "Completed N", "+ New goal") and `GoalSheets` (the host that picks the open sheet; Add money / Take money out, history entry, Completed goals, delete dialog; the goal sheet is `GoalDetailSheet`, New / Edit goal and its paycheck picker `GoalEditorSheet` + `GoalEditorFields`), driven by `GoalsViewModel`. One sheet at a time: a sheet opened from the goal sheet replaces it until it closes. A host Route (Budgets, Overview) collects that VM next to its own and renders `GoalSheets`. The "Link an account" flow is the shared `PlaidLinkController`: a host that already runs it (Overview) skips `GoalsUiState.pendingPlaidLink` / `plaidMessage` so nothing shows twice |
| `feature/retirement/` | Retirement calculator (everything typed in, 1–2 people; numbers from shared `RetirementMath` / `RetirementDisplay`): `RetirementScreen` (stacked balance chart + "Show as table"), `RetirementCards` (person cards with the timeline, Together card), `RetirementDock` (income dock with the return sliders), `RetirementSheets` (person settings and their editors, tax, delete dialog), `RetirementBalanceSheet` (the Balance sheet per state from shared `RetirementBalanceDisplay.sheet`: typed field-first with the keyboard up, released accounts-first, linked total, paused with Fix through `PlaidLinkController` (only a Fix this screen asked for opens here), member read-only; account rows are `QsCheckboxRow(amount, inCard)`; ticks save optimistically and a move or a balance typed in again says so with Undo in a snackbar over the sheet, `FeatureSheet(snackbar)`), `RetirementFields` (fields shared with the wizard), `RetirementCharts`. Person cards add the sync caption (no amounts, never masked); Accounts › account settings has "Counts toward retirement" (`CountsTowardSheet`, plain names) (design/retirement-balances). `wizard/`: Add person (`AddRetirementPersonScreen`, 5 steps + review; Save lands on Retirement). Entry: Overview's `RetirementCard`, just above the account card ("Retirement savings today", combined balance, "$12,751/mo after tax starting in 2041"; before setup, "Add a person" opens the wizard). Overview reads `RetirementRepository` in `OverviewViewModel` (no second VM: the card has no sheets) and hides the card until the plan loads. Wireframe: `v5` on the design canvas |
| `feature/accounts/` (529) | 529 projection inside the account settings sheet (design/529-projection/projection.md): `Plan529UiState` (`plan529Section(...)`: which parts show, from shared `Plan529Display`; only when `Account.group == Plans529`), `Plan529Card` (chart card + summary, one Hide balances peek group `AccountsPeek.Projection`; owner inputs that each save: draw start row, years stepper, growth slider saved on release, contribution saved on Done / blur / sheet close; member read-only rows; `DrawStartSheet` swaps in for the sheet). Saves go through `ConnectionsRepository.setPlan529` (serialized, latest-wins). Members open 529 rows only (`plan529AccountIds`), and their sheet has no switches at all |
| `feature/accounts/` (balance alerts) | design/balance-alerts/custom-amounts.md (C2): `BalanceAlertSheets.kt`. The owner's sheet shows `AccountSettingsModel.balanceAlert` (shared `BalanceAlertDisplay.sheetItem` with the form's typed text and error, plus `withAlertSettings` for the off-for-you note): a `QsLabeledSwitch` in a `QsListCard` ("Near-limit alert" under the credit limit; "Low balance alert" after the switches; Paused is only its description) with, while on, the amount `QsTextField` ("Credit left at or below" / "Balance below"; never auto-focused, announced politely when the switch turns it on), the "off for you" note (Turn on) and two help lines; or a card's no-limit `HelperText`. The switch saves through `ConnectionsRepository.setBalanceAlert` (on = shared `prefillCents` with the amount it held before it was turned off in this sheet, off = clear; per-account settings queue, optimistic, rollback; `saveFailed(.message)` in the sheet's snackbar). The amount and the Credit limit (no Save button) save on keyboard Done, blur and the sheet closing (`EditAlertAmount` / `SaveAlertAmount`, `EditCreditLimit` / `SaveCreditLimit`, Remove limit = `ClearCreditLimit`) by shared `AccountSettingsFields` (`saveBalanceAlertAmount` / `setCreditLimit`, same queue; on close the limit goes first and the amount is checked against it). Bad text shows its field error; on close it's dropped and Accounts' snackbar says "Alert amount not saved. …" / "Credit limit not saved. …". A failed amount or limit save puts the typed text back with `.message` as its error while the sheet is open, else says so in Accounts' snackbar. Turn on saves through `NotificationSettingsRepository` (injected into `AccountsViewModel`) and the Route forwards `SwitchTurnedOnElsewhere` to `NotificationsViewModel` for the one-time OS permission ask. A balance alert's tap opens `AccountsRoute(accountId)`: read once in the VM through shared `NotificationOpening.account`, it opens the account's group if closed and sets `revealAccountId`; the row brings itself into view and takes TalkBack focus (`rememberTalkBackFocus`), never a sheet, owner or member |
| `feature/family/` | Family accounts: `FamilyScreen` (Accounts › Family: people with neutral `RoleChip`s, pending invites with Withdraw, owner's Invite someone / Remove, member's Leave family), `InviteSheet` (email → code + `QrCodeImage` of the server's `joinUrl` + Share), `JoinFamilySheet` + `JoinFamilyViewModel` (hosted once in `AppRoot`'s shell; opened via `core/family/FamilyJoinRequests` from Family, Overview's no-bank card "Have an invite code?" and `https://qualityspend.web.app/join?code=…` links; type or scan with `rememberQrScanner` (Google code scanner, no camera permission), confirm, join). After join/leave `resetToOverview()` drops every tab's back stack. Owner-only UI (Link, Fix, Manage Plaid accounts, account settings) gates on `FamilyCapabilities.of(me)` in the Accounts and Overview VMs |
| `feature/upcoming/` | Upcoming expenses (design/upcoming-expenses/plan.md): what shows in each state comes from shared `display/UpcomingViews.kt` (`upcomingCard` / `upcomingScreen` / `upcomingSheet`, typealiased in `UpcomingUiState.kt`; words from `UpcomingDisplay`). `UpcomingCard` sits on Overview after Top categories and before Saving (Retirement stays directly above the account card), current month only, hidden while nothing recurs; its rows are the server's `onCard` rows, at 1.5× the header stacks like the Saving card's. `UpcomingScreen` (`UpcomingRoute`, pushed from "See all", tab bar stays): Late / Next 30 days / Later / Date unknown, "Not recurring · N" with Bring back, pull-to-refresh = Sync now then a refetch; `UpcomingViewModel`. `UpcomingSeriesSheet` (a `FeatureSheet`): summary card (one TalkBack stop), Recent charges (tap opens the purchase and closes the sheet), "Not recurring" (ink row, not destructive: Undo in the snackbar). `UpcomingSeriesController` owns the sheet and its writes and is hosted by both `OverviewViewModel` (Overview reads `UpcomingRepository` itself, no second VM) and `UpcomingViewModel`; it serializes Not recurring / Undo / Bring back so an Undo never reaches the server before its dismiss. Both VMs take the device's date from `LocalDateTicker` (a list from another day shows no card rows, no totals, absolute dates) and call `refreshIfStale()` on `ON_RESUME`. The open sheet lives in VM memory only: it is lost on process death (the list is refetched) |
| `feature/notifications/` | Accounts › Notifications (design/push-notifications/settings-sheet.md): a `NavigationRow` (`QsIcons.Bell`) under Hide balances opens one `FeatureSheet`; what shows comes from shared `NotificationSettingsDisplay` (`sheet`, `timeList`, `entryTrailing` for the row's muted "Off"). `NotificationsViewModel` (hosted by `AccountsRoute` next to its own VM) combines `NotificationSettingsRepository` (optimistic per-key saves; a failed save shows `.message` in the sheet's snackbar) with the permission: `NotificationsHost` reads `core/push/NotificationDeviceRead` on `ON_RESUME` and after the request, and the shared `NotificationPermission.from` decides the state with `NotificationPermissionStore.requestedOnce` (written just before the `POST_NOTIFICATIONS` request, which launches only from the banner's Turn on or a switch turned on while never asked). Blocked opens `ACTION_APP_NOTIFICATION_SETTINGS`, a blocked channel's row `ACTION_CHANNEL_NOTIFICATION_SETTINGS`. Starts / Ends swap the sheet's content to the time list (`FeatureSheet(onBack)`: back button before the title), never a second sheet |
| `feature/bills/` | Budgets › Bills (design/bills-setup/plan.md; words, card models and chart marks from shared `BillsText` / `BillsDisplay`). `BillsUiState` (state, actions, pure mapper `billsUiState`), `BillsScreen` (sections with ⓘ and Edit / Done, whose tools open under the header, drawn only from shared `billsSections`: `state.sections`; design/bills-setup/edit-mode.md), `BillCards` (card grid, `SuggestedBillCard`, the month's math), `BillSheet` (amount, 12-month chart with payee captions and hairlines where the card changed, Name / Label, Remove), `BillsSheets` (the host: label setup, label picker, rename, add, hints), `BillsGuide` (the walkthrough's pictures). One card sheet (`sheet`) plus at most one sheet `over` it. An add opens its setup sheet at once on a pending card; label, rename and the chart wait for the server's id (`BillsViewModel.adds`), and a failed add closes the sheet and says so once. The repository refetches after writes, so the view model never does. `BillsLocal.editing` is the edit mode (shared `BillsEditing`); `BillsVisit` in `BudgetsRoute` ends it when Bills leaves the screen, but not on a configuration change. `revealCard` is a one-shot: when the sheet an add opened closes, the page scrolls to the card once the tools have opened, clear of the snackbar (`SnackbarClearance.covered`); `cardKey` keeps a card's place when its pending id becomes the real one. The walkthrough opens by itself only when the month and `me` are loaded, `seenGuides` is known without `bills`, and no other sheet is open; leaving it any way saves it |
| `feature/common/GuideSheet.kt` | Reusable walkthrough sheet: `GuideSheet(title, pages, onClose)` with `GuidePage(title, text, helper, picture)`. Swipe or Next / Back, "Got it" on the last page; every page is as tall as the tallest, pictures are inert, and a page is one TalkBack stop ("2 of 4. Title. Text"). Optional `skip` (per page: a `QsTextButton` in the header in place of ×, via `QsBottomSheet(headerAction)`; it jumps to a page or closes), `finish` (the last page's buttons instead of Back / Got it; stacked at 1.5×, primary on top), `closeLabel` and `onPageShown` (settled page). `GuidePictures.kt`: `BeforeAfter`, `GuideArrow`. `NewLabelSheet` next to it is the one "New label" sheet (transaction detail, Transactions' selecting and Bills), and `NewCategorySheet` the one "New category" sheet while filing (transaction detail and selecting) |
| `feature/welcome/` | Getting started (design/onboarding/plan.md): `WelcomeGuide` (the five pages and their pictures; words, skip and finish from shared `WelcomeGuide.kt`), `WelcomeViewModel` (opens by itself per shared `welcomeDue` once AppRoot reports what's above it in `ShellSheetOrder`; `core/welcome/WelcomeRequests` replays it from Accounts › Getting started and Developer options, never marking it seen; seen through `SessionRepository.markGuideSeen` when page 5 settles or at the first way out), `WelcomeHost` (in AppRoot; keyed by the VM instance so a process death reopens at page 1; the permission ask goes through `feature/notifications/rememberNotificationPermissionRequest`, which writes `requestedOnce` before the prompt, shared with `NotificationsHost`) |
| `feature/devoptions/` | Accounts › Developer options (`DeveloperOptionsRoute`, plan §9): Show Getting started / Show How to use Bills (replays), the debug-only Remove all transactions (`DevResetSheet`, moved from Accounts), and on production builds the Show developer options switch. `DevOptionsViewModel` also counts Accounts' version-line taps (shared `DevOptionsUnlock`; production only, reset on `ON_STOP`); the opt-in is `core/settings/DevOptionsStore` (AppPreferences, per device) |
| `feature/template/` | **Copy this to start a screen.** Compiles; registered nowhere |

## How a screen is built

```
Repositories (StateFlow<Loadable<T>>, from :shared)
        │  combine(..., local)
        ▼
XViewModel ── state: StateFlow<XUiState> (immutable, pre-formatted strings)
        ▲            │
 onAction(XAction)   ▼
XRoute (stateful: koinViewModel(), snackbar, nav lambdas, Plaid launcher, dialogs)
        │
        ▼
XScreen(state, onAction)  ← stateless; @Preview and Paparazzi render this
```

Rules:
- **UiState is immutable and already formatted.** Map domain → UI in a pure function
  (`accountsUiState(...)`, `templateUiState(...)`) so previews and snapshot tests build the exact
  state from `FakeQualitySpendData` without a ViewModel. Format money with `Money.format()` and dates
  with `shared.display.Formatters`; never format in a composable.
- **One action type per screen** (`sealed interface XAction`); the Screen only calls `onAction`.
- **Screen-local state** (sheet open, syncing flags, one-off `message`) lives in a
  `MutableStateFlow` in the VM, combined with repository flows. Repositories own data; don't copy
  it into the VM.
- **One-off events are state** (`message`, `pendingPlaidLink`). Snackbar text is `message: UiMessage?`
  (text from `strings_*.xml` via `UiText.res` / `UiText.Plural`, or `UiMessage.error(...)` for server
  text); the Route shows it with `MessageEffect(state.message, onShown = { MessageShown })`. Sync now
  results go through the common `syncMessage()`, never a per-screen copy. `UiMessage.until` takes a message away early (a
  bulk change's Undo, once a newer edit would be wiped by it). Other events (e.g. opening
  Plaid) use a `LaunchedEffect` and clear themselves with an action (`PlaidLaunched`).
- **Errors**: `AppError.readMessage` for failed loads/refreshes/syncs, `.message` for failed saves
  (`UiMessage.readFailed` / `writeFailed`).
- **Optimistic writes** come from the repositories; the VM just calls them and reports `ApiResult.Err`.
- **Strings live in resources**: `res/values/strings_<feature>.xml` (`strings_common.xml` for shared
  text, `strings_designsystem.xml` for components' TalkBack text). Composables use `stringResource`;
  VMs use `UiText`. Text that is the same on iOS (connection titles, money, dates, split balance)
  comes from `shared.display` instead.
- **Loading / error**: `loading` (nothing cached) → `SkeletonList`; `error` (nothing cached) →
  `ErrorState` with retry; `staleError` (cached data shown) → `InlineErrorBanner` above it.
- **Pull-to-refresh is Sync now**: wrap the scrolling content in `SyncRefreshBox` and call
  `ConnectionsRepository.syncAll()`.
- **Navigation**: screens never see the `NavController`; the Route takes lambdas
  (`onOpenRules: () -> Unit`). Nav args are read **once, in the VM** (`savedStateHandle.toRoute<XRoute>()`
  for new code), never re-applied from the Route: a `LaunchedEffect(arg)` re-runs whenever the
  destination recomposes (e.g. back from a detail) and would undo what the user changed. Month args
  are `YearMonth.toString()` / `YearMonth.parse()`.
- **Windows only through `QsBottomSheet` (`FeatureSheet`), `QsConfirmDialog` and `QsDatePickerDialog`.** App lock hides every
  window behind the lock, so it has to know each one: these call `RegisterAppLockWindow()` in their content. Never use a raw
  `Dialog`, `Popup`, `DropdownMenu`, tooltip or `ModalBottomSheet` (`AppLockWindowGuardTest` fails). A new kind of window goes
  in `Dialogs.kt` or `Sheets.kt` and registers too.
- **Anything that opens a screen by itself waits for `AppLockController.open`** (notification routes, join links, Link tokens).
  Hold it where it is used (`awaitOpen()` in `AppRoot`'s effects), not where it is stored: Getting started must still see that
  something is waiting. The exception is the Plaid Link token: four screens launch Link, so `PlaidLinkController` holds it
  and reads as still preparing until then.
- **Sheets over screens** when it saves a step (pickers, short forms): `FeatureSheet(title, onDismiss,
  asSheet)`. It's a real `QsBottomSheet` in the app and renders inline (`asSheet = false`) in previews
  and Paparazzi, from the same code.
- **Logic iOS would duplicate goes in `:shared`**, not the VM: e.g. `splitAutoAmount`,
  `List<Category>.nameClash`, `connectionTitle` / `connectionSourceText`, `DateFilter.recentMonths`.

## Design system rules

- Only `QsTheme.colors / type / shapes / spacing` and the components. No hex values, no raw
  `MaterialTheme` defaults. If you need something new, add it to the design system (and the catalog).
- Status chips are exactly R1-DECISIONS §1 (`NeedsReviewChip`, `PendingChip`, `SplitChip`,
  `LabelChip`, `CategoryChip(uncategorized = true)`). Warning colors are **only** for over budget and
  needs re-auth.
- Never color alone: pair state colors with an icon and words (`OverByText`, `ConnectionStatusText`).
- Touch targets ≥ 48dp (all buttons/chips/rows already are). Icon-only buttons need a
  `contentDescription` (`QsIconButton` requires one). Rows that are one thing get
  `semantics(mergeDescendants = true)`; headers use `SectionHeader` (marked as headings).
- A field whose error words don't fit under it (a narrow field inside a sentence) passes `showErrorText = false` to
  `QsTextField` (border + TalkBack state stay) and shows `FieldError(text)` below the group. Confirm dialogs for deletes
  pass `destructive = true` (danger-colored confirm).
- Paid from savings (detail screen): open the purchase, tap "Pay from savings" (under Split), tap a goal in the sheet
  (`GoalPickerSheet`, a `PickerList` of goals that hold money; `PickerOption.subtitle` "$1,700 saved", or "covers $100 of
  $212.63" when short). Emptied goals close on their own; a goal still saving keeps what's left ("$1,487.37 still in Couch"
  in the snackbar, with Undo); only a reached goal asks with `MoneyLeftSheet`: "Keep $150 in Couch" (primary; dismissing
  keeps) or "Take $150 out" (marks the goal paid). Once paid the row reads "Paid from Couch" / "$212.63 · Left out of
  budgets" with Remove (Undo pays it again). Lists show the neutral `PaidFromChip` ("Paid from Couch", piggy bank, like
  Split / labels). The reached goal sheet hints at it; deleting a goal with paid purchases says they count again.
- Money set aside in savings goals: the piggy bank (`QsIcons.Savings`, accent) + words in ink ("$1,700.00 set aside";
  accent text would read as a link). Free to spend below $0 uses the warning style with icon and words, like over budget
  (`OverByText`; `maxLines = Int.MAX_VALUE` where the sentence has its own line). Account rows with that line are one line
  taller than the others.
- Goal editor (phase 4): "When" is two `QsFilterChip`s (Day of the month / Paycheck). Picking Paycheck with no payer opens
  `PaycheckPickerSheet` (a `PickerList` of `GoalsRepository.paycheckCandidates`, subtitle from shared `candidate.subtitle()`),
  which replaces the editor until a tap picks one (or it closes); the payer then shows in a `QsSelectField`, with
  "Every [N] paycheck(s)" inline like "On day [N] of the month". Changing the account drops the picked payer (`form.withAccount`).
  "Increase automatically" is a `QsLabeledSwitch`; on, it shows Percent / Dollar amount chips and "By [5] % every [12] months".
  The preview notes under the form (next contribution, increase, projection) come from shared `edited` / `newGoal` + display,
  so they match what the server will do. A percent is typed like money ("2.5" → 250 basis points).
- Savings goals reuse `BudgetProgressRow`: set `done` (check + accent "Goal reached") and the `accessibilityText` /
  `barLabel` / `barState` overrides so TalkBack says "saved", not "of budget". Goals are never categories: keep them
  out of category pickers, rules and spending totals.
- Person colors: `QsColors.person(slot)` (violet, green; from `series`) **only** for the Retirement chart, timeline and the
  squares tying a person to them. Category colors stay `QsColors.category(colorSlot)`.
- The 529 projection chart uses accent only: accent `#2153C4` for its line and markers, accent-soft `#E6ECFA` for its area (one series; never `QsColors.series`).
- Budget bars: `BudgetProgressBar` caps the a11y range at 100% and puts the meaning in
  `stateDescription` ("Over by $39.40, 111% of budget").
- Motion and haptics (`Motion.kt`, `Haptics.kt`): every animation checks `reduceMotion()` (system "Remove animations",
  previews, Paparazzi) and draws its final state then. `QsAnimatedVisibility`, `Modifier.qsAnimateContentSize()`,
  `qsAnimateItem()` (LazyColumn items), `AnimatedRows` / `QsAnimatedListCard` (rows fade and collapse out after Mark
  reviewed / a swipe / Confirm; pass a stable key), `CountUpText` / `countUp()` (Free to spend, goal totals; in-between
  amounts from shared `countUpFrom`), `Modifier.skeletonPulse()` (alpha only, no shimmer). `rememberQsHaptics()`:
  `confirm()` for Mark reviewed, a reviewing swipe, Confirm and a goal reaching its target; `tick()` for filing a category.
- Needs review empty: `CaughtUpState(text)` (check in an accent-soft circle, one sentence). Overview's first load is
  `OverviewSkeleton` (hairline placeholders shaped like its cards) built from `SkeletonBlock`.
- Hide balances (design/privacy-mode/hide-balances.md): masked amounts come from shared display functions with
  `AmountVisibility`; a VM maps each peek group into `Hideable<T>` (`Hideable.of`, `feature/common/AmountPeek.kt`) so a
  masked group never holds real text, and keeps peeks in `AmountPeekController` (one group, timeout, cleared on a pref
  change). The group's one control is `PeekButton` (Eye masked / EyeOff peeked); a screen calls `rememberAmountPeek`
  (masks on ON_STOP, returns the accessibility-scaled duration). Rows that open something keep their click and fold the
  Eye into a TalkBack custom action.
- When an action removes what TalkBack was on, move it with `rememberTalkBackFocus()` (`target(key)` on the places,
  `moveTo(key)`); it does nothing without touch exploration.
- A snackbar that must show while a sheet is open needs a host inside the sheet (`BudgetsRoute` › Bills): the app's is under its window.
- Large text: read `isLargeFontScale()` (≥ 1.3×, `STACK_AT_FONT_SCALE`) to stack rows instead of
  squeezing them; never compare `LocalDensity.current.fontScale` by hand.
- `NavigationRow(amount = "$15.49")`: money a row is about (Upcoming's rows), drawn with `MoneyText` (ink, tabular) before the
  chevron; at `isLargeFontScale()` it moves under the subtitle, left-aligned. `trailing` stays a muted caption for counts and
  values, never money. Catalog: `CatalogAmountRows` (`ds_navigation_row_amount`).
- Lists: `QsListCard(items) { row }` draws the hairlines between rows; use plain `QsListCard { }`
  only for mixed content. Pick-one lists: `PickerList(options: List<PickerOption<T>>, onPick)` (any id
  type: a `YearMonth`, an account id); categories use `CategoryPickerList`, which adds "More
  categories…" / "+ New category". A choice that's taken stays in the list as `OptionRow(enabled = false, trailing = "In use")`
  (lock icon, muted, reason in `subtitle`; `PickerList(takenText, spoken)`). `EmptyState` takes a second, quieter action
  (`secondActionLabel`), and `ExampleChip` tags made-up content. Catalog: `CatalogSetup` (`ds_setup`). A "tap to choose" field is `QsSelectField`; a settings row that
  expands in place is `ExpandableNavigationRow`. Its optional `leading` (a tile, a muted icon) and `supporting`
  (e.g. a `ConnectionStatusText` with `label`) slots replace `icon` / `subtitle` when strings can't draw the header;
  `accessibilityLabel` + `liveRegion` give it one spoken name that's announced when it changes.
  `groupHeading = true` makes it a **group heading** (Accounts' "Cards and loans"; design/account-list-hierarchy/plan.md):
  title in `QsTheme.type.groupTitle` (Space Grotesk 600, 15, below the 17sp `cardTitle` of the section), `heading()` semantics, min-height 52dp
  with 8dp above and below, and at 1.5× the `trailing` count moves under the wrapping title. `groupHeading` exists only
  on `ExpandableNavigationRow` (web: `heading` only with `expanded`). Rule: a group heading is the **top row of its own
  `QsListCard`**; it draws no line itself, the caller draws a full-width `QsDivider()` above every row under it (so none
  under a collapsed one). Related group cards sit 12dp apart under a title on the ground (`cardTitle` + `heading()`, 4dp
  in from the cards' edges), with 24dp above the title and below the section (cards: `AccountsInQualitySpendSection`; the outer 24dp: `AccountsScreen`).
- Connected banks (2+ banks, `AccountsDisplay.banksSummary`): `feature/common/Banks.kt` has `SyncRow` (Overview's
  bank row, also the pinned re-auth rows on both screens; at 1.5× a pinned Fix moves under the text), `BanksStatusLine`
  and `OwnerFixesNote`; Accounts' per-bank body is `ConnectionCardContent` (today's card without its card).
- Bank logos (design/bank-logos/plan.md): `BankLogoTile(logo, BankTileSize.Row /*28dp, 20dp logo*/ | Card /*40dp, 28dp*/)`
  wraps `IconTile` with the plate color from shared `AccountsDisplay.bankLogo`; no logo, still loading or failed → its
  `fallback` (today's icon/tile) in the same footprint, no error ever. Used only in `SyncRow`'s 28dp leading slot (Overview's
  bank rows and the pinned re-auth rows on both screens; text sits 40dp in, so the stacked 1.5× Fix indents 40dp) and in
  Accounts' Connected `ConnectionCardContent` (re-auth keeps the warning tile). Decorative: `contentDescription = null`.
  Images come from `LocalBankLogos` (default `BankLogos.None` = always the fallback; `MainActivity` provides the app's
  `core/images/BankLogoLoader`): its own OkHttp client **without** the auth interceptor (logos are public; our JWT never
  goes there) and a 2 MB disk `Cache` (`cacheDir/bank-logos`, the server's immutable headers do the work), an LRU memory
  cache (24 bitmaps, read synchronously so cached logos show on the first frame), decode sampled toward the tile on IO,
  one in-flight request per URL, failures not cached. URLs resolve against `ApiConfig.baseUrl`. Paparazzi provides a fake
  `BankLogos` with drawn monograms (`BankLogosSnapshotTest`).
- Fonts are bundled in `res/font` (Space Grotesk 600, Inter 400/500/600; OFL, licenses in
  `assets/licenses/`). Amounts use tabular figures (`MoneyText`, `QsTheme.type.amount`).

## DI (Koin)

`QualitySpendApp` starts Koin with `sharedModule` (from `:shared`), `appModule` and
`viewModelsModule`. Add a ViewModel with one line: `viewModelOf(::XViewModel)`. Get it in a Route
with `koinViewModel()`. Tests/previews don't use Koin: they render the stateless Screen.

## Auth

- `AuthManager` is the shared `AuthProvider`. Firebase is used only when
  `android/app/google-services.json` exists (the Gradle plugin is applied conditionally and
  `BuildConfig.FIREBASE_CONFIGURED` is set). Without it, Google/Apple/email explain they aren't set up.
- Debug builds: **Continue as dev user** → `Bearer dev-<name>` and an optional server URL override
  (default `http://10.0.2.2:8080`). The backend must run with `APP_ENV=local DEV_AUTH_ENABLED=true`
  (`APP_ENV` is required; the server refuses `local` on Cloud Run).
- Build types: `debug` (local backend, dev sign-in), `cloud` (debug-signed, `https://qualityspend.web.app`,
  real sign-in only, HTTPS only; same applicationId, so it replaces a debug install) and `release`
  (same API, minified and resource-shrunk, signed with the Play upload key from `~/.qualityspend/upload-keystore.properties`
  when that file exists, else unsigned; `./gradlew :android:app:bundleRelease` makes the `.aab` for Play). `versionCode` is
  the commit count on HEAD (`-PqsVersionCode=<n>` overrides it). The server URL override applies only where dev sign-in is on.
- Release: `./android/dev/upload-play.sh "notes"` builds from HEAD, checks the upload key, uploads and releases to Play's
  internal track (`--check` only proves access; `--help`). No key file: your gcloud login mints a 15-minute Play-scoped
  token for `play-publisher@qualityspend.iam.gserviceaccount.com` (IAM Credentials API). One-time setup: that service
  account in project `qualityspend`, the Google Play Android Developer API enabled, you holding Service Account Token
  Creator on it, and the account invited in Play Console › Users and permissions with release rights to QualitySpend.
  Play installs are signed by Play's key, not the upload key: Firebase and `assetlinks.json` carry the fingerprints of the
  key on an installed APK (`apksigner verify --print-certs` on a pulled `base.apk`); without them Google sign-in fails
  with "[16] Account reauth failed".
- Network: release builds are HTTPS only (`res/xml/network_security_config.xml`). Cleartext to the
  dev backend (`10.0.2.2`, `localhost`) is allowed only by the debug overlay in `src/debug/res/xml/`.
- Every request also sends `X-Time-Zone` (from `:shared`), so the server works out "this month" in
  the user's zone.
- `SessionController` signs out locally when the API reports `Unauthorized`/`DeviceSignedOut`, and
  revokes this device's server session on "Sign out of this device". After `GET /v1/me` succeeds (sign-in and every
  start) it registers the push token (`PushTokenSync.signedIn`); every local sign-out clears the push token store
  before anything else (`PushTokenSync.signedOut`).

## Build, test, snapshots

Run from the repo root (JDK 21; the SDK path comes from `local.properties`):

```bash
./gradlew :android:app:assembleDebug
./gradlew :android:app:installCloud            # the real app (production API) on a connected phone
./gradlew :android:app:testDebugUnitTest       # unit tests (Paparazzi verify is separate)
./gradlew :android:app:recordPaparazziDebug --tests 'com.qualityspend.app.snapshots.<Class>'  # re-record one screen
./gradlew :android:app:verifyPaparazziDebug    # every snapshot must match
```

Compose UI tests on the JVM use Robolectric (`AccountBalanceRowPeekTest`, `GuideSheetTest`). Mark them `@Category(RobolectricTest::class)`:
they run in their own JVM (`testDebugRobolectric`, which `testDebugUnitTest` runs first), since Robolectric and
Paparazzi can't share one.

Snapshots land in `android/app/src/test/snapshots/images/`, named
`com.qualityspend.app.snapshots_<TestClass>_<testMethod>_<name>_<light|dark|font150>.png`.

**Add a snapshot**: in `src/test/java/com/qualityspend/app/snapshots/`, add a test class with
`@get:Rule val paparazzi = phonePaparazzi()` and call
`paparazzi.snap("screen_name", Look.Light) { XScreen(xUiState(fake...), {}) }` for `Look.Light`,
`Look.Dark`, and `Look.LargeFont` once per screen family. Build state from `FakeQualitySpendData`
through the screen's mapper, so screenshots show the brief's November 2026 data.

Re-record only the class whose screen changed, and look at the new `_light` / `_font150` PNGs. A
re-record can rewrite untouched PNGs byte-for-byte differently; `git checkout` those, and
`verifyPaparazziDebug` confirms they still match. Refactors must pass verify without re-recording.

## Versions (why they're not the newest)

Pinned on purpose; don't upgrade without asking (and decline Android Studio's AGP prompt).
**Gradle 8.14.3 + AGP 8.13.2**, **compileSdk/targetSdk 36**, minSdk 26, Kotlin 2.4.21. That pins
Compose BOM **2026.06.01** (UI 1.11.4, Material 3 1.4.0), core-ktx 1.17, activity 1.12, lifecycle
2.10, navigation 2.9.7, and **Paparazzi 2.0.0-alpha05** (alpha05.1+ needs AGP 9). Moving to Gradle 9
+ AGP 9.1+ unlocks compileSdk 37 and the latest AndroidX; AGP 9 also drops the separate
`kotlin-android` plugin (built-in Kotlin). OkHttp is held at **5.4.0** with `strictly` in both
`:shared` and the app (5.5+ needs compileSdk 37).
