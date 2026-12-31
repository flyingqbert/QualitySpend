# App lock on the web

The website's half of "fingerprint at launch". The phones are in `mobile.md`. Mockups: `web-mockups.html` (frame letters below). Status: plan, not built. Rev 3, passed the design council (SE 9 / UX 9 / Arch 9); council fixes marked [M-n]. Dec 31, 2026.

**Short answer.** Yes, the web can ask for a fingerprint. Browsers offer it through **passkeys** (Touch ID, Face ID, Windows Hello, or a phone). A lock that lives only in the page is a curtain: anyone who opens the developer tools, or copies the session, walks around it. So the recommendation is a lock **our server checks**: while a browser is locked, the API answers nothing but "unlock", "sign out" and "is it locked?". It stops people at the browser, developer tools included. It doesn't stop someone who can sign in as you afresh **and** calls our API from a program outside the browser (§1.3).

**Decisions in short**
- **App lock**, a switch per browser in Accounts, off by default, same name as the phones. Locks after 5 minutes without activity.
- Unlock is 1 click and a touch. The passkey is verified by the server, which then sets a cookie that page scripts can't read.
- Once you have a passkey, every **new** sign-in from a browser asks for it too. Without this, "Sign out", then "Continue with Google" (already signed in on that computer) would be a way past the lock.
- Locking removes loaded data from the page and memory, not just from view. Half-typed edits are kept in memory and come back (§5.5).
- **Phase W1 is a small server fix worth shipping first, whatever you decide about the rest** (§1.2): today, signing out a stolen browser can be undone by the thief.

---

## 1. What protects against what

### 1.1 Options

"At the computer" = someone at your unlocked, unattended computer. "Token" = Firebase refresh token copied out of the browser. "Script" = hostile JavaScript running in our page (XSS). "Laptop" = stolen while it's locked or off, with disk encryption on, the operating system already protects everything; stolen while unlocked, it's the first column.

| Option | At the computer | Token | Script | Cost | What stays exposed |
|---|---|---|---|---|---|
| **A. Idle lock, page only**, no passkey | A glance only; no real way to unlock safely | No | No | Small (web) | Everything, to anyone who reloads or edits storage |
| **B. Passkey checked in the page** | Stops a casual visitor, not someone with developer tools | No | No | Medium (web) | The API still answers; the check is one line to skip |
| **C. Passkey checked by our server** (recommended) | **Yes in the browser**, developer tools included, once locked. **No** against someone who signs in afresh (one click if Google is signed in) and moves that token to a program outside the browser [M-1] | **Yes for an old session**, with W1: the copy lacks the unlock cookie. **No for a token from a sign-in under 10 minutes old**, used outside the browser | **Partly**: nothing while locked; while you're using the page it can act as you | Medium to large (server and web) | The 5 minutes before it locks; a script while unlocked; §1.3 |
| **D. Session-only sign-in, or sign-out after fewer idle days** | Only after the browser closes | No (a copied token keeps itself active) | No | Small | Firebase's session mode is per tab, so each new tab signs in again. Too annoying for what it buys |
| **E. Sign in again with Firebase to unlock** | Weak: with Google already signed in on that computer it's one click, and an email link lands in the open mail app | No, unless the server checks it | No | Medium | Unlocking proves "this computer", not "this person" |
| **F. 2-Step Verification on your Google / Apple account** | No | No | No | **None, no code** | Protects the sign-in itself from a stolen password. Do it anyway |
| **G. Identity Platform MFA** (code at sign-in) | No: sessions already signed in don't ask | No | No | Medium, plus a Firebase Auth upgrade | Same as F, and one more code to type |

**If we build a lock, build C**, with F and the operating system's own lock. Whether to build one at all is question 1. B costs most of C's web work and would be thrown away, so it isn't phase 1.

**W0, no code, do today:** require the password or Touch ID when the Mac's screen turns off; turn on 2-Step Verification for each family member's Google or Apple account; keep disk encryption on. The screen lock protects everything on the computer, not only this site.

### 1.2 The gap found while designing (W1)

`UserService.touchDevice` admits any device ID it hasn't seen, however old the sign-in. The device ID is chosen by the caller. So after you sign out a stolen browser, a thief holding its refresh token can send a **new** device ID and is back in. It would defeat App lock the same way.

**Fix:** an unknown device ID is admitted only if the token's `auth_time` is at most 10 minutes old. Refreshing a token doesn't change `auth_time`, so an old session can't invent devices; a real sign-in is always fresh. A refusal is the existing 401 `device_signed_out`, which every client already handles by going to Sign in.

**Built and deployed Dec 31, 2026.** The sign-in must also be newer than the person's latest device sign-out, so a session signed out within its first 10 minutes stays out too. And each device remembers its last sign-out (V36, `devices.last_signed_out_at`): signing in again on that browser no longer lets a copy of the old session, with the same device ID, back in.

