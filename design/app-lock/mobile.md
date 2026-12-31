# App lock (Android and iOS): design plan

Status: AL1 (shared) and AL2 (Android) built, AL3 (iOS) not built (rev 3, passed the design council: SE 9 / UX 9.5 / Arch 9; council fixes are marked **[M-n]**). Frames A–R are in `mobile-mockups.html`. Web is
`web.md`.
Decided by Matt: per-device switch on Accounts, off by default; the system prompt with the phone's own PIN or passcode as
fallback, never our own PIN; locks on cold start and after a short time away; the prompt opens by itself.

## 1. Goal and flows

Someone holding Matt's unlocked phone opens QualitySpend and sees no finances.

| Flow | Steps | Taps |
|---|---|---|
| Open the app, locked | App opens, prompt is already up, touch or look | 0 extra |
| Come back within 1 minute | Nothing | 0 |
| Come back after 1 minute | Prompt is up; the same screen, sheet and typed text are behind it (frame Q) | 0 extra |
| Use the PIN or passcode instead | The prompt's own button, then type | 1 + typing |
| Try again after closing the prompt | **Unlock** | 1 |
| Open from a notification or join link | Prompt, then the target opens | 0 extra |
| Turn on or off | Accounts tab → **App lock** switch → verify | 2 |

**Time away: 1 minute, fixed, no setting.** Copying a code from Messages or checking a receipt costs nothing. If the phone
itself locks, its own lock protects the app too. A setting adds a row and a sheet for a value few people change (Q1).

### What it protects, and what it doesn't
It is a screen in front of the app, not encryption.
- **Stops:** opening the app, reading it in the app switcher, and getting in by signing out and in again (§3.3).
- **Doesn't stop:**
  - Someone who knows the phone's PIN, or picks the phone up within the minute.
  - Notification text in the shade, or a browser signed in to the website on the same phone.
  - Clearing the app's storage, or reinstalling, then signing in with the Google account or email already on the phone. On
    iOS a reinstall would even open signed in, so AL3 closes that part (§6.3) **[M-9]**.
  - Malware or a rooted phone: the Firebase token stays on the device.
  - Plaid Link's own screen in Android's app switcher: that is Plaid's activity, and only `MainActivity` is hidden there.
- **Keystore or Keychain key: not worth it.** Firebase stores its own token, so a key would guard nothing we hold. Background
  Mute and push registration need that token while locked. Android before 11 can't combine a key with PIN fallback either.
- Fingerprints and faces never reach the app, only a yes or no.

## 2. Screens

### 2.1 Accounts › Settings card (frames A, L)
Second row, right under Hide balances (its privacy sibling):
```
┌ QsListCard ──────────────────────────────────────────┐
│ [EyeOff] Hide balances                         (○──) │  unchanged
├──────────────────────────────────────────────────────┤
│ [Lock]   App lock                              (──●) │  QsLabeledSwitch(icon = QsIcons.Lock)
│          Asks for your fingerprint, face or screen   │
│          lock when you open QualitySpend or come     │
│          back after a minute.                        │
├──────────────────────────────────────────────────────┤
│ [Bell]   Notifications                             › │  unchanged
```
- Tapping opens the system prompt (frame B). The switch moves only after it succeeds, both ways. Cancel changes nothing.
- Disabled until the setting has been read, like Hide balances.
- No screen lock on the phone: `QsConfirmDialog` instead of the prompt (frame I); iOS uses `.alert`.

### 2.2 Lock screen (frames C–H, M–O)
New screen `AppLockScreen`, built from existing parts. It has Sign in's layout and scrolls at large text.
```
  56dp top space
  LogoTile
  QualitySpend                     type.brand, heading
  Locked                           type.lead, muted

  (bottom)
  InfoNote(text, QsIcons.Info)     only after a problem, polite live region
  [ Unlock ]                       QsPrimaryButton, Large, full width
```
- The prompt covers the bottom of the screen. **Unlock** has no loading state, so a lost prompt never leaves a dead button.
- No screen lock: **Unlock** becomes **Open Settings** with a `QsTextButton` **Sign out** under it. iOS can't link to
  passcode settings, so there it is one `QsSecondaryButton` **Sign out**.
- Sign out opens the usual confirm **over** the lock screen (frame R) **[M-2]**. Android: the lock screen's own dialog isn't
  registered for hiding (§6.2). iOS: the cover window presents the `.alert`.
