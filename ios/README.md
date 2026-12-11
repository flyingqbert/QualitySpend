# iOS app

SwiftUI app on the Kotlin Multiplatform core in `../shared` (`shared/CONTRACT.md` › iOS). Plan and phases:
[PLAN.md](PLAN.md). Done: I0–I6 (two I5 checks are open; see the plan's status).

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

## Layout

| Folder | What |
|---|---|
| `QualitySpend/App` | `@main`, `AppContainer` (wiring: prefs, auth, Koin start, repositories, toasts), `AppRoot` (sign-in gate), `MainTabs`, `AppShellModel` (badges) |
| `QualitySpend/Core/Auth` | `AuthManager` (state; `TokenSource` is the shared `AuthProvider`), `FirebaseAuthGateway`, `SessionController` |
| `QualitySpend/Core/Settings` | `AppConfig` (Info.plist build settings), `AppPreferences` (UserDefaults) |
| `QualitySpend/Core/Shared` | Swift helpers over SKIE (`SkieSwiftStateFlow.observe`, `AppError.endsSession`); `Observers` (tasks that live as long as a pushed screen's model) |
| `QualitySpend/DesignSystem` | `Theme` (QsColors, QsType, spacing/radii, QsIcon), `Components`, `Catalog` |
| `QualitySpend/Features/Common` | Pieces two features share (`SpentGraph`, its gear, picker and saved choice) |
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