- **Effect on current apps:** none for signed-in devices. A phone that keeps its Firebase session but gets a new device ID (an iOS reinstall can do this) signs in once more.
- **It also logs** whether `Origin` and `Sec-Fetch-Site` arrived (yes/no, never the values), for §8.3: one `browser-headers` line per platform, browser, read or write, and combination, once per server instance.
- **Local dev users** have no `auth_time`; they're exempt, only when `isDevUser`.

### 1.3 Honest limits of C

- **Token and device ID sit side by side** in the browser's storage. One script, or one copy of the browser profile, takes both. They count as one secret, not two. What C adds is the passkey, which can't be copied by a script, and a cookie the script can't read.
- **A script in an unlocked page** can call the API through that page until it locks (12 hours at most). The strict CSP stays the defense there. App lock is not an XSS fix.
- **Malware on the computer**, or a hostile browser extension, can read the page while you use it.
- **A fresh sign-in used outside the browser gets in** [M-1]. At the computer: Sign out, Continue with Google, copy the new token into a script or `curl`, and claim to be a phone. The server can't tell that from a real phone. In the browser itself this fails, because the server treats browser requests as web whatever they claim (§8.3). F doesn't help here if Google is already signed in on that computer; only the computer's own lock does. The session shows in Signed-in devices.
- **Older Safari's console** has the same gap for reading only: it sends neither browser header on a GET (§8.3).
- **A script running at the moment you touch the reader** can spend that touch on something else, such as adding a passkey of its own. It would show in the Passkeys list.
- **Up to 5 minutes** after you walk away, it's open. **Lock now** closes that.
- **After a laptop wakes**, the last picture of the page can show for a moment before the page's code runs. The API is already locked by then.
- **Some password managers** hold passkeys and decide themselves when to ask for a fingerprint.

---

## 2. Flows and click counts

A "touch" is the fingerprint, face or PIN in the browser's own window, which on some systems adds a click of its own.

| Flow | Clicks |
|---|---|
| Turn on (from Accounts) | **1 + touch** |
| Unlock | **1 + touch** (or Enter + touch: Unlock has focus) |
| Unlock with other tabs open | the same, **once for all tabs** |
| Lock now, desktop / phone web | **1** (sidebar) / **2** (Accounts, Lock now) |
| Stay when it's about to lock | **0** (move the mouse or press a key) |
| Sign in on a new browser, once a passkey exists | today's sign-in **+ 1 + touch** |
| Turn off in this browser | **1 + touch** |
| Add a passkey when you have one [M-3] | **3 + 2 touches** (Passkeys, Add a passkey, touch, Create passkey, touch) |
| Unlock with a phone, then add one for this computer [M-8] | unlock **+ 1 + touch**, once; or **1** (Not now), once |
| Remove a passkey | **3 + touch** (Passkeys, Remove, confirm) |
| Sign out from the lock screen | **2** |

The browser prompt never opens by itself: several tabs would each open one, Safari wants a click first, and a surprise prompt teaches people to approve without reading.

---

## 3. Screens

No new design-system component. One new screen, `features/applock/LockScreen.tsx`, built from existing parts.

### 3.1 Accounts › Settings (frames A, B; phone J, K)

In the existing Settings `ListCard`, right under Hide balances:

```
[EyeOff] Hide balances                                   ( )
[Lock]   App lock                                        (•)   LabeledSwitch, icon "Lock"
         Locks QualitySpend in this browser after 5
         minutes without activity. Unlock with your
         fingerprint, face or PIN.                             [M-7]
[Person] Passkeys                                      2  ›    NavigationRow, only when ≥ 1 exists
[People] Family …
```

- **Switch on, no passkey yet:** the browser's "create a passkey" window opens. On success: on, and a toast. The switch stays where it was until the server confirms (not optimistic: a lock that isn't on must not look on). While waiting it's disabled.
- **Switch on, a passkey exists:** asks for it; no second one is made.
- **Switch off:** asks for the passkey, so someone at an open page can't turn it off.
- **Signed-in devices' last card** gets a **Lock now** `NavigationRow` (icon Lock, no chevron) above "Sign out of this device", while App lock is on.
- **Sidebar foot** (desktop, expanded): a "Lock now" button in the style of the Shortcuts link, under it. Also a "Lock now" command in the palette. No single-key shortcut.

### 3.2 Lock screen (C, D; phone L to P)

Takes the place of the whole app, in Sign in's layout (`SignInScreen.module.css`: a 26rem column, centered from 640px).

