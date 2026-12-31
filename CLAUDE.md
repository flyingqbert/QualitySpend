# QualitySpend: notes for Claude Code

Matt's family budgeting app: native Android (Compose) and iOS (SwiftUI, not started) apps plus a website
(Next.js, not started), all on one backend. Purchases come from his BCU Visa through Plaid; he triages,
categorizes, labels and splits them, sets monthly budgets, and writes rules. **Mobile is the quick-review
surface: fewest taps wins.** Matt is a mobile tech lead (native Android/iOS), so talk to him as an engineer.

## Repo layout (one Gradle build at the repo root; open the ROOT folder in Android Studio)
| Folder | What | Docs |
|---|---|---|
| `backend/` | Kotlin + Ktor 3 API, Postgres 16, Flyway migrations (`src/main/resources/db/migration`) | root `README.md` (API table) |
| `shared/` | Kotlin Multiplatform core: API client, repositories, display/formatting, fake data | `shared/CONTRACT.md` |
| `android/app` | Jetpack Compose app (`com.qualityspend.app`) | `android/ARCHITECTURE.md` |
| `ios/` | SwiftUI app (`com.qualityspend.app.dev` until gate G1): I0–I6 built | `ios/README.md`, `ios/PLAN.md` |
| `web/` | Next.js site | `web/PLAN.md` |

Read `android/ARCHITECTURE.md` before UI work and `shared/CONTRACT.md` before touching data flow.
Anything iOS would otherwise duplicate (formatting, budget math, review logic) belongs in `shared/`.

## Local setup (Matt's Mac)
- JDK 21 (Homebrew `openjdk@21`, `JAVA_HOME` set in `~/.zshrc`). Java 8 is also installed; don't use it.
- Postgres 16 via Homebrew (`brew services start postgresql@16`), not Docker. Databases: `qualityspend` and
  `qualityspend_test`, user/password `qualityspend`/`qualityspend`.
- `.env` in the repo root (git-ignored; template `.env.example`): Plaid Sandbox keys, `PLAID_ENV=sandbox`,
  `TOKEN_ENCRYPTION_KEY`, `APP_ENV=local`, `DEV_AUTH_ENABLED=true`. Never print or commit its values.
- Plaid dashboard: Android package `com.qualityspend.app` is registered (required for link tokens).
- **Production is Google Cloud** (deploy/PLAN.md): https://qualityspend.web.app (Firebase Hosting; also https://qspend.channelqdevelopment.com, the address
  people see: legal pages, delete-account) → Cloud Run
  `qualityspend-api` → Cloud SQL `qualityspend-db`. Real data lives only there; local is Sandbox. Ship with
  `./deploy/deploy-backend.sh` and `./deploy/deploy-web.sh` (settings: `./deploy/setup.sh`, alerts: `./deploy/alerts.sh`; runbook: `deploy/README.md`; a deploy or Play upload hangs: `./deploy/diagnose-network.sh`). Never run a local backend
  on production Plaid keys: two servers syncing one bank fight over its cursor.
- Firebase project id `qualityspend`; `android/app/google-services.json` is in place (git-ignored; debug key's
  SHA-1 registered). The debug build also offers **Continue as dev user** (`Authorization: Bearer dev-<name>`).
- The emulator reaches the backend at `http://10.0.2.2:8080` (`BuildConfig.API_BASE_URL`). The `cloud` build type
  (`./gradlew :android:app:installCloud`) is the real app on the production API; it replaces a debug install.

## Commands (run from the repo root)
```bash
./gradlew :backend:run                         # API on :8080; reads .env; runs migrations on start
./backend/dev/sandbox-link.sh                  # link a Plaid Sandbox bank + sync, no app needed
./backend/dev/reset-categories.sh              # LOCAL ONLY: every purchase back to Uncategorized + Needs review

./gradlew :shared:jvmTest :shared:testDebugUnitTest :backend:test     # shared + backend tests
./gradlew :android:app:assembleDebug :android:app:testDebugUnitTest   # app build + unit/snapshot tests
./gradlew :android:app:recordPaparazziDebug --tests 'com.qualityspend.app.snapshots.<Class>'  # re-record one screen
./gradlew :android:app:verifyPaparazziDebug                           # all snapshots must match
./android/dev/upload-play.sh "notes"            # build + publish to Play internal testing (--check: access only)
ios/dev/test.sh                                # iOS unit + snapshot tests (--record to re-record); see ios/README.md
```
Backend tests use the `qualityspend_test` database. Snapshots live in `android/app/src/test/snapshots/images/`;
open the re-recorded `_light` / `_font150` PNGs and look at them before calling UI work done.
Restart the backend after pulling backend changes (new migrations apply on start).

