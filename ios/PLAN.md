# QualitySpend iOS: build plan

**Status (2026-12-09): I0–I4 and I6 done, I5 built** (see `README.md`). I2's mappers moved to `shared/display` (TransactionRows,
CategoryOptions, TransactionFilters, SplitText), I3's to `display/OverviewRows`, I4's to `display/BudgetsRows`,
`BillsDisplay`, `CategoriesRows` and `RulesRows`, I5's to `display/AccountsRows` and `FamilyRows`, I6's to
`display/RetirementSheets` and `RetirementWizardDisplay`; Android uses them with
no snapshot change. **I5 check done 2026-12-21:** a Sandbox bank linked end to end from the simulator (link token, Plaid Link, exchange,
sync of 192 transactions, Overview and Transactions filled in). **Still to check for I5:** a real universal join link, which needs a signing team and an associated
domain on the `.dev` app (code, scan and link parsing work without them).
**Parity since I6 (2026-12-11):** the Spent card's graph, a budget row's own month (`Features/Budgets/CategoryTransactions*`),
"See all budgets" always on Spending and Overview's month, and Year in review (`Features/YearReview`) are on iOS too.
**Upcoming expenses (2026-12-11):** Overview's Upcoming card (after Top categories; current month only), the Upcoming
screen and the series sheet with Not recurring + Undo and Bring back (`Features/Upcoming`), all words and states from
shared `UpcomingViews`; refetch on foreground and `NSCalendarDayChanged`; `NavigationRow(amount:)`. Swift doesn't collect `LocalDateTicker`
(a 30-second poll): the models read `clock.today()` on each redraw and on those two events, and the repository's own
ticker still refetches a stale list while the list is watched.
**I7a done (2026-12-21):** `QualitySpend/Resources/PrivacyInfo.xcprivacy` (user defaults CA92.1, file timestamps C617.1 for
Shared's `stat` calls; email, name, user id, device id and financial info, linked, app functionality only, no tracking) and
`ios/dev/upload.sh` (written, not run: stops without G1, and at G2 needs the Team ID typed at a terminal).
Next: I7b, once the Apple team is settled (Matt's Individual → Channel Q LLC conversion is pending with Apple). Built on the §10 recommendations (iOS 17, XcodeGen,
mapper move, TestFlight); say if any should change.

SwiftUI app at **full parity with Android** (`android/ARCHITECTURE.md`), on the Kotlin Multiplatform core in
`../shared` (`shared/CONTRACT.md` › iOS). Same backend, same design rules (root `CLAUDE.md`), same wireframes.
Mobile is the quick-review surface: the tap counts Android guarantees are the bar here too.

Scale: Android's feature code is ~16k lines across 13 screens/areas plus 24 design-system component files.
`:shared` already owns the API client, repositories, fakes, and 20 `display/` files; what iOS must write is UI,
platform services (auth, Plaid, images, QR, prefs), and the per-screen state mappers (`XUiState.kt`, ~2.1k lines
on Android) that aren't in `shared` yet.

## 1. Decisions (proposed; ✱ = needs Matt's call, see §10)

| Decision | Why / consequence |
|---|---|
| SwiftUI, **iOS 17 minimum** ✱ | `@Observable`, `NavigationStack` paths, `.sheet` detents, Swift Charts' scrubbing APIs. iOS 18 would add little we need. |
| Swift 6 language mode, strict concurrency | SKIE flows arrive off the main thread; view models are `@MainActor`, so the compiler catches what `collectAsStateWithLifecycle` hides on Android. |
| **XcodeGen** (`ios/project.yml`, pinned) ✱ | Reviewable text instead of a `.pbxproj`; `xcodegen generate` makes the project (git-ignored). Alternative: a checked-in Xcode project (no tool, noisy diffs). |
| `Shared.xcframework` via a pre-build script | `ios/dev/build-shared.sh` runs `./gradlew :shared:assembleSharedDebugXCFramework` (Gradle's up-to-date check makes it ~free when `shared/` didn't change). Release config builds the release framework. A Gradle run from Xcode can break a running local backend the same way Claude's runs do: restart it after. |
| SPM for Swift deps, exact pins | Firebase iOS (Auth only), GoogleSignIn, Plaid LinkKit, swift-snapshot-testing. Nothing else: Swift Charts, VisionKit, CoreImage, `URLCache` cover charts, QR scan/generate and bank logos. |
| **State mapping moves to `shared`, VMs stay native** | Before each iOS screen, its Android `xUiState(...)` mapper's platform-neutral logic (what shows, ordering, pre-formatted numbers/dates) moves to `shared/display` (or a new `shared/screen/`) with tests; Android then calls it. Swift view models only combine flows and hold sheet/one-off state. No shared Kotlin ViewModels: strings live in each platform's resources, and SKIE-wrapped VMs would fight SwiftUI's observation. |
| Strings localizable from day one | `String(localized: "signin.tagline", defaultValue: "…")`, keys mirroring `strings_<feature>.xml` names (a String Catalog can be generated from them later). Text `shared.display` already words (money, dates, connection titles, error `readMessage`/`message`) is never copied. |
| Design system ported 1:1 | `QsColors` / type / shapes / spacing as Swift tokens from the same hex values; Space Grotesk + Inter bundled and scaled with `UIFontMetrics` so Dynamic Type works. Components keep Android's names (`QsPrimaryButton`, `BudgetProgressRow`, `OptionRow`, `FeatureSheet` …). |
| Native idioms where Android has its own | Tab bar = `TabView`; sheets = `.sheet` with detents (not a hand-rolled bottom sheet); pull-to-refresh = `.refreshable` calling `ConnectionsRepository.syncAll()`; haptics = `sensoryFeedback`. Look and copy match Android; mechanics are iOS's. |
| Build configs mirror Android | **Debug** (local backend `http://localhost:8080` from the simulator, dev sign-in, server override; ATS exception for localhost only), **Cloud** (production API, real sign-in only, HTTPS), **Release** (same, for TestFlight). Debug and Cloud use bundle id `com.qualityspend.app.dev`; only Release uses `com.qualityspend.app`, and it has no team until gate G1 (§7a). |

## 2. Project layout (`ios/`)

```
ios/
  project.yml                 XcodeGen spec (targets, configs, SPM pins, build-shared pre-action)
  dev/build-shared.sh         assemble Shared.xcframework for the current config
  QualitySpend/
    App/                      @main, Koin start, AppRoot (sign-in gate, tabs, toasts), Routes, AppShellModel (review badge)
    Core/Auth/                AuthManager (Firebase + dev user; Swift AuthProvider), SessionController
    Core/Plaid/               PlaidLinkController (link / fix, shared by Overview and Accounts)
    Core/Images/              BankLogoLoader (no-auth URLSession + URLCache + memory cache)
    Core/Family/              JoinRequests, QR scanner (VisionKit), QR image (CoreImage), share sheet
    Core/Settings/            AppPreferences (UserDefaults: device id, dev user, server override, BanksExpandedStore, SpendingGraphStore)
    DesignSystem/Theme|Icons|Components|Catalog
    Features/<Name>/          XModel.swift (@Observable, @MainActor), XScreen.swift (stateless), sheets beside it
    Resources/                fonts, Localizable.xcstrings, Assets (icon, colors)
  QualitySpendTests/          unit tests (models against FakeBackend)
  QualitySpendSnapshotTests/  swift-snapshot-testing: light, dark, large type per screen
```

Screen pattern = Android's: repository `AsyncSequence`s → `XModel` → immutable `XUiState` (mostly built by the
shared mapper) → stateless `XScreen(state:onAction:)`. One `XAction` enum per screen. Screens never see the
navigation path; they get closures.