```
QualitySpend                               brand line, as on /delete-account/
Locked                                     h1
Signed in as matt@example.com              muted
┌ Card ─────────────────────────────────┐
│ [error or offline line]               │  InfoNote tone="error", in a role="alert" slot
│ [Unlock  Unlock                     ] │  Button primary large fullWidth, loadingText
│        Can't use your passkey?        │  Button text
│               Sign out                │  Button text, muted
└───────────────────────────────────────┘
```

The email comes from Firebase in the browser, not the API. It's there because two people may share a computer.

**New browser** (E): same screen, h1 "One more step", line "Use your passkey to finish signing in as matt@example.com."

**No passkey support here** (W) [M-10]: in place of Unlock, an `InfoNote` (Lock icon): "This browser can't use passkeys. Open QualitySpend in another browser." The help button and Sign out stay. Focus goes to the h1 (`tabIndex -1`), since there's no Unlock. It happens when someone with a passkey signs in on an old or in-app browser.

**After unlocking with another device** (V) [M-8]: the same layout, before the app opens. h1 "Add a passkey on this computer?", line "Next time you won't need another device to unlock here.", primary **Add passkey**, text **Not now**. Shown when the browser reports `authenticatorAttachment: "cross-platform"` and has a built-in authenticator. Not now is remembered in this browser, so it asks once. On a phone or tablet the word is "device", not "computer". The new passkey needs no second QR scan (§8.2).

### 3.3 Passkeys sheet (F; phone Q)

`Sheet` variant `dialog`, a bottom sheet on phones. A `ListCard` with the device rows' layout (`deviceRow`): name, "Added Dec 31 · used today", and a small **Remove** button. Under it `InfoNote` (Info): "Add one on each computer you use, so losing one doesn't lock you out." Footer: secondary Button **Add a passkey** (icon Plus), which asks for an existing passkey first.

**Adding, step 2** (X) [M-3]: once that passkey is accepted, the sheet's footer becomes a primary **Create passkey** under the line "Checked. Now create the new passkey on this device." The second click is deliberate: Safari allows one prompt per click, so all browsers get the same two steps. Closing the sheet drops the step. If this device already has one of your passkeys: "This device already has a passkey."

### 3.4 "Can't use your passkey?" sheet (G)

`Sheet` with three short paragraphs and no action that weakens the lock (§5.7). On a browser without passkey support, the first paragraph is left out: there's no Unlock to choose. [M-10]

### 3.5 About to lock (H)

At 4:30 without activity, the existing toast: "Locking in 30 seconds." with **Stay**, `duration` 30 s. Any mouse, key, touch or scroll in any tab dismisses it. Nobody sees it on a sleeping laptop or a hidden tab, so typed edits don't depend on it (§5.5). This is also what WCAG 2.2.1 asks of a time limit.

---

## 4. States

| State | What shows |
|---|---|
| First paint, lock known to be on | Lock screen's layout with `Spinner` "Checking…" in the card; never app content or the skeleton |
| Locked | Frame C |
| Unlocking | Button loading, "Waiting for your passkey…" |
| Browser window cancelled or timed out | Back to Locked, no error (it was their choice) |
| Passkey refused by the server | Error line "That didn't work. Choose Unlock to try again." |
| Too many tries | "Too many tries. Wait a moment and try again." |
| Offline, or server unreachable | "You're offline. Connect to unlock." / "Couldn't unlock. Try again." Unlock stays pressable and retries |
| Signed out from elsewhere while locked | Existing path: Sign in with "This device was signed out." |
| No passkey support in this browser | Switch disabled, `note` (Lock icon): "This browser can't use passkeys." (R) |
| Locked, and this browser can't use passkeys | Note in place of Unlock (W) [M-10] |
| Locked, on the other address without support for it | Link "Open qualityspend.web.app" in place of Unlock |
| A save didn't finish before the lock | Toast after unlocking (Y) [M-5] |
| No fingerprint reader or Windows Hello | Switch works; the browser offers a phone (QR code) or a security key |
| Turning on failed | Toast; the switch stays off |
| Passkeys sheet loading / failed | `SkeletonList` / `ErrorState` with `readMessage` |
| Family member | The same. Passkeys and the switch are each person's own; the owner can't see or set a member's |
| 150% text | Buttons grow and wrap; device-style rows drop the button under the text; the column scrolls (I, P) |

---

## 5. How it behaves