**Emulator auto-deploy:** a Stop hook (`.claude/settings.json`) runs `android/dev/deploy-emulator.sh` after each
Claude turn: if `android/` or `shared/` changed and an emulator is attached, it installs the debug build and
relaunches the app (log: `android/app/build/emulator-deploy.log`; `--force` to redeploy by hand). After UI work,
also check the real screen: `adb exec-out screencap -p > <scratchpad>/emu.png` and look at it.

## Versions are pinned on purpose: don't upgrade without asking
AGP 8.13.2 on Gradle 8.14.3, compileSdk/targetSdk 36, minSdk 26, Kotlin 2.4.21. Newer AndroidX/Compose and
OkHttp 5.5+ need compileSdk 37 / AGP 9 (Gradle 9). OkHttp is held at 5.4.0 with `strictly` in both
`shared` and the app. Decline Android Studio's AGP upgrade prompt. Details: `android/ARCHITECTURE.md` › Versions.

## Rules that matter
- **Plaid access tokens never leave the server**; they're encrypted at rest and stored per user account, so
  linking a bank once shows it on every device. Apps only ever see our JWT.
- Every user-owned query checks ownership (404, not 403, for other people's rows). Hidden accounts are
  filtered in one place: `backend/.../service/Visibility.kt` (`VISIBLE_TRANSACTIONS`; `OVERVIEW_TRANSACTIONS` for
  Overview counts and lists, which also drops accounts with "Count in Overview" off; `SPENDING_TRANSACTIONS` for
  budget and spending totals, which also drops purchases paid from savings); use them in new reads.
- A category picked by hand (`category_source = manual`) is never overwritten by rules or syncs.
- A transaction a rule categorizes (sync, apply-to-past, Run all rules) skips Needs review.
- Errors: `AppError.readMessage` for failed loads/refreshes/syncs, `.message` for failed saves.
- Repositories update optimistically and roll back on failure. On the detail screen, tapping a category only
  files it; "Mark reviewed" marks it reviewed and auto-advances to the next one.
- Money is integer cents everywhere (positive = spent). Card payments/transfers/income are `excluded`.

## Design rules (bar: 9.5/10 from a UI/UX review; current score 9.5)
- Visual language: Space Grotesk 600 headings, Inter body (bundled fonts). Ground `#F6F6F3`, surface
  `#FFFFFF`, ink `#17181A`, muted `#55575C`, hairline `#DADBD6`, accent `#2153C4`, accent-soft `#E6ECFA`,
  warning `#A9480A`/`#FBEBDD` **only** for over budget (including a bill's Left below $0), needs re-auth and Free to spend below $0,
  success `#1E6B45` **only** for Connected and Fully allocated, danger `#B3261E` **only** for
  actions that can't be undone (Delete account: `destructive = true` on `NavigationRow` / `QsPrimaryButton`),
  chart colors (`QsColors.series`, 10 + gray "Other", server-assigned `colorSlot`) **only** for the Budgets spending bar
  and the squares tying rows to it, and for the Retirement chart, timeline and person squares (`QsColors.person(slot)`).
  The 529 projection chart uses accent only: accent `#2153C4` for its line and markers, accent-soft `#E6ECFA` for its area (one series; never `QsColors.series`).
  The Spent card's graph (Overview) is accent only too: line, dot and daily bars accent, area accent-soft; last month is a dashed muted line.
  Bank logos: Plaid's institution logo in full color, on a tile of its `primary_color` at 12% over white (opaque, same in
  light and dark), **only** in the leading tile of bank rows on Overview's banks card (incl. pinned re-auth rows) and
  Accounts' bank cards and pinned rows; never for state (re-auth keeps its warning text, and the warning tile on Accounts'
  card body), never in text, chips, charts or account rows. 1px hairlines, radii 12/8/pill,
  no gradients, no emoji, no heavy shadows. Light and dark themes (≥ 4.5:1 contrast).
- Use the design system in `ui/designsystem/` (rows, chips, `BudgetProgressRow`, `OptionRow`, sheets, buttons
  with `loadingText`); don't hand-roll look-alikes. Status chips: Needs review = accent-soft + dot;
  Pending = dashed border + clock; Split / labels = neutral.
- Never color alone for state; touch targets ≥ 48dp; TalkBack labels on icon buttons and one-stop rows.
- Every screen has Paparazzi snapshots in light, dark and 150% font; layouts must not clip at 1.5×
  (use `isLargeFontScale()` to stack rows).