- Sign out isn't offered in other states: the phone's PIN always works, and signing in again would ask anyway.
- **Cover** (frames J, K): the same screen without "Locked", note or button, so nothing jumps when it becomes the lock screen.

No new look. `QsDatePickerDialog` only wraps today's date picker (§6.2). On Android `LogoTile` moves from `feature/signin` to
`ui/designsystem/components/Surfaces.kt`, where iOS already has it.

## 3. Behavior

### 3.1 States

| State | What happens |
|---|---|
| Setting not read yet | Plain ground, as `AuthState.Unknown` today. Never a flash of content |
| Locked, our screen in front | Prompt opens once. It opens again by itself only after leaving the app and returning |
| Cancelled or timed out | Lock screen, no message |
| Prompt interrupted by leaving the app | Asked again on return, once (§3.2) **[M-5]** |
| Too many tries | The system moves to the PIN. If it returns an error instead: the lockout note |
| Sensor unavailable, or any other error | "That didn't work" note |
| No fingerprint or face enrolled | The system goes straight to the PIN or passcode |
| Screen lock removed after turning it on | Stays locked with the no-screen-lock note. Rechecked on every return |
| Signed out by the server while locked | Sign in screen with its usual reason |
| Rotation | Same state, one prompt. Not a return |
| Process death, or the app swiped away or closed with Back | Locked. Saved state is restored after unlocking, as today |
| Offline | Works; nothing here uses the network |
| Family role | None; the setting belongs to the phone |

The no-screen-lock state stays closed on purpose. Failing open would silently drop the protection Matt turned on.

### 3.2 Events, clock and asking [M-3, M-5]

| Event | Android | iOS | Effect |
|---|---|---|---|
| `left(now)` | Last of our activities stopped, not a rotation | `didEnterBackground` | Records the time. View is `Covered` |
| `returned(now)` | First of our activities started | `willEnterForeground` | 60 s or more, or a negative time: `Locked`. Less: `Open`. Resets `askWhenActive` to true, except after an answer given while away (below). **Does nothing without a `left` before it** |
| `active()` | `MainActivity` resumed | `didActivate` | Asking is allowed |
| `inactive()` | `MainActivity` paused | `willDeactivate` | Asking isn't allowed. Never locks |
| `closed()` | `MainActivity` destroyed while finishing | n/a (the process ends) | `Locked`, asking cleared |

So Control Center only sends inactive and active and never locks, and a new process is locked because `unlocked` starts false.
`Covered` isn't `Open`: Android can deliver a notification tap (`onNewIntent`) before `onStart`, and it must wait for `returned`.

**Clock:** it ignores date changes and keeps counting while the phone sleeps: Android `SystemClock.elapsedRealtime()`, iOS
`ContinuousClock`. Not Kotlin's `TimeSource.Monotonic`, which stops during sleep on Android.

**When the prompt opens by itself:** `shouldAsk` = `Locked`, active, nothing being asked, and `askWhenActive`. While Plaid's
activity is in front, `MainActivity` isn't resumed, so the prompt waits for it.

**How asking ends.** Each ask has a number; an answer with an old number is ignored. `ask()` takes the next number and resets
`leftWhileAsking` and `staleAskId`.

| Answer | Clears `asking` | Asks again by itself |
|---|---|---|
| Verified | yes, and unlocks | no |
| Cancelled, LockedOut, Failed, NoScreenLock | yes | No, until the next `returned`. If it arrives while away, that one return doesn't count |
| Interrupted (the system closed the prompt) | yes | Only if the app was left while asking. Works whether it arrives before or after `returned` |
| None within 500 ms, for an ask left over from before the return | yes, through `noAnswer` | yes |

- **The 500 ms check is only for a leftover ask [M-5b].** `returned` copies the number of an ask already outstanding into
  `staleAskId`. `active()` starts the timer only if that is set, and `noAnswer(staleAskId)` does nothing if the number has
  changed or the app isn't active; the timer starts again on the next `active()`. A prompt raised by the return itself is never timed, however long the person takes. Rotation never sets it.
- An unanswered or interrupted Turn on or Turn off is dropped, and the switch stays as it was.
- Tapping **Unlock** always starts a new ask. An old prompt is closed first (§6.2).
- Closing the credential screen on API 26–28 also leaves and returns, but reports Cancelled, before or after `returned`, so it can't loop. If a launcher
  tap destroys that screen, Android reports Cancelled (one tap on Unlock) or nothing (asked again after 500 ms).