### 5.1 Which address the passkey belongs to
A passkey is tied to one hostname (the RP ID). The app runs on two, and invites and Plaid's return both use `qualityspend.web.app`.
- **RP ID: `qualityspend.web.app`** in production, `localhost` in local dev. From server config (`WEBAUTHN_RP_ID`, `WEBAUTHN_ORIGINS`), never from the client. **This is lasting:** changing it later orphans every passkey.
- **The other host** works through Related Origin Requests: a static `/.well-known/webauthn` file listing both origins (`{"origins": [...]}`), served as `application/json` with a header rule in `web/hosting/firebase.base.json` like `assetlinks.json`. A future domain is added to that list.
- **Why not `qspend.channelqdevelopment.com`,** the address people see and one you own outright? Because invites, Plaid's return and deploys all use web.app, so that's where sessions are, and passkeys there work in every browser without the related-origins feature. Choose qspend only if the app itself moves there first, with invites and Plaid.
- Where the browser doesn't support this (feature-detect `relatedOrigins`; Chrome 128+ and Safari 18+ do, check Firefox at build), qspend shows "App lock works at qualityspend.web.app." as the switch's note, and as a link on the lock screen in place of Unlock.
- Each host is its own browser to us (separate sign-in and device), so each has its own switch.

### 5.2 When it locks
- **Client:** 5 minutes with no pointer, key, touch or scroll in any QualitySpend tab, whether visible or not. Checked every 15 s and on `visibilitychange`, `focus` and `pageshow`, comparing wall-clock times, because timers stop while a laptop sleeps.
- **Server, which decides:** while there's activity, the client calls `touch` at most once a minute. The unlock ends 6 minutes after the last `touch` (5 plus that minute), or 12 hours after unlocking. Background refetches don't extend it. So a sleeping, crashed or closed browser locks itself.
- **On open:** the unlock cookie has no expiry date, so most browsers drop it on quit. Chrome set to "continue where you left off" may keep it, and then reopening within the window goes straight in. A plain reload doesn't ask.

### 5.3 Several tabs
A `BroadcastChannel("qs-app-lock")` carries `activity` (at most every 10 s), `locked` and `unlocked`. One tab locking locks all; one unlocking makes the others ask the server and return to their own page. The cookie is shared, so the server sees one state. A tab that was frozen and missed a message asks on becoming visible.

### 5.4 Data behind the lock
`AppLockGate` sits inside `SessionProvider` and **above** `ToastProvider` and `PlaidLinkProvider`, and renders the lock screen **instead of** its children on `(app)` routes and `/plaid/oauth/`. Public pages are never gated.

On lock, in order:
1. Render the lock screen and tell the other tabs. Rows, sheets, menus and toasts leave the DOM.
2. Close Plaid Link (§5.6).
3. Cancel reads. `Providers` swaps in a new `QueryClient` and clears the old one, so a late callback or rollback writes to a cache nobody reads, and can't put data back. Reset the module-level savers in `data/connections.ts` (`accountWrites`, `plan529Saves`), which keep values too.
4. **Let writes finish** [M-5]: those already sent or queued get up to 3 seconds, then are aborted and the queues dropped. The screen is covered meanwhile.
5. Clear the old client again, then call `lock`.

**If a save was lost** [M-5]: any write that failed, was aborted, or got 423 (the server had already locked) sets a flag in memory. After unlocking, the app loads fresh data and one toast says "Your last change may not have been saved. Check it before going on." "May", because an aborted request can still have reached the server. Writes are never resent automatically.

The URL stays, so unlocking returns to the same page. `document.title` is "Locked · QualitySpend". A `localStorage` hint (`qs.appLock` = on) only avoids a flash of the loading shell. Deleting it gains nothing: the first API call answers 423.

### 5.5 Unsaved edits [M-6]
Ships with the lock, for every way of locking: idle, sleep, Lock now, the 12-hour cap. Most edits save as you make them; these editors hold typing until Save, and keep it:

| Editor | Kept | After unlocking |
|---|---|---|
| Split | Lines and amounts | Reopens on that purchase |
| Rule, goal | All fields | The sheet or panel reopens |
| Bill: amount, name, new label, add a bill | The typed text | The sheet reopens on that bill |
| Add a person | All steps | The page reopens at that step |
| Purchase note, new label | The typed text | Shown in the detail again |

- **How:** `useLockDraft(kind, id, value)` in each editor writes to one in-memory store above the gate. Each entry also says what to reopen, since the URL doesn't cover sheets; the host screen reads it when it mounts and opens the editor with the draft. Toast: "Your unsaved changes are still here." If the lost-save toast is due, only that one shows.
- **If the thing is gone** (deleted on a phone meanwhile): the draft is dropped, "That was removed, so your changes couldn't be kept." If it changed, the editor's normal checks apply, such as split lines adding up.
- **Dropped on** save, cancel, sign-out, a different person, reload or closing the tab. Never in storage or on the server.
- **Not kept:** search text, and single amounts typed into budget, goal-entry or retirement fields. One value to retype.
- **The trade:** what was typed, plus the ID of what it's about, stays readable to someone with developer tools at the locked computer. Nothing loaded from the server does. The alternative, never locking over an open editor, would leave the whole app open instead.

