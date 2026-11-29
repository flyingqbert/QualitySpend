# Android app architecture

Jetpack Compose, single Activity, on the Kotlin Multiplatform core in `../shared`. Anything that
isn't Android UI (API client, repositories, domain models, money/date formatting, review-queue and
budget display logic) lives in `:shared` so the SwiftUI app reuses it. Read `../shared/CONTRACT.md`
for the repository interfaces.

## Packages (`android/app/src/main/java/com/qualityspend/app/`)

| Package | What's in it |
|---|---|
| `QualitySpendApp`, `MainActivity` | Koin start; the one Activity (edge-to-edge, email-link deep links) |
| `di/` | `appModule` (AuthProvider, DeviceInfo, ApiConfig, app services) and `viewModelsModule` |
| `navigation/` | `Routes.kt` (type-safe routes + the 4 tabs), `AppNavHost`, `AppRoot` (sign-in gate, Scaffold, tab bar, snackbar host), `AppShellViewModel` (review badge) |
| `core/auth/` | `AuthManager` (Firebase + debug dev user; implements shared `AuthProvider`), `FirebaseAuthGateway`, `SessionController` (server session ↔ local sign-out) |
| `core/plaid/` | `rememberPlaidLinkLauncher` (Plaid Link via Activity Result API) |
| `core/settings/`, `core/device/` | DataStore prefs (device id, dev user, server override), device name |
| `ui/designsystem/theme/` | `QsColors` (light/dark), `QsTypography`, `QsShapes`, `QsSpacing`, `QualitySpendTheme`, `QsTheme.*` accessors |
| `ui/designsystem/icons/` | `QsIcons`: the wireframes' stroke icons as ImageVectors |
| `ui/designsystem/components/` | Every reusable piece: buttons, cards, rows, chips, progress, inputs, sheets, states, tab bar, pull-to-refresh |
| `ui/designsystem/catalog/` | Catalog pages of all components (previews + snapshots) |
| `feature/<name>/` | One folder per screen: `XUiState.kt` (state, actions, pure mapper), `XViewModel.kt`, `XScreen.kt` (Route + Screen + previews) |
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
- **One-off events are state** (`message`, `pendingPlaidLink`): the Route reacts in a
  `LaunchedEffect` and clears it with an action (`MessageShown`, `PlaidLaunched`).
- **Optimistic writes** come from the repositories; the VM just calls them and shows
  `ApiResult.Err`'s `error.message` (already user-facing) in the snackbar.
- **Loading / error**: `loading` (nothing cached) → `SkeletonList`; `error` (nothing cached) →
  `ErrorState` with retry; `staleError` (cached data shown) → `InlineErrorBanner` above it.
- **Pull-to-refresh is Sync now**: wrap the scrolling content in `SyncRefreshBox` and call
  `ConnectionsRepository.syncAll()`.
- **Navigation**: screens never see the `NavController`; the Route takes lambdas
  (`onOpenRules: () -> Unit`). Nav args: `savedStateHandle.toRoute<XRoute>()` in the VM.
- **Sheets over screens** when it saves a step (pickers, short forms): `QsBottomSheet`; put the
  body in a separate composable so snapshot tests can render it via `QsSheetContent`.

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
- Budget bars: `BudgetProgressBar` caps the a11y range at 100% and puts the meaning in
  `stateDescription` ("Over by $39.40, 111% of budget").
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
  (default `http://10.0.2.2:8080`). The backend must run with `APP_ENV=local DEV_AUTH_ENABLED=true`.
- `SessionController` signs out locally when the API reports `Unauthorized`/`DeviceSignedOut`, and
  revokes this device's server session on "Sign out of this device".

## Build, test, snapshots

```bash
export ANDROID_HOME=/opt/android-sdk           # or local.properties sdk.dir=...
gradle :android:app:assembleDebug
gradle :android:app:testDebugUnitTest          # unit tests (Paparazzi verify is separate)
gradle :android:app:recordPaparazziDebug       # write snapshots
gradle :android:app:verifyPaparazziDebug       # compare against recorded snapshots
```

Snapshots land in `android/app/src/test/snapshots/images/`, named
`com.qualityspend.app.snapshots_<TestClass>_<testMethod>_<name>_<light|dark|font150>.png`.

**Add a snapshot**: in `src/test/java/com/qualityspend/app/snapshots/`, add a test class with
`@get:Rule val paparazzi = phonePaparazzi()` and call
`paparazzi.snap("screen_name", Look.Light) { XScreen(xUiState(fake...), {}) }` for `Look.Light`,
`Look.Dark`, and `Look.LargeFont` once per screen family. Build state from `FakeQualitySpendData`
through the screen's mapper, so screenshots show the brief's November 2026 data.

In this sandbox, Maven Central intermittently 404s through the egress proxy; the build uses the
retrying local mirror: `gradle -I <scratchpad>/mvnproxy/init.gradle …`. Not needed elsewhere.

## Versions (why they're not the newest)

Only Gradle 8.14.3 is available here, so **AGP 8.13.2** with **compileSdk/targetSdk 36**. That pins
Compose BOM **2026.06.01** (UI 1.11.4, Material 3 1.4.0), core-ktx 1.17, activity 1.12, lifecycle
2.10, navigation 2.9.7, and **Paparazzi 2.0.0-alpha05** (alpha05.1+ needs AGP 9). Moving to Gradle 9
+ AGP 9.1+ unlocks compileSdk 37 and the latest AndroidX; AGP 9 also drops the separate
`kotlin-android` plugin (built-in Kotlin).