### 3.3 Sign-out and new accounts [M-4]
- **The switch survives sign-out, and signing in does not unlock.** Otherwise anyone could sign out and tap "Continue with
  Google", which can offer the phone's own account in one tap. After sign-in the prompt opens once.
- A different person signing in on that phone uses the phone's lock too. They can turn App lock off after verifying.
- Signing in on a phone with no screen lock turns App lock off and says so. This is the way out of that state, and it isn't a
  hole: removing a screen lock already takes the PIN.
- **Only a sign-in the person just did counts.** The session restored at every start doesn't, or a removed screen lock would
  open the app. `AppLock.auth` decides: the first known state is a restore; signed out to signed in is a sign-in.

### 3.4 Trips outside the app
There are **no exemptions**: coming back after a minute asks again, and nothing behind the lock is lost.

| Trip | Result |
|---|---|
| Plaid Link | Runs inside our app, so it doesn't count as away |
| Bank app or browser during Link, Android | Over a minute locks. Plaid's own activity stays in front, so Link finishes first, its result is kept, then one prompt on our screen |
| Same, iOS **[M-6]** | Over a minute locks **over Link**: one prompt first, then Link carries on where it was, including the bank's return. The cover is above everything, with no exception for Plaid |
| Google or Apple sign-in, email link | Signed out, so nothing is locked. §3.3 applies after |
| QR scanner, share sheet, phone settings | Counts as away. The sheet and typed code are still there, with the keyboard closed |
| Notification permission prompt | Android: not away. iOS: goes inactive only, and the cover is skipped for our own request |
| The unlock prompt itself | May leave the app on older Android. §3.2 keeps it to one at a time |

### 3.5 Things that arrive while locked
- **Notification taps, Fix connection and join links wait** and open after unlocking, the latest of each kind. Without this,
  Fix connection would open Plaid on top of the lock. A Link token that arrives while not `Open` waits too, on both apps **[M-6]**.
- **Mute, Mute all and Undo keep working without unlocking.** They run in the background and show nothing new.
- **Notification text is unchanged.** The phone's lock screen already gets versions without amounts or names on Android and
  hidden previews on iOS. With the phone unlocked, the shade still shows amounts (Q2).
- Loads and saves in progress continue. A snackbar shown while locked can be missed.

## 4. Copy

Words with a platform variant come from `AppLockText`; the rest are shared as they are.

| Where | Android | iOS |
|---|---|---|
| Switch | App lock | same |
| Switch description | Asks for your fingerprint, face or screen lock when you open QualitySpend or come back after a minute. | Asks for Face ID or your passcode when you open QualitySpend or come back after a minute. ("Touch ID or your passcode"; "your passcode" with neither) |
| Prompt | Unlock QualitySpend · Turn on App lock · Turn off App lock | same, as the reason text |
| Lock screen | QualitySpend · Locked · Unlock | same |
| Lockout note | Too many tries. Tap Unlock and use your screen lock. | …and use your passcode. |
| Failed note | That didn't work. Tap Unlock to try again. | same |
| No-screen-lock note | This phone has no screen lock. Set one in Settings to unlock QualitySpend, or sign out. | This phone has no passcode. Set one in Settings to unlock QualitySpend, or sign out. |
| Its buttons | Open Settings · Sign out | Sign out |
| Sign out confirm | Existing: Sign out of this device? / Your other devices stay signed in. Your bank stays linked. | same |
| Can't turn on, title | Set a screen lock first | Set a passcode first |
| Can't turn on, body | App lock uses this phone's own screen lock, and none is set yet. | App lock uses this phone's own passcode, and none is set yet. Add one in Settings, then turn on App lock. |
| Its buttons | Cancel · Open Settings | OK |
| Snackbar, switch error | Couldn't turn on App lock. Try again. (or "turn off") | same |
| Snackbar, §3.3 | App lock is off because this phone has no screen lock. | …has no passcode. |
| Face ID permission (`NSFaceIDUsageDescription`) | n/a | QualitySpend uses Face ID to unlock the app when App lock is on. |

## 5. Color and accessibility

- Ground, ink, muted and accent (the button) only. Notes are muted text with an icon: no warning or danger color, since
  neither rule covers this. Existing pairs, all ≥ 4.5:1 in light and dark.