### 5.6 Plaid
- **Link open on the page:** its frame hides activity from us, so while `busy` the client keeps touching, for 15 minutes at most. Then it locks.
- **Locking must close Link** [M-4]. Its frame is Plaid's own, outside React, and `PlaidLinkProvider` has no cleanup on unmount, so today it would stay on top of the lock screen. Add `closeForLock()`, called by the lock and on unmount: mark the flow done first (so `onExit` and `onSuccess` are ignored), then `handler.exit({ force: true })`, `handler.destroy()`, and reset `active`, `busy` and `preparing`. It must **not** go through `settle()`, whose `clearLink()` deletes the entry an OAuth return needs. After unlocking they start Link again, which overwrites that entry.
- **Link finished, exchange still sending:** a write like any other (§5.4). The bank appears after unlocking if it got through.
- **Bank's own page and back:** if that took over 6 minutes, `/plaid/oauth/` shows the lock screen first; `resume` waits for the unlock. Signing out still clears the entry. A `SameSite=Strict` cookie is fine here: the API calls come from our own page.

### 5.7 Lost passkey
In order, none of them a way around the lock in a browser:
1. **Another passkey**: one synced by iCloud Keychain or Google Password Manager, or on a phone, through the browser's QR code. The phone must already hold a passkey for this site; being signed in to our phone app isn't enough. [M-9]
2. **The phone app** keeps working, so nobody loses access to the budget.
3. **Matt resets it** with `deploy/reset-app-lock.sh <email>` after talking to the person. It needs his Google Cloud access, deletes that person's passkeys and signs out their browsers.

Signing in again is **not** recovery (that would be option E). No emailed codes: the mail app is open on the same computer. If the app ever goes public, this needs a self-service reset with a waiting period and an alert; not designed here.

### 5.8 Sign out while locked
Allowed: it only gives access up. Same confirm as today, then `DELETE /v1/devices/{self}`, Firebase sign-out, clear everything. Offline, the browser still signs out locally; the server's row stays locked. Signing back in from a browser needs the passkey.

---

## 6. Copy

| Where | Text |
|---|---|
| Switch | App lock |
| Description [M-7] | Locks QualitySpend in this browser after 5 minutes without activity. Unlock with your fingerprint, face or PIN. |
| Off, but passkeys exist: description | Off in this browser. New browsers still ask for your passkey when you sign in. |
| Turned on (toast) | App lock is on in this browser. Other browsers you're signed in to aren't locked. |
| Turned off (toast) | App lock is off in this browser. |
| Couldn't turn on / off (toast) | Couldn't turn on App lock. Try again. / Couldn't turn off App lock. Try again. |
| Notes on the disabled switch | This browser can't use passkeys. / App lock works at qualityspend.web.app. |
| Rows | Passkeys · Lock now |
| Lock screen | QualitySpend / Locked / Signed in as {email} / Unlock / Can't use your passkey? / Sign out |
| New browser | One more step / Use your passkey to finish signing in as {email}. |
| Progress | Checking… / Waiting for your passkey… |
| Errors | That didn't work. Choose Unlock to try again. / You're offline. Connect to unlock. / Couldn't unlock. Try again. / Too many tries. Wait a moment and try again. |
| About to lock (toast) | Locking in 30 seconds. **Stay** |
| Locked, no passkey support [M-10] | This browser can't use passkeys. Open QualitySpend in another browser. |
| Locked, other address | Open qualityspend.web.app |
| After unlocking with another device [M-8] | Add a passkey on this computer? / Next time you won't need another device to unlock here. / Add passkey / Not now |
| Adding, step 2 [M-3] | Checked. Now create the new passkey on this device. / Create passkey |
| Passkey added / already there / failed (toasts) | Passkey added. / This device already has a passkey. / Couldn't add the passkey. Try again. |
| Save lost (toast) [M-5] | Your last change may not have been saved. Check it before going on. |
| Drafts kept / dropped (toasts) [M-6] | Your unsaved changes are still here. / That was removed, so your changes couldn't be kept. |
| Sign out confirm | Sign out of this device? / You'll need your passkey to sign in here again. / Sign out |
| Passkeys sheet | Passkeys / Added {date} · used {date} / Remove / Add a passkey |
| Passkeys note | Add one on each computer you use, so losing one doesn't lock you out. |
| Remove confirm | Remove this passkey? / It won't unlock QualitySpend anymore. You may also want to delete it from your password manager. / Remove |
| Remove the last one | Remove your last passkey? / This turns off App lock in every browser. / Remove |
| Help sheet | Can't use your passkey? / **If your phone has your passkey:** choose Unlock, then pick the option for a phone or another device, and scan the code. / **Use another computer.** QualitySpend still opens where your passkey works, and in the phone app. / **Lost them all?** Email support@channelqdevelopment.com to have App lock reset. That signs you out of every browser. Signing in again won't skip the lock. [M-9] |