## 3. Bridging `shared` (the risky part; prove it in I0)

- `startQualitySpend(auth:device:config:)` at launch; `startQualitySpendFake(backend:)` in previews and tests;
  one `SharedRepositories()` per start, injected through the SwiftUI environment.
- Flows: each model runs `for await` loops in a `.task` tied to the view, so collection stops when the view goes
  (Android's lifecycle-aware collect). One helper (`observe(_ flow:, into keyPath:)`) so screens don't hand-roll it.
- `ApiResult` / `AppError`: `switch onEnum(of:)`, exhaustive; a small `AppError` extension gives Swift-side helpers.
- `Money` is a value class (exported as `Long` or boxed by SKIE: check in I0 and wrap once if awkward).
- `SessionRepository.events` → `SessionController` → back to Sign in on `SignedOut`.
- Fake data assumes Android ("Pixel 9 is This device"). Add `FakeQualitySpendData(thisDevice: DevicePlatform)`
  so iOS snapshots show "iPhone · This device".
- Kotlin/Native memory and binary size: measure the release framework in I0 (target < 15 MB added to the IPA).

## 4. Platform services

| Need | iOS piece | Setup outside the repo |
|---|---|---|
| Google sign-in | Firebase Auth + GoogleSignIn SDK | Register the iOS app in Firebase project `qualityspend` → `GoogleService-Info.plist` (git-ignored, like `google-services.json`); URL scheme from its `REVERSED_CLIENT_ID` |
| Sign in with Apple | `AuthenticationServices` → Firebase credential (native only: Firebase's iOS SDK rejects the web flow Android uses) | **Required by App Store review** when Google sign-in is offered. Apple Developer: capability + Services ID; Firebase: enable Apple provider. ⛔ **G1/G3**: on the real bundle id or production users, it locks the team |
| Email link sign-in | Firebase email link + universal link | `apple-app-site-association` served for the link domain (Firebase Hosting; Dynamic Links are gone, so check Firebase's current hosting-domain flow in I1) |
| Join links | Universal link `https://qualityspend.web.app/join?code=…` | AASA file in `web/public/.well-known/` (deploy with `deploy-web.sh`); Associated Domains entitlement. ⛔ **G4** for production; before it, test on a Firebase Hosting preview channel with the `.dev` app (check this works in I5) |
| Plaid Link | LinkKit (SPM), link + update mode | Plaid dashboard: allowed iOS bundle id / redirect URI for OAuth institutions (BCU) |
| QR scan / make | VisionKit `DataScannerViewController` / CoreImage | Camera usage string (Android's Google scanner needed none) |
| Device name | `UIDevice.current.name` (generic "iPhone" on iOS 16+ without the entitlement) | Use model name ("iPhone 16 Pro") like Android uses the model |

## 5. Design system on iOS

- Tokens from the same hex values and the same rules (warning/success/danger/series only where `CLAUDE.md` says),
  light + dark via asset-catalog colors; contrast ≥ 4.5:1 is unchanged.
- **Large type**: Android's bar is 150% font. iOS snapshots use **Dynamic Type AX1** (~165% at body), a slightly
  stricter bar; `isLargeFontScale()` becomes `dynamicTypeSize >= .accessibility1` (stack rows).
- Touch targets ≥ 44pt minimum per HIG, but keep Android's 48 where the layout already allows it, so both apps
  look the same. VoiceOver labels everywhere Android has TalkBack labels; one-stop rows via `.accessibilityElement(children: .combine)`.
- Charts: `BalanceAreaChart` (Retirement, 529) on Swift Charts (`AreaMark` stacked, `chartXSelection` scrubbing);
  the Budgets spending bar is a plain shape (not a chart).
- Catalog screen in Debug (mirrors `ui/designsystem/catalog/`) and its snapshots: the first thing the UX
  reviewer checks.

## 6. Testing and review

- `xcodebuild test` on one fixed simulator (iPhone 17, iOS 27.2: the runtime installed; `ios/dev/test.sh`), so snapshots are stable.
  The iOS 17 minimum is a deployment target; add an iOS 17 runtime later for a smoke run.
- Snapshots: every screen in light, dark, AX1, from `FakeBackend` (Sat, Nov 28, 2026 data); images under
  `ios/QualitySpendSnapshotTests/__Snapshots__/`, committed. Record by env var; verify on every run. iOS's own
  glass tab bar doesn't render in snapshots: snapshot tab screens without it and check the shell on the simulator.
- Unit tests: each `XModel` against `FakeBackend` (optimistic write + rollback via `failNext`, review
  auto-advance, session sign-out).
- Shared mappers moved in §1 get `:shared:jvmTest` coverage, so the logic is tested once for both apps.
- Commands added to `CLAUDE.md` once they exist (`ios/dev/test.sh`, `ios/dev/record.sh <Class>`).
- The review-council `ux-reviewer` agent learns to read iOS snapshots (its prompt points at Paparazzi only today).

## 7. Build phases (each ends with tests + snapshots green, reviewed, committed)

| Phase | Scope | Done when |
|---|---|---|
| **I0 Foundations** | `project.yml`, `build-shared.sh`, Koin start (real + fake), flow-observing helper, theme tokens + fonts, ~6 core components, catalog, snapshot harness, `thisDevice` fake option | Catalog renders from fake data in the simulator; snapshot test passes; Release framework size measured |
| **I1 Auth + shell** | Sign-in screen, dev user + server override (Debug), Google + email link (Apple hidden until ⛔ G3), `SessionController`, 4 tabs with review badge, toasts, `AppError` → messages, Sign in on `SignedOut`/`UpgradeRequired` | Dev user and Google sign in against the local backend; signing out on another device returns iOS to Sign in |
| **I2 Review loop** (the core) | Transactions (filters, needs-review, month), Transaction detail (category tap files, Mark reviewed auto-advances, suggestion 1-tap confirm), New category sheet, labels, Split | Categorize = open row + tap + Mark reviewed, same count as Android; rollback shown on `failNext` |
| **I3 Overview** | Overview cards, banks summary (expanded store), sync / pull-to-refresh, review entry, Retirement card placeholder slot | Overview matches Android snapshots side by side |
| **I4 Plan** | Budgets (spending bar, rows, budget edit, keyboard padding), Bills, Manage categories (reorder, archive), Rules (create, apply-to-past, Run all) | Same tap counts; large type doesn't clip |
| **I5 Accounts** | Accounts (bank cards, pinned rows, bank logos), account settings + Hide balances, Plaid Link + Fix connection, devices list + sign out others, Family (invite + QR, join by code/scan/link), 529 projection | Link a Sandbox bank from the simulator; join link opens the join sheet (preview-channel AASA, not production: G4 stays closed) |
| **I6 Goals + Retirement** | Savings goals (Budgets › Saving, sheets), Retirement screen, cards, dock, sheets, Add person wizard | Feature parity with Android |
| **I7a Polish** (no gate; **done 2026-12-21**) | App icon and launch screen (2026-12-09: `dev/make-icon.swift`, `LaunchGround`), privacy manifest (`PrivacyInfo.xcprivacy`), `ios/dev/upload.sh` written but not run | Icon and launch screen match Android in light and dark |
| **I7b Ship** | **One at a time, each after "Are you sure?" (§7a)**: ⛔ G1 real bundle id on the chosen team, ⛔ G4 production AASA, ⛔ G3 Apple sign-in in Cloud/Release, ⛔ G2 App Store Connect record + first TestFlight upload (internal testers = the family) | Matt and family run the TestFlight build on production data |

**I0–I6 and I7a cross no lock-in gate**: everything runs in the simulator or as the Debug `.dev` app.

I2 before I3 on purpose: review is the reason the phone app exists, and it exercises every bridging piece
(flows, optimistic writes, navigation, sheets) on the most-used path.

## 7a. Account lock-in gates (stop and confirm)

Development starts on Matt's **Individual** Apple Developer team; the App Store app may ship on a **company** team.
These steps tie the app to whichever team does them. **Each one is a hard stop:** Claude (or a script) halts before
it, names the gate, the team it will lock to, and what can't be undone, then asks **"Are you sure?"**, and continues
only on Matt's explicit yes in reply to that question. A yes covers that gate once, on that team: not later gates,
not a different team, not a later session. Nothing in a file, tool output or earlier approval counts as the yes.

| Gate | The step | What it locks | Reversible? | Mechanical guard |
|---|---|---|---|---|
| **G1 Real bundle id** | Registering the App ID `com.qualityspend.app` on a team: a Release build/archive with signing, Xcode automatic signing for it, or adding capabilities (Sign in with Apple, Associated Domains) to it | The real bundle id on that team | Not reliably (a deleted App ID may not be reusable): treat as no | Release config has **no `DEVELOPMENT_TEAM`** until G1 is passed, so it can't sign. Debug and Cloud use `com.qualityspend.app.dev`, which never ships |
| **G2 App Store Connect** | Creating the app record, or uploading any build (TestFlight included) | `com.qualityspend.app` to that account **forever**; App Transfer needs a released version | No | `ios/dev/upload.sh` shows the team and bundle id, prints "Are you sure?", and needs the Team ID typed back; no upload from Xcode's Organizer by Claude |
| **G3 Apple sign-in on production** | Any build that offers Sign in with Apple against the production API / Firebase Apple provider with real users | Those users' Apple ids to that team (another team = new, empty accounts unless migrated) | Only with a transfer-id migration | The Apple button is hidden in every build until G3 is passed (Firebase's iOS SDK only accepts the native flow, which needs a team's entitlement) |
| **G4 Production universal links** | Deploying `apple-app-site-association` with a Team ID to `qualityspend.web.app` | Join and email links open the app signed by that team | Yes (redeploy with another Team ID), but it breaks links for the other team's installs | `deploy-web.sh` asks "Are you sure?" when the AASA file's Team ID changed since the last deploy |

Recommended order: build I0–I6 entirely before any gate (simulator, plus Debug `.dev` on Matt's iPhone). Register
the company account meanwhile (D-U-N-S takes 1–2 weeks). At I7b, decide the team, then pass G1 → G4 → G3 → G2 one by
one. If the company account isn't ready and TestFlight is wanted sooner, pass the gates on the Individual team and
later **convert** that membership to an Organization (same Team ID, so no gate is crossed again), not a new account.

## 7b. Must-haves before iOS is done

Not optional: the iOS app isn't finished until each is checked off.

- [ ] **Sign in with Apple button** (⛔ gate G3). Native flow: Sign in with Apple capability on the shipping team,
  `ASAuthorizationController` with a hashed nonce → Firebase `OAuthProvider.appleCredential` → `Auth.signIn`.
  Restore `showApple` in `SignInModel` and the real body of `FirebaseAuthGateway.signInWithApple()`. Required by App
  Review whenever Google sign-in is offered, so it lands before G2. Check that an Android Apple user signs in to the
  same QualitySpend account on iOS (same Firebase project, same team's Apple ids).

## 8. Shared-side work this plan creates

- Move per-screen mapper logic into `shared` before each phase (I2: transactions/detail/split; I3: overview;
  I4: budgets/bills/categories/rules; I5: accounts/family/529; I6: goals/retirement). Android behavior must not
  change: `verifyPaparazziDebug` passes without re-recording.
- `FakeQualitySpendData(thisDevice:)`.
- An `iosSimulatorArm64Test` run of `:shared` tests (catches Kotlin/Native-only issues like the `NAME_MAX` clash).
- Backend: none expected (`X-Client-Platform: ios` already exists). If `UpgradeRequired` should gate iOS
  separately, the server's minimum version needs a per-platform value.

## 9. Not in this plan

Push notifications (not built on Android either), iPad layouts (runs as a scaled iPhone app), widgets, Watch,
App Store public listing (TestFlight is enough for an invite-only family app).

## 10. Open questions for Matt

1. **iOS minimum**: 17 (recommended) or 18?
2. **Project file**: XcodeGen (recommended) or a checked-in Xcode project?
3. **Apple Developer Program** (decided): develop on Matt's Individual team; a company team may come later. Bundle id
   `com.qualityspend.app` (matches Android) for Release only, `com.qualityspend.app.dev` before that. Which team
   ships is decided at I7b, at the lock-in gates (§7a), each confirmed by hand.
4. **Mapper move**: OK to refactor Android's `xUiState` mappers into `shared` as each iOS phase starts (recommended),
   or should iOS port them in Swift (faster to start, logic written twice)?
5. **Distribution** (decided 2026-12-18): TestFlight internal testers only (the family), no App Store listing.