- Buttons ≥ 48dp. State is always words, never color alone.
- TalkBack and VoiceOver: the lock screen is announced as "QualitySpend, locked" (pane title; iOS `.screenChanged`). Notes are
  announced once. The switch reads label, description and on/off, and announces the change after verifying.
- Content behind the lock can't be reached by screen reader, keyboard or switch access (§6.2, §6.3).
- 150%: name, note and button wrap and the page scrolls. The switch description wraps under its label (frames H, P).

## 6. Where the logic lives

### 6.1 `shared/` (both apps)
```kotlin
// prefs/AppLockStore.kt. Android: AppPreferences (DataStore). iOS: UserDefaults, same key. Kept at sign-out.
interface AppLockStore {
    val appLock: Flow<Boolean?>            // null until read
    suspend fun setAppLock(on: Boolean)
    companion object { const val PREF_KEY = "app_lock" }
}
class MemoryAppLockStore(initial: Boolean? = false) : AppLockStore

// display/AppLock.kt. Pure and immutable, like DevOptionsUnlock. The app passes the time in. Events: §3.2.
enum class AppLockView { Waiting, SignedOut, Open, Covered, Locked }
enum class AppLockPlace { Active, Inactive, Away }
enum class AppLockAsk { Unlock, TurnOn, TurnOff }
enum class AppLockAnswer { Verified, Cancelled, Interrupted, LockedOut, Failed, NoScreenLock }

data class AppLock(
    val on: Boolean? = null,               // null until read
    val signedIn: Boolean? = null,         // null until auth is known [M-4]
    val unlocked: Boolean = false,         // in memory only, so a new process starts locked
    val place: AppLockPlace = AppLockPlace.Inactive,
    val leftAtMillis: Long? = null,
    val asking: AppLockAsk? = null,
    val askId: Int = 0,
    val leftWhileAsking: Boolean = false,
    val staleAskId: Int? = null,           // set by returned(), cleared by any answer or ask()
    val askWhenActive: Boolean = true,
    val note: AppLockAnswer? = null,
    val switchPrompt: Boolean = false,     // set by ask(TurnOn/TurnOff) until active() or left(), even once answered [M-7]
    val endedAway: Boolean = false,        // the ask ended while away: the next returned() doesn't ask again
    val signInWithoutScreenLock: AppLockMethod? = null,   // sign-in before the setting was read: loaded() turns it off
) {
    val view: AppLockView                  // Waiting while signedIn is null, or signed in and `on` is null
    val shouldAsk: Boolean
    val coversWhenInactive: Boolean        // iOS: on, signed in, Inactive, and not our own TurnOn or TurnOff prompt [M-7]
    fun loaded(on: Boolean): AppLockStep   // a step, because it can settle a sign-in that came first (§3.3)
    // restore or sign-in, decided here; `method` picks the snackbar's words
    fun auth(signedIn: Boolean, hasScreenLock: Boolean, method: AppLockMethod): AppLockStep
    fun left(nowMillis: Long): AppLock
    fun returned(nowMillis: Long): AppLock
    fun active(): AppLock
    fun inactive(): AppLock
    fun closed(): AppLock
    fun ask(ask: AppLockAsk): AppLock      // next askId
    fun answered(askId: Int, answer: AppLockAnswer): AppLockStep   // ignored if nothing is asked or the id is old
    fun noAnswer(askId: Int): AppLock      // only while active
    companion object { const val AWAY_MILLIS = 60_000L; const val LATE_ANSWER_MILLIS = 500L; val Start = AppLock() }
}
/** [save]: write the setting. [snackbar]: show it. [needsScreenLock]: show the "Set a screen lock first" dialog (frame I). */
data class AppLockStep(
    val next: AppLock, val save: Boolean? = null, val snackbar: String? = null, val needsScreenLock: Boolean = false,
)

enum class AppLockMethod { Android, FaceId, TouchId, Passcode }
object AppLockText { /* §4; words that differ by platform take an AppLockMethod */ }
```
`answered` takes no method: its snackbar is the same on both platforms, and the note is stored as an answer and worded by
`AppLockText.note(answer, method)`.

Documented in `CONTRACT.md` › Preferences and Display logic. App lock itself needs no backend or API change. `web.md` W1
(server only) does touch phones: a new device ID with a sign-in older than 10 minutes gets `device_signed_out`, which both apps
already answer by going to Sign in.