Shared with the phones (`mobile.md`): App lock, Locked, Unlock, "That didn't work…", and the turn on/off errors. The phones wait 1 minute, not 5: a phone is left on a table, while reading at a desk has long quiet stretches, and coming back on the web costs a click as well as a touch.

A passkey's name is made by us from the browser ("Chrome on Mac"), as device names are.

---

## 7. Color and accessibility

- Accent for Unlock and the switch; ink and muted text; hairline cards. **No warning, danger or success color**: being locked isn't a problem state, and removing a passkey can be redone. Errors are ink with a Warning icon.
- Locked is said in words and the page title, never by color or icon alone.
- **Focus:** on locking, focus goes to Unlock, whose `aria-describedby` is the heading and account line, so it reads "Unlock, button. Locked. Signed in as…". After unlocking, focus goes to `main`, or into the reopened editor. After a failed try it returns to Unlock, and the alert is read.
- Nothing sits behind the lock, so no trap or `inert` is needed; Tab moves through the buttons on the card only. The offer (V) puts focus on its h1, so it's read before anything is chosen.
- The countdown toast is announced once, not every second. Stay is reachable by keyboard, and pressing any key also stays.
- Targets 48px on touch, at least 32px with a mouse (PLAN §4). All pairs are existing tokens at ≥ 4.5:1 in both themes.

---

## 8. Server

### 8.1 Data (next migration, V37 today)
```sql
CREATE TABLE passkeys (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  person_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,  -- who signed in, never the family owner
  credential_id bytea NOT NULL UNIQUE, public_key bytea NOT NULL, sign_count bigint NOT NULL,
  transports text[] NOT NULL DEFAULT '{}', name text NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(), last_used_at timestamptz);
CREATE TABLE passkey_challenges (   -- single use, 5 minutes; a table because Cloud Run runs several instances
  id uuid PRIMARY KEY, device_id uuid NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
  purpose text NOT NULL, challenge bytea NOT NULL, expires_at timestamptz NOT NULL);
ALTER TABLE devices ADD app_lock_on boolean NOT NULL DEFAULT false,
  ADD unlock_hash bytea, ADD unlocked_at timestamptz, ADD unlock_touched_at timestamptz;
```

A **browser** device row that's new, or re-admitted after a sign-out, starts with `app_lock_on` = "this person has a passkey". So does a phone row the first time a browser request uses it. After that the lock follows the **row**, not the headers. What counts as a browser: §8.3.

### 8.2 Endpoints (all under `/v1/app-lock`, signed in)
| Call | While locked | Does |
|---|---|---|
| `GET /` | yes | `{on, unlocked, newBrowser, passkeyCount, deviceId}` |
| `POST /challenge` `{purpose}` | `unlock` only | Options for the browser. `create` only while the person has no passkey; else `unlock`, `turnOn`, `turnOff`, `add` or `remove` |
| `POST /unlock` `{assertion, thenAdd?}` | yes | Verifies, **sets the cookie**. With `thenAdd`, also returns creation options (below) |
| `POST /lock` | yes | Forgets the unlock, clears the cookie, 204 |
| `POST /touch` | no | Extends the unlock, 204 |
| `PUT /` `{on, assertion}` | no | Turns this browser's lock on or off. On **sets the cookie** |
| `GET /passkeys` | no | `[{id, name, createdAt, lastUsedAt}]` |
| `POST /passkeys/check` `{assertion}` | no | Adding, step 1: verifies an `add` assertion, returns creation options |
| `POST /passkeys` `{credential}` | no | Adding, step 2, or the first one. The first turns the lock on and **sets the cookie** |
| `POST /passkeys/{id}/remove` `{assertion}` | no | Removes it; 404 for other people's; the last one turns the lock off everywhere |

- **Turning on leaves this browser unlocked** [M-2]. Every response marked "sets the cookie" writes `__session`, `unlock_hash`, `unlocked_at` and `unlock_touched_at` in the same transaction as `app_lock_on`. Otherwise the very next call would be 423.
- **Two prompts, two challenges** [M-3]. Creation options carry their own single-use challenge, stored with purpose `create`. Once a passkey exists the server issues one only from `/passkeys/check` or `/unlock` with `thenAdd`, that is, right after a verified passkey. So `POST /passkeys` needs no second assertion, and creating without a check is refused. It lasts 5 minutes for the sheet and 2 for the offer (V), and choosing Not now simply lets it expire. [M-8]

`DELETE /v1/devices/{self}` also works while locked. Everything else answers **423 `app_locked`**, checked in one place: `userContextPlugin`, right after `touchDevice`.