- Fewest taps: categorize = open row + tap category + Mark reviewed (auto-advance); a suggestion confirms in 1 tap; tapping a
  category saves (no Done buttons); prefer bottom sheets over extra screens.
- The approved wireframes are on the design canvas: https://claude.ai/artifact/8nvmekNWtyFdGQ8o4Sr8bB

## Working with Matt
- Commit straight to `main` (small, descriptive commits) and push, but only after the relevant tests and
  `verifyPaparazziDebug` pass. Don't commit `.env`, `local.properties` or `google-services.json`.
- He prefers concise updates and keeping token use low: read only the files a change touches.

## Open items
- Distribution (decided 2026-12-18): family only, via TestFlight internal testers and Play internal testing; no public listing. Steps: `TODO.md`.
- Terms and Privacy: hosted at `/terms/` and `/privacy/` from `web/src/content/legal/*.md` (edit there, then deploy web);
  Sign in links both (`Legal.kt`, `legal.ts`); a lawyer's read is pending.
- Design polish not yet done: empty "Signed-in devices" row.
- iOS app: I0–I6 built (every Android screen, including the Spent card's graph; one I5 check is open: a real join link, after G1, see the status in `ios/PLAN.md`); I7a done (privacy manifest, `ios/dev/upload.sh` written, not run); next is I7b (`ios/PLAN.md` §7), waiting on the Apple team (Individual → Channel Q LLC conversion pending). Steps that
  lock the app to an Apple team (gates G1–G4, `ios/PLAN.md` §7a) each need Matt's explicit "Are you sure?" yes.
  Must-haves before iOS is done: `ios/PLAN.md` §7b (Sign in with Apple, hidden until G3).
- Bills setup (`design/bills-setup/plan.md`, phases B1–B4): B1 (backend and shared) deployed Dec 20, 2026 (V31). B2 Android
  built. B3 iOS built. B4 web deployed Dec 21, 2026. Edit mode (`design/bills-setup/edit-mode.md`): E-1 (shared, Android)
  and E-2 (iOS) built. The web has it too (B4).
- Push notifications (`design/push-notifications/`, phases N1–N4): N1–N4 built (Accounts › Notifications sheet on Android and iOS); production sends through FCM since Dec 23, 2026 (`PUSH_SENDER=off` is the kill switch); iOS delivery waits on gate G1. Deploy CI (GitHub Actions, deploy/PLAN.md D6) comes later.
- Balance alerts (`design/balance-alerts/plan.md`, P1–P4): E5 Near credit limit (per card, default 90%) and E6 Low balance
  (per checking/savings level, off by default), set in each account's settings sheet. P1 backend/shared + P2 Android deployed
  Dec 27, 2026 (V34, Play 323); P3 iOS built; P4 web (account sheet levels) deployed Dec 27, 2026.
  Custom amounts (`design/balance-alerts/custom-amounts.md`, C1–C4, V35): each alert is a switch plus a typed amount (cards: dollars
  left before the limit), Credit limit has no Save button; deployed Dec 27, 2026 (V35, Play 332, web); iOS built.
- Multi-select on Transactions (`design/multi-select/plan.md`, S1–S3): one category or label for many purchases, with Undo; bulk
  Set category marks reviewed and skips split purchases. Deployed Dec 30, 2026 (backend, web, Play 339); iOS built, waits on G1.
- Account list (`design/account-list-hierarchy/plan.md`): option B, a card per account group on Accounts. Deployed Dec 30, 2026
  (web, Play 347; no backend change); iOS built, waits on G1.
- App lock (`design/app-lock/`): phones `mobile.md` (AL1–AL3): AL1 shared and AL2 Android (Accounts › App lock, off by default; Play 355, Dec 31, 2026) built, AL3 iOS not built. Web `web.md` (W0–W4) designed, not built, except W1 (server: a
  new device id needs a sign-in under 10 minutes old and newer than the latest device sign-out; each device remembers its last sign-out, V36), deployed Dec 31, 2026. W2 starts only after its `browser-headers` log lines are read (`web.md` §8.3).
- Plaid production (real BCU card) uses the free Trial plan; switching to paid Production ends Trial.
- Changing one category's budget for a single month is desktop web only (wireframe 5), on purpose: phone web and
  Android open the category's transactions instead.
- Retirement calculator: done (balances typed or synced, 1–2 people; wireframe v5). Its Overview card sits directly above
  the account card (Matt's call; keep it there) and opens Retirement. Balances from Plaid (linked accounts) are built on every app (R1–R4,
  `design/retirement-balances/plan.md`) and deployed.