### 6.2 Android
**Prompt library: `androidx.biometric:biometric:1.1.0` (stable).** It is already in the app through `credentials:1.6.0`, and so
is `fragment:1.8.9`, so declaring it adds no code and fits compileSdk 36. `MainActivity` changes from `ComponentActivity` to
`FragmentActivity`, which is a subclass.
- 1.4.0 is also stable and works from a `ComponentActivity`, but its metadata asks for compileSdk **36.1**. Revisit it with
  the next SDK bump; only one file would change.

| API | How | Why |
|---|---|---|
| 28+ | `BiometricPrompt`, `BIOMETRIC_WEAK or DEVICE_CREDENTIAL` | `BIOMETRIC_STRONG or DEVICE_CREDENTIAL` is unsupported on 28–29. No key is involved, so weak is enough |
| 26–27 | `KeyguardManager.createConfirmDeviceCredentialIntent` | The library draws an AppCompat dialog here, which crashes under our non-AppCompat theme |

- No negative button text (not allowed with PIN fallback). `setConfirmationRequired(false)`, so a face needs no extra tap.
- "Has a screen lock" is `KeyguardManager.isDeviceSecure`.
- The prompt object is created in `onCreate`, so a rotated activity still gets the answer.
- The library only authenticates while our activity can show it and is silent otherwise, hence `shouldAsk`. `ERROR_CANCELED`
  maps to Interrupted; user, button and timeout codes map to Cancelled **[M-5]**.

**One library prompt at a time [M-5a].** Version 1.1.0 ignores `authenticate` while a prompt is showing, cancels
asynchronously, and has one callback with no number. So `ScreenLockPrompt` keeps `liveId`, the ask the library is working on:
1. `show(id)` with no `liveId`: set it and authenticate.
2. Any final callback belongs to `liveId`: report it with that number, then clear `liveId`.
3. `show(id)` while `liveId` is set: keep `id` as `nextId` (the latest wins) and cancel. Authenticate `nextId` only after the
   old callback arrives, in a new main-loop turn. The old answer carries the old number, so the model ignores it.
4. No callback within 500 ms of the cancel: the library is stuck, so open `nextId` with the credential screen used on API 26–27.
   It bypasses the library, so nobody is locked out. Later asks use it too, until the library reports or the activity is new.

`closed()` clears both numbers. They survive rotation, as the library's own prompt does.

**Pieces** (`core/applock/`, `feature/applock/`):
- `AppLockController`, a Koin single: holds the shared `AppLock`, the store and the clock.
- `ScreenLockPrompt`, an interface with the two implementations above and a fake.
- `AppLifecycle`: counts started activities, so Link counts as us and rotation is ignored.
- `AppLockWindows`: hides and shows the windows.
- `AppLockScreen`: stateless.

**Hiding what's behind.** A cover inside `AppRoot` would sit under open sheets, and Compose doesn't redraw once stopped. So:
- `MainActivity` hosts two `ComposeView`s, the app and the lock screen.
- **Windows [M-1].** Main source opens exactly three: `QsBottomSheet`, `QsConfirmDialog`, and the raw `DatePickerDialog` in
  `TransactionFilterSheets.kt`, which moves into a new thin wrapper, `QsDatePickerDialog` (`Dialogs.kt`, same look). Each calls
  `RegisterAppLockWindow()` inside its content.
  - `AppLockWindowGuardTest` scans `src/main` like `RobolectricCategoryGuardTest`. It fails on `Dialog`, `AlertDialog`,
    `BasicAlertDialog`, `DatePickerDialog`, `TimePickerDialog`, `Popup`, `PopupWindow`, `DropdownMenu`, `ExposedDropdownMenu`,
    `ModalBottomSheet` or a tooltip outside `Dialogs.kt` and `Sheets.kt`, and on one there that doesn't register.
  - ARCHITECTURE rule: open windows only through these wrappers.
- **The lock screen's own dialog [M-2].** The registry comes from a composition local that only the app's `ComposeView`
  provides. The lock screen has none, so its Sign out confirm shows normally.
- `AppLockController` calls `MainActivity.render(AppLock)` synchronously on every change, and `AppLockWindows` hides or shows
  from the view it gets; there is no hiding code in `onStop` or `onStart`.
  - `Covered` (away): every registered window is `INVISIBLE`. The app view is only transparent (alpha 0) under the cover,
    because an invisible child view loses its focus, and within the minute the focus must stay.
  - `Locked` or `Waiting`: the app view is `INVISIBLE` too. `Open`: everything is back at once.
  - `SignedOut` with App lock on: the old screens stay hidden until Sign in has replaced them.