- **Verification** (`webauthn4j-core`, a new dependency; don't hand-write it): challenge, purpose and device match and the challenge is deleted on use; origin is in the allow-list; RP ID hash; **user verification required**; signature; the credential belongs to this person. Attestation `none`. A sign count that goes backwards (when not 0) is refused and logged.
- **Cookie:** `__session` = 32 random bytes; `HttpOnly; Secure; SameSite=Strict; Path=/v1`, no expiry. The name is forced: Firebase Hosting passes only `__session` through to Cloud Run. The database keeps its SHA-256.
- **Codes:** 423 `app_locked`, 400 `passkey_failed` (one code for every verification failure, details only in the log), 429 `rate_limited`. Not 401 or 403: 401 makes the client refresh its token and then sign out.

### 8.3 Who counts as a browser, and existing clients [M-1]
**Rule:** a request is a browser's if it carries `Sec-Fetch-Site` or `Origin`, or says platform `web`, whatever `X-Device-Platform` claims. Page scripts and the console can't remove or change the first two. So signing in again and calling the API as "android" from the console still meets the lock. Older Safari sends no `Sec-Fetch-Site` and no `Origin` on a same-origin GET, so from its console someone posing as a phone can read, and the row locks only at the first write (§1.3).

**Unproven: does Firebase Hosting pass both headers on to Cloud Run?** Its docs only cover cookies (all stripped except `__session`). Our Plaid route already reads `Origin`, but quietly falls back when it's missing, so that proves nothing. Hosting could also add one to phone requests. Hence a named check:
- **W2 gate check "browser headers":** W1's log line shows, on production, whether each header arrives for Chrome, Safari and Firefox GETs and POSTs, and that Android and iOS requests carry **neither**. W2 doesn't start until it's read.
- **Read so far (production, Dec 31, 2026):** Chrome GET: `Sec-Fetch-Site` arrives, `Origin` doesn't (as expected on a same-origin GET). Android GET: neither. Still to see: any POST, Safari, Firefox, and iOS (after G1).
- **`Sec-Fetch-Site` alone is enough** to go ahead. **`Origin` alone is not:** browsers leave it off same-origin GETs, so a console call claiming `android` could read everything and never lock. **If `Sec-Fetch-Site` doesn't arrive,** with or without `Origin`, the bypass stays open in the console too. Then either say so, or ask for approval of new phones: with a passkey, a new phone sign-in is refused unless an unlocked browser allowed it in the last 10 minutes. That's a new screen and affects phones, so it comes back to Matt.

**Phones never get 423**: they send neither header and say `android` or `ios`. Every other response is unchanged, and `:shared` code needs no change: the web handles `app_locked` in `api/client.ts` before the ported `AppError` mapping (never retried, never ends the session). An old web tab left open during the deploy shows load errors if the lock is turned on from a new tab, and its reload banner fixes that.

### 8.4 Web notes
- Fetch the challenge when the lock screen appears (renew after 4 minutes) so the browser's window opens straight from the click; Safari can refuse one that comes after a network wait. The same goes for step 2 of adding: its options are already in hand when **Create passkey** or **Add passkey** is clicked [M-3].
- **Local dev** is cross-origin (3000 → 8080): CORS needs `allowCredentials` for the listed origins, the client `credentials: "include"`, and the cookie drops `Secure` when `APP_ENV=local`. The e2e mocks answer `access-control-allow-origin: *`, which must become the page's origin.
- CSP and `Permissions-Policy` need no change.

### 8.5 Docs to update [M-11]
| Phase | Docs |
|---|---|
| W1 | `shared/CONTRACT.md` (`DeviceSignedOut`) and root `README.md`: `device_signed_out` now also means "a new device ID with a sign-in older than 10 minutes, or older than the latest device sign-out", phones included |
| W2 | `README.md` API table, `shared/CONTRACT.md` and `api/openapi.yaml`: 423 `app_locked` and 400 `passkey_failed`, and that phones never get 423. `deploy/README.md` and `.env.example`: `WEBAUTHN_RP_ID`, `WEBAUTHN_ORIGINS`; `deploy/README.md`: the reset script |
| W3, W4 | `web/PLAN.md` §6, CLAUDE.md's open items, the Privacy Policy (we store a passkey's public key and dates, never a fingerprint) |

---

## 9. Tests

**Backend:** W1: unknown device with old `auth_time` → `device_signed_out`; fresh → admitted; known device with old `auth_time` → unchanged; signed out, then a new device ID with the old token → refused. **Bypass [M-1]:** person with a passkey, fresh `auth_time`, new device ID, platform `android` or `ios`: with `Sec-Fetch-Site` only → 423; with `Origin` only → 423; with neither → admitted (the stated limit, kept as a test); a phone row later used by a browser → 423. **Turning on [M-2]:** after the first `POST /passkeys` and after `PUT {on:true}`, the next call with the returned cookie is 200, without it 423. **Adding [M-3]:** `create` refused once a passkey exists; step 2 without step 1, reused, expired, or from another device → `passkey_failed`; `thenAdd` works once. Lock: every `/v1` route answers 423 while locked except the listed ones (walk `ApiSpec`, so new routes are covered); wrong origin, RP ID, person, device or purpose; missing user verification; reused or expired challenge; window at 5:59 and 6:01, cap at 12 h (injected clock); refetches don't extend; cookie missing or another browser's; sign out then in starts locked; removing the last passkey; delete account removes passkeys; family member and owner are separate. Uses `webauthn4j-test`'s emulated authenticator.

**Web unit:** idle clock across a simulated sleep; one lock call from several tabs; 423 isn't retried and doesn't sign out; the cache is empty after locking; the Plaid entry survives a lock and not a sign-out; Link is exited and destroyed on lock and its late callbacks do nothing [M-4]; a slow write finishes within 3 s, a slower one is aborted and flagged, a late rollback leaves the new cache empty [M-5]; each kept editor restores and reopens, and drafts go on sign-out [M-6].

**Playwright** (Chromium virtual authenticator over CDP): turn on, lock now, unlock, turn off; two tabs; reload; idle with the fake clock; Stay; cancel; offline; `/plaid/oauth/` while locked; Link's frame gone after locking; the console bypass (fetch as "android" after a new sign-in, against a real local backend); add a second passkey; the offer after a cross-device unlock; a rule draft across a lock; after locking, the DOM has no merchant or amount; axe and overflow on each screen.

**Screenshots,** desktop and phone, each light, dark and font150: `lock`, `lock-error`, `lock-offline`, `lock-waiting`, `lock-new-browser`, `lock-help`, `lock-signout-confirm`, `accounts-app-lock-off`, `-on`, `-unsupported`, `passkeys`, `passkeys-remove-last`, `passkeys-create`, `lock-countdown`, `lock-unsupported`, `lock-add-here`, `lock-save-lost`.

**By hand on production, both hosts:** Chrome and Safari on Mac with Touch ID, Safari on iPhone, a phone by QR code, Firefox; close the lid for 10 minutes; a real OAuth bank.

---

## 10. Phases (each one `/review-council` run)

| Phase | What | Ships |
|---|---|---|
| **W0** | OS lock, 2-Step Verification (no code) | Today, by Matt |
| **W1** | §1.2: old sessions can't invent new devices, plus the header log. Server, tests, docs | Alone, first. Makes "Sign out" of a stolen browser final |
| **W2** | After the "browser headers" check: migration, endpoints, gate, reset script, OpenAPI, config, docs | Backend deploy; nothing visible, no lock can be on yet |
| **W3** | Lock screen, gate, tabs, idle, writes at lock, Plaid close, **kept drafts** [M-6] | Web deploy; the switch isn't there yet, so nobody can lock |
| **W4** | Settings switch, Passkeys sheet, the offer, Lock now, `/.well-known/webauthn`, docs | Web deploy; the feature |

The switch comes last, so no one can turn on a lock that loses their typing. W1 is the smallest step with a real security gain: a stolen session you've signed out stays out. Until you sign it out, it still works. Nothing smaller than W2 to W4 covers the person at the computer, except W0.

---

## 11. Questions for Matt

1. **Do W0 and W1, and stop there?** Recommend **yes, unless other people use your computer while it's unlocked.** With the Mac set to ask for Touch ID after a few minutes, W0 already covers the walk-away case for everything on it, and does so better than one website can. The app moves no money, only a few people use it, and C still leaves the gap in §1.3. W2 to W4 are worth it if a computer login is shared, if you often leave it open, or if you want the web to match the phones.
2. **Ship W1 now, whatever the answer to 1?** Recommend yes. It's a real gap today; the cost is one extra sign-in after some phone reinstalls.

If you go on to W2:

3. **Should new browser sign-ins need the passkey once you have one, even though the switch is per browser?** Recommend yes. Without it, signing out and back in with Google skips the lock.
4. **Is a reset that only you can run enough?** Recommend yes while it's family only.
5. **Lock after 5 minutes, fixed?** Recommend yes. Shorter interrupts reading on a computer; Lock now covers leaving the desk. No setting.
6. **Tie passkeys to `qualityspend.web.app` or `qspend.channelqdevelopment.com`?** Recommend web.app, because the app, invites and Plaid already run there (§5.1). qspend wins only if you plan to move the app to it; then move first, since changing later means everyone makes new passkeys.
7. **OK to add `webauthn4j-core` to the backend?** Recommend yes.