- Composition stays alive, so sheets, scroll position and typed text survive. Invisible views take no touch, focus or
  TalkBack. A window that registers while not `Open` starts hidden.
- **Keyboard [M-8].** On locking, before the lock screen shows, every registered window and the app view clear focus and hide
  the keyboard. Text stays; after unlocking, the field needs a tap (frame Q). Within the minute nothing is cleared.
- `MainScaffold` isn't composed until the first unlock. `session.onSignedIn()` still runs, so a remote sign-out is noticed.
- Back on the lock screen sends the app to the background. It must win over the hidden `NavHost`'s own back handling.

**App switcher, only while App lock is on.** API 33+: `setRecentsScreenshotEnabled(false)`; screenshots still work. API 26–32:
`FLAG_SECURE`, which also blocks screenshots; sheets inherit it.

**Arrivals.** Notification routes and join links stay in their `pending`, and `AppRoot` opens them only once the app is `Open`
(`AppLockController.awaitOpen()`), so Getting started still sees that something waits. `PlaidLinkController` holds the Link
token itself, because several screens launch Link: until `Open` its state reads as still preparing.

### 6.3 iOS
- `LAContext.evaluatePolicy(.deviceOwnerAuthentication)` includes the passcode and handles lockout. A new context each time.
  It is asked only while the scene is active. Each context's reply keeps its own ask number. `systemCancel`, `appCancel` and
  `notInteractive` map to Interrupted, `userCancel` to Cancelled **[M-5]**.
  `NSFaceIDUsageDescription` goes in `project.yml`; without it Face ID crashes.
- `AppLockModel` (`@Observable`) wraps the shared `AppLock`. `ScreenLockPrompting` is a protocol with a fake.
- **Cover: a second `UIWindow` above alert level** in the same scene, so it is over sheets, alerts and Plaid. It exists only
  while App lock is on.
  - It never becomes the key window: `LinkKitOpener` presents from the key window. The opener is called only when `Open`, so
    Link never starts under the cover; a Link already open stays presented and keeps its handler **[M-6]**.
  - While it shows, the app window sets `accessibilityElementsHidden`. When locked, editing ends so the keyboard closes.
- It shows on `willDeactivate`, before the app switcher picture is taken, and goes on `didActivate` if still open.
- **Not for our own prompts [M-7].** Verifying the switch also makes the scene inactive. `coversWhenInactive` is false from
  asking Turn on or Turn off until the scene is active again, even if the answer comes first, so the logo doesn't flash over Accounts. Going to the background still covers.
- `PushCenter`'s own permission request skips the inactive cover, not the background one.
- `MainTabs` isn't built until the first unlock. Router calls from `PushCenter` and invite links wait in `AppLockModel`.
- **Reinstall [M-9].** `AuthManager.init` restores the session from Firebase, which keeps it in the Keychain. That survives
  deleting the app; the switch in UserDefaults doesn't. So on a fresh install, sign out of Firebase before reading `isSignedIn`.
  - **Decide before anything creates `device_id` [M-9a].** `AppContainer.init` creates it right after `AuthManager`, so
    `AppDelegate` decides first, before building the container:

    | `device_id` | Protected data | Then |
    |---|---|---|
    | Present | Either | Not fresh. Build the container now, so background launches with the phone locked are unchanged |
    | Missing | Available | Fresh. Sign out of Firebase, then build |
    | Missing | Unavailable (before the phone's first unlock) | Unknown. Build nothing and create no id; decide on `protectedDataDidBecomeAvailable` |

  - While unknown the window shows plain ground: `delegate.app` is already optional, and becomes observable.
  - Every earlier version writes `device_id` at launch, so an upgrade stays signed in. A backup restore brings it and the switch
    back together.
- iOS 18 has its own "Require Face ID" on any app's icon. Someone who uses both is asked twice (Q3).

## 7. Tests and snapshots

**Shared (`AppLockTest`):**
- 59,999 ms stays open, 60,000 ms locks; negative time locks; a new process is locked. `returned` without `left` changes
  nothing; inactive then active never locks. The view is `Covered`, not `Open`, between `left` and `returned` **[M-3]**.
- Every answer for every ask, including `save`; cancel changes nothing and doesn't ask again until a return.
- `shouldAsk` is false until `active()`. Interrupted before and after `returned` both ask again once; Interrupted without
  leaving doesn't. `noAnswer` recovers a leftover ask; an ask made after `returned` is untouched past 500 ms **[M-5b]**; an old
  `askId` is ignored; Cancelled after a credential screen doesn't loop **[M-5]**.
- Verified after a long PIN entry unlocks.
- Signed-out cold start with the switch on is `SignedOut`. A restored session with no screen lock stays `Locked` and on; a
  sign-in with no screen lock turns it off with the snackbar; sign out then in stays locked **[M-4]**.
- `coversWhenInactive` for each ask, and with the switch off **[M-7]**.
- `AppLockText`: every method, no Android words on iOS.

**Android unit and Robolectric:** `ScreenLockPrompt` over a fake library that behaves like 1.1.0: asking during a live prompt
shows the new one only after the old callback, and that late `ERROR_CANCELED` doesn't clear it; no callback opens the credential
screen **[M-5a]**; store null then value, kept across sign-out; error code to `AppLockAnswer` for every
`BiometricPrompt` error; activity count with Link on top and with rotation; a sheet's window hides and returns with its text;
a window opened while locked starts hidden, the date picker's included; the lock screen's Sign out confirm is visible and works
**[M-2]**; the window guard fails on a planted raw `Popup` **[M-1]**; locking with a focused field clears focus and keeps the text
**[M-8]**; Back on the lock screen doesn't pop the hidden screen; a route delivered through `onNewIntent` before `onStart`, a join
link and a Link token wait, then open once; returning with Link in front doesn't ask until `MainActivity` resumes.

**Paparazzi** (light, dark, 150%): `app_lock_locked`, `app_lock_lockout`, `app_lock_failed`, `app_lock_no_screen_lock`,
`app_lock_sign_out_confirm`, `app_lock_cover`, `accounts_app_lock_on`, `app_lock_needs_screen_lock_dialog`. Re-record the Accounts settings snapshots.

**iOS:** model tests with a fake prompt and clock; the cover window is never key; held routes and a Link token
open once; the confirm is presented by the cover window; all three rows of the fresh-install table, and that the unknown
one creates no `device_id` and signs out later if still missing **[M-9a]**. Snapshots of the same
set in light, dark and AX1, with Face ID, Touch ID and passcode descriptions.

**By hand, because tests can't show it:**
- API 27, 28, 29, 32 and 36, and a real phone: turn on, cancel, lockout, PIN, remove the screen lock. On each, press Home with
  the prompt up and come back within and after a minute; on 27, also tap the launcher icon over the credential screen **[M-5]**.
- Come back after a minute with a sheet open and text typed, then with the date picker open. Record the screen: no frame of
  content and no keyboard.
- App switcher picture, Plaid Link with a bank app, Fix connection from a notification, TalkBack.
- iPhone: Face ID denied, Control Center, app switcher, VoiceOver, no logo flash when switching on, a bank sign-in over a minute,
  delete and reinstall, an upgrade from the previous build, and a restart followed by a push before the first unlock.

## 8. Build phases (each through `/review-council`)

| Phase | Contents | Ships |
|---|---|---|
| AL1 | Shared: `AppLock`, `AppLockText`, `AppLockStore`, tests, CONTRACT | Nothing visible |
| AL2 | Android: all of §6.2, the switch, snapshots, ARCHITECTURE, by-hand list | Play internal |
| AL3 | iOS: all of §6.3 including the reinstall sign-out, snapshots, `ios/README.md` | Waits on G1 |

AL2 stays in one phase: shipping the lock without the window hiding or held links would leave a way around it. Hiding windows
is its riskiest part, so try it on a device first. If a sheet's window misbehaves, the fallback is closing sheets when locking,
which loses typed text.

## 9. Open questions for Matt

1. **1 minute, with no setting?** Recommend yes. "Immediately" would ask after every glance at another app.
2. **Hide amounts in notifications while App lock is on?** Recommend no for now. Android could swap in the lock-screen wording
   easily; iOS would need a server change or an extension. The phone's own settings can hide them today.
3. **Build it on iOS, given iOS 18's own app lock?** Recommend yes, after Android: we support iOS 17, and ours keeps the
   1-minute allowance and matches Android. Skipping AL3 is reasonable if everyone's iPhone has iOS 18 or later.
