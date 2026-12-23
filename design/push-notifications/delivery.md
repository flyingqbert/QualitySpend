# Push notifications, part 3: delivery (device tokens, FCM, the job runner, clients) (rev 2)

Status: plan, not built. Android and iOS; web has no push [M]. Task 3 of 3:
- `events.md` (task 1): events, the `notification_log` and its claim/reclaim (§3.1), quiet hours (§4), channels and
  categories (§4.4), the settings model (§5), data needs (§10). **Not reopened here.**
- `settings.md` (task 2): the settings screens, the permission state machine (§3.2), the shared pieces (§6).
- **This file:** how a decision in the log becomes a notification on a phone, and everything around it. No UI and no
  mockup: the only visible output is the notifications events.md already specifies.

Additions to task 1's model are marked **[T3]**; each is additive (a column, a field, a string), never a change to a
rule, and each is back-written into events.md (§3.1, §5, §10) and settings.md (§6). Rev 2 answers review round 1; its
fixes are marked **[R1-n]**. Matt's answers to the open questions (Dec 16 2026) are marked **[M2]** and recorded in §11.

## 0. Decision summary

- **Tokens live on the existing `devices` row** (one per signed-in install, per person). Two new columns,
  `push_token` and `push_token_updated_at`, with a partial unique index so a token can belong to only one device row
  at a time. Every path that signs a device out clears its token in the same statement.
- **One transport: FCM HTTP v1 for both platforms**; iOS goes through FCM's APNs bridge, not direct APNs (§2.1).
  The credential is the Cloud Run service account's own identity (metadata-server token, the same one Cloud Tasks
  already uses) with one IAM role. **No key file and no new secret.** The APNs `.p8` key is uploaded once to the
  Firebase console and never touches the repo or Secret Manager.
- **Android gets data-only messages** (the app builds the notification: channels, actions, public version,
  InboxStyle). **iOS gets alert pushes** (`aps.alert` + `category` + `thread-id` + `interruption-level`); the
  lock-screen and action behavior comes from categories registered at launch. **No Notification Service Extension.**
- **Sends happen in the request that made the decision, after commit** (Cloud Run throttles CPU after the response,
  so nothing is fired and forgotten). A sync's decision sends inside its own `/internal/sync` task; a person's edit
  sends before its response (the app is optimistic, so the person never waits on it). Most edits cross nothing and
  pay nothing.
- **One new Cloud Scheduler job, every minute**, calls `POST /internal/notifications/tick`: releases deferred rows,
  retries and reclaims, and runs the daily Upcoming (E3) and digest (E4) evaluations per person by local time.
  Locally an in-process ticker does the same (like `SavingsTicker`). It is the 3rd Scheduler job, so still free.
- **Idempotency is entirely in Postgres**: the log's unique key (task 1), a `claim_token` fence on each claim
  [R1-2], one rule for `attempts` [R1-1], and a per-person "ran today" claim for E3/E4. Overlapping ticks, two instances and Scheduler double-fires can't double-send.
- **Local never sends for real by default** (`PUSH_SENDER=log`); tests use a scripted fake. Production refuses to
  start without `PUSH_SENDER=fcm`. Plaid (Sandbox or Production) is untouched by any of this.

## 1. Flows (system, not taps)

| Flow | Steps |
|---|---|
| Register | App start / sign-in / `onNewToken` → `POST /v1/devices/push-token {token}` (the caller's current device) → on the person's first token, task 1's "first device" baselines run |
| Rotate | FCM issues a new token → same call; the row's token is replaced. The app also re-sends if its stored token differs from FCM's or is ≥ 7 days old |
| Sign out (this device) | Existing `DELETE /v1/devices/{id}` (now also clears `push_token`) → `FirebaseMessaging.deleteToken()` → cancel this app's shown notifications and pending mute jobs |
| Sign out another device / platform | `revokeDevice` / `revokeOtherDevices` clear `push_token` in the same `UPDATE` |
| Idle 60 days | Excluded from sends at once (send query uses the idle boundary); the token is cleared when the row is marked revoked |
| Delete account | `users` row deleted → `devices` cascade → tokens gone |
| Stale token | FCM answers `UNREGISTERED` / token `INVALID_ARGUMENT` / `SENDER_ID_MISMATCH` → that device's `push_token` set to null |
| Spending change (E1) | Commit → evaluator inserts rows (task 1 §3.1, claimed) → same request builds one message per batch per device → FCM → `sent` |
| Re-auth (E2) | `markStatus` commit → evaluator → same as above (inside the sync task or webhook request) |
| Daily (E3, E4) | Tick → person due at local time → claim the day → evaluate → insert rows (claimed, or `deferred` in quiet hours) → send |
| Quiet-hours release | Tick → claim `deferred` rows with `send_after ≤ now` → group per person → re-check (task 1 §4.3) → send |
| Crash / FCM down | Row stays `pending`; tick reclaims after 2 min or at its backoff time; 3 attempts → `failed` + ERROR log → email |

## 2. Transport

### 2.1 iOS: FCM-for-APNs, not direct APNs

| | FCM bridge (chosen) | Direct APNs |
|---|---|---|
| Server code | One sender, one error model, one message builder with an `apns` block | A second client: HTTP/2 to `api.push.apple.com` / `api.sandbox.push.apple.com`, ES256 JWT signing, its own error mapping |
| Credentials | Cloud Run SA identity (IAM role). APNs `.p8` lives in the Firebase console only | `.p8` + key id + team id in Secret Manager, rotated by us |
| Sandbox vs production APNs | FCM decides from the token (the SDK reads `aps-environment`) | We must store each token's environment and pick the host |
| iOS app | Add `FirebaseMessaging` from the **same pinned** `firebase-ios-sdk` (Auth is already there; `GoogleService-Info.plist` is in place) | No new SDK |
| Cost / dependency | Free; one more Google hop | None |

FCM wins: the project is already Firebase (`qualityspend`), there is no secret to store, and the server has one code
path. The cost is one more SDK product on iOS and a dependence on FCM for iOS delivery, which is acceptable for a
family app. Swizzling is turned off (`FirebaseAppDelegateProxyEnabled = NO`); the app hands the APNs token to
`Messaging.messaging().apnsToken` itself, so nothing happens implicitly.

iOS PLAN impact: ios/PLAN.md lists "Firebase iOS (Auth only)"; this adds Messaging. The **Push Notifications
capability** on `com.qualityspend.app.dev` (Individual team) is fine, because that id never ships. On
`com.qualityspend.app`, adding the capability **is gate G1** and needs Matt's explicit "Are you sure?" yes. The APNs key
is per team: the key uploaded for the `.dev` app is the Individual team's; the shipping team's key is uploaded at G1.

### 2.2 FCM HTTP v1

- `POST https://fcm.googleapis.com/v1/projects/{FIREBASE_PROJECT_ID}/messages:send`, one request per token (v1 has
  no multicast; family scale makes that irrelevant). `FIREBASE_PROJECT_ID` is already in the Cloud Run env.
- Auth: `MetadataAccessTokens` (already in `cloud/CloudTasks.kt`; cached, refreshed a minute early). The Cloud Run
  default scope `cloud-platform` covers FCM. `deploy/setup.sh` gains: enable `fcm.googleapis.com`, and grant the API
  service account (`$API_SA`) `roles/firebasecloudmessaging.admin` on the project.
- HTTP: the backend's existing Ktor client (CIO), a 5 s request timeout per call, at most 4 calls in flight per batch.

### 2.3 Payloads

All copy is built on the server by shared `NotificationCopy` (task 1 §0), from current data at send time. v1 is
English only; `NotificationCopy` takes a `locale` parameter defaulting to `en-US` so a later locale column can feed it
without changing callers (no locale is stored today, and nothing in the apps is localized).

The fields are defined once in shared `PushPayload` (§5), which both builds (backend) and parses (apps). The
allowlist from task 1 §7 is enforced there: routing ids, display strings, and delivery metadata. No balance-typed
input exists anywhere in the builder.

**Android: data-only** (no `notification` block, so `onMessageReceived` always runs and the app draws it):

| Key | Example | Notes |
|---|---|---|
| `v` | `1` | Payload version; unknown versions are dropped and logged |
| `type` | `over_budget`, `budget_warn`, `over_budget_many`, `reauth`, `upcoming`, `upcoming_many`, `review_digest` | |
| `nid` | batch uuid | Notification tag. Same on every device and every resend (task 1 §3.5) |
| `to` | device row uuid | **Recipient guard** (§6.1). An opaque id, not personal data |
| `channel` | `over_budget`, `bank_stopped`, `bank_soon`, `upcoming`, `review` | Task 1 §4.4 |
| `title`, `body` | `Groceries is over by $42.18` | |
| `lines` | JSON array, ≤ 6 strings | E3 InboxStyle lines only |
| `publicTitle`, `publicBody` | `Over budget` | Lock-screen public version |
| `action`, `actionKind` | `Mute Groceries for this month`, `mute` / `mute_all` / `fix` | Absent when there's no action |
| `categoryId`, `categoryIds`, `categoryName`, `month`, `itemId`, `seriesId`, `transactionId` | | Routing and the mute confirmation's text. `categoryIds` is comma-separated (Mute all) |
| `sentAt` | epoch ms | `setWhen`, so a late delivery shows its real time |

FCM `android` block: `priority` (§2.4), `ttl` (§2.4), `collapse_key = nid`. Size: worst case (E3 with 6 lines of
64-character merchant names) stays under 2 KB of FCM's 4 KB; a shared test pins the bound.

**iOS: alert push** (`apns` block; the app can't draw a remote notification itself without an NSE):

```
headers: apns-push-type: alert, apns-priority, apns-expiration, apns-collapse-id: <nid>
payload: aps { alert { title, body }, category, thread-id, interruption-level, sound: "default" (omitted for passive) }
         v, type, nid, to, categoryId, categoryIds, categoryName, month, itemId, seriesId, transactionId
```

- `category` and `interruption-level` from task 1 §4.4 (`OVER_BUDGET`, `OVER_BUDGET_MANY`, `REAUTH`, `UPCOMING`,
  `REVIEW`). `thread-id`: `over-budget`, `bank`, `upcoming`, `review`.
- The hidden-preview placeholder and summary format are properties of the category registered at launch, so the lock
  screen works with no NSE. No `badge` key (the app sets no badge).
- **Constraint [T3]:** iOS action titles are fixed when the category is registered, so the per-name label
  `Mute Groceries for this month` can't be sent per notification. iOS uses `Mute for this month` /
  `Mute all for this month` (the title already names the category; task 1 already uses the short label for names
  over 14 characters). Decided: the short label on iOS [M2] (§11).

**Why no Notification Service Extension:** copy is built on the server, there are no images, the lock screen is handled
by category placeholders, and replacement is handled by `apns-collapse-id`. An NSE would only be needed for per-message
action titles (declined [M2], §11) or for suppressing a push to a signed-out phone, which iOS doesn't allow without Apple's filtering
entitlement anyway (§6.2).

### 2.4 Priority, TTL, collapse

| Event | Channel / level (task 1 §4.4) | FCM `android.priority` | `apns-priority` | TTL / expiration |
|---|---|---|---|---|
| E1 over / warn / combined | DEFAULT · `.active` | `HIGH` | 10 | Until the end of the recipient's month, capped at 24 h (an alert about a closed month is noise) |
| E2 `login_required` | HIGH · `.active` | `HIGH` | 10 | 72 h (still true most of the time; the tap re-checks) |
| E2 `pending_disconnect` | DEFAULT · `.active` | `HIGH` | 10 | 72 h |
| E3 one / several | DEFAULT · `.active` | `HIGH` | 10 | Until the end of the earliest `earliest` day in the batch, local time |
| E4 digest | LOW · `.passive` | `NORMAL` | 5 | 12 h |

- `HIGH` on Android is for messages that always show a notification, which all of E1–E3 do; Android deprioritizes
  high-priority messages that don't, so the app must post one for every valid `HIGH` message it receives (it does;
  only a failed recipient guard drops one, which is rare). E4 is `NORMAL` and may wait for a Doze window, which suits a
  digest.
- **Collapse:** `collapse_key` / `apns-collapse-id` = `nid`; the Android tag = `nid`. A reclaimed resend of the same
  batch replaces rather than stacks, on every device.

## 3. Server pipeline

### 3.1 Pieces

| Piece | Where | Does |
|---|---|---|
| `NotificationEvaluator` | `service/notify/` | Task 1's rules. Called post-commit with `(touched category-months, actor, historyReady)`, from `markStatus`, and from the tick. Writes rows, returns the claimed batches |
| `NotificationDispatcher` | `service/notify/` | Given claimed batches: re-check (task 1 §4.3) when it's a release or reclaim, build text with `NotificationCopy`, look up devices, call the sender per device, record the outcome with fencing |
| `PushSender` | `service/notify/` interface | `send(device, PushMessage): SendOutcome`. `FcmPushSender` (cloud), `LogPushSender` (local default), `RecordingPushSender` (tests) |
| `NotificationTick` | `service/notify/` | One pass: release, reclaim/retry, daily runs, housekeeping (§3.3) |
| `NotificationTicker` | local only | Calls the tick every minute in-process; off in tests and in Google Cloud (Scheduler) |
| `POST /internal/notifications/tick` | `InternalRoutes.kt` | Cloud Scheduler's entry; `AUTH_INTERNAL` like the others |

### 3.2 Log additions [T3]

Additive columns on task 1's `notification_log` (back-written into events.md §3.1 and §10 [R1-10]):

| Column | Why |
|---|---|
| `batch_id uuid` | Rows sent as one notification (a combined E1, several E3s, a release). Set at the first claim; becomes `nid`. Kept on every later claim, so a resend replaces |
| `claim_token uuid` [R1-2] | The fence. A fresh value on every claim (insert, revive, release, retry, reclaim); `NULL` when unclaimed |
| `delivered_to smallint` | How many devices FCM accepted. `0` with `sent` = the person had no device with a token (task 1: rows are written anyway) |
| `last_error text` | The FCM error code of the last failed attempt (`UNAVAILABLE`, `QUOTA_EXCEEDED`…). Never a token |

Index on `(status, send_after)` already planned (task 1 §10); add one on `batch_id` and on `created_at` (13-month
cleanup).

Per-person daily claims [T3], on `notification_settings` (one row per person exists by then):
`upcoming_ran_on date`, `digest_ran_on date`, and task 1's `last_digest_at timestamptz` (§3.4 says when it moves).

### 3.3 Claim, send, fence

Task 1 §3.1 stands: the instance whose `INSERT … ON CONFLICT DO NOTHING` (or revive `UPDATE`) returned the row owns
it. This file adds:

- **Batching at claim:** all rows one evaluation run inserts as `pending` for one person and one event family get one
  `batch_id`. A release or reclaim groups claimed rows per `(person, family)` the same way: E1 rows → one batch
  (combined if 2+), E3 rows → one batch, E2 and E4 one row each.
- **Attempts: one rule, one place** [R1-1]. `attempts` counts **claims that lead to a send**, and only a claim
  changes it, always in the claiming statement as `attempts = attempts + 1`:

  | Claim | `attempts` after it |
  |---|---|
  | Insert or revive as `pending` (the evaluator) | 1 (inserted as 1; a revive sets 1, since a `dropped` row was never sent) |
  | Insert as `deferred` / `silent` | 0 (no send yet / never) |
  | Release of a `deferred` row | +1 |
  | Retry after backoff (`claim_token IS NULL`, `send_after ≤ now`) | +1 |
  | Reclaim of a stale claim (`claimed_at < now − 2 min`) | +1 |

  Releasing a claim after a failed send (backoff) doesn't touch `attempts`. Retry and reclaim only claim rows with
  `attempts < 3`. A stale claim already at 3 (the sender crashed during its third try) is not sent again: the tick
  sets it `failed` with `last_error = 'abandoned'` and logs the ERROR (§3.5). So "failed after 3 attempts" means three
  sends were started, never more. Test: a row that fails transiently three times ends `failed` with `attempts = 3`
  and exactly 3 sender calls; a row crashing on attempt 3 ends `failed` with no 4th call.
- **Fencing by `claim_token`** [R1-2]. Each claim writes `claim_token = gen_random_uuid(), claimed_at = now()` and
  returns the token; the sender carries it. Every finishing write is conditional on both the token and the status:
  - sent: `UPDATE … SET status = 'sent', sent_at = now(), delivered_to = ?, claim_token = NULL WHERE batch_id = ? AND
    claim_token = :mine AND status = 'pending'`;
  - backoff: `… SET claim_token = NULL, send_after = ?, last_error = ? WHERE … same condition`;
  - failed / dropped: same condition.

  If the tick reclaimed the batch meanwhile, the token differs and the stale sender's write changes nothing. A stale
  sender that still reaches FCM produces a duplicate with the same `nid`, which replaces on the phone rather than
  stacking.
- **Send budget:** each FCM call has a 5 s timeout; inline sends (a person's edit, a sync) get 10 s in total, then give
  up and leave the batch claimed; the tick reclaims it after 2 min. Cloud Run's 120 s request timeout also ends below
  2 min, so a stale sender can't outlive its claim by much.
- **Per-device outcomes:**

| FCM answer | Device | Batch |
|---|---|---|
| 200 | accepted | counts toward `delivered_to` |
| 404 `UNREGISTERED`; 400 `INVALID_ARGUMENT` whose `details` name the `message.token` field; 403 `SENDER_ID_MISMATCH` | `push_token = NULL` (only if it still equals the token sent: `WHERE push_token = ?`) | not a failure |
| 400 `INVALID_ARGUMENT` about anything else (our payload) [R1-8] | token kept | `BadPayload`: a bug in our builder. Not retried (it would fail the same way): the batch is `failed` at once, `last_error = 'bad_payload'`, ERROR log |
| 429 `QUOTA_EXCEEDED`, 500/503 `UNAVAILABLE` / `INTERNAL`, timeout, network | transient | retried (below) |
| 401 `THIRD_PARTY_AUTH_ERROR` (APNs key missing or revoked), 401/403 on our credential | config error, ERROR log | retried; it will fail and alert |

- **Batch result:** ≥ 1 device accepted, or every device was cleared or absent → `sent`. Otherwise (all transient):
  release the claim (backoff write above). Backoff: 1 min after attempt 1, 5 min after attempt 2; a `Retry-After`
  longer than that wins (`send_after = now + max(backoff, Retry-After)`). Attempt 3 failing → `failed`, one ERROR log
  line (`Notification batch {id} failed after 3 attempts: {code}`), which the existing email policy picks up. A device
  that failed transiently while another accepted isn't retried alone: the person has it on one phone, and a
  per-device retry table isn't worth it at this scale.
- **Device query** (one place, `NotificationDevices.forPerson`): `revoked_at IS NULL AND push_token IS NOT NULL AND
  last_active_at > now() - IDLE_DAYS AND platform IN ('android','ios')`. The boundary matches `DevicePolicy`.
  **Why `last_active_at` is safe here** [R1-3]: `touchDevice` runs on every authenticated request and rewrites
  `last_active_at` whenever it is older than `DevicePolicy.ACTIVE_NOW` (5 minutes), so the stored value lags the real
  last request by at most 5 minutes. Against a 60-day boundary that's an error of ≤ 5 minutes, in the same direction
  the device list already accepts. Consequence (by design, events §3.5): a phone that receives alerts but never opens
  the app for 60 days stops receiving them, exactly when the Signed-in devices list drops it. Tests: a device last
  active 59 d 23 h 56 min ago receives; one at 60 d doesn't; a request within 5 minutes of the last write doesn't
  change `last_active_at` and the device still receives.

### 3.4 The tick

Cloud Scheduler job `notifications-tick`: `* * * * *`, `POST $SERVICE_URL/internal/notifications/tick`, OIDC as the
tasks SA (like the savings job), `--attempt-deadline 60s`, `--max-retry-attempts 0` (the next minute is the retry).
Locally `NotificationTicker` (60 s loop, first run after 30 s). One pass, in order; **no new claim after 40 s** from
the start of the pass:

1. **Release:** `UPDATE notification_log SET status = 'pending', claim_token = gen_random_uuid(), claimed_at = now(),
   attempts = attempts + 1, batch_id = COALESCE(batch_id, :new) WHERE status = 'deferred' AND send_after <= now()
   RETURNING …` (grouped per person and family, §3.3), then re-check and send.
2. **Retry / reclaim:** `pending` rows with `attempts < 3` and either `claim_token IS NULL AND send_after <= now()`
   (backoff due) or `claimed_at < now() - 2 min` (crashed sender), claimed by batch with the same conditional
   `UPDATE … RETURNING`. Re-check, send. Stale claims already at `attempts = 3` → `failed` (§3.3).
3. **Daily runs:** for each person with E3 or E4 on (one query over `notification_settings` joined to `users` for
   the zone; family scale, no per-zone index needed), in their zone:
   - **E3 due** when local now ≥ today's `upcomingTime` and `upcoming_ran_on < today` (or null). Claim with
     `UPDATE notification_settings SET upcoming_ran_on = :today WHERE person_id = ? AND (upcoming_ran_on IS NULL OR
     upcoming_ran_on < :today) RETURNING`, in the **same transaction** as the evaluation's row inserts. Only one tick
     wins; a crash before commit rolls the claim back and the next tick retries.
     **Lateness:** run any time later that local day (E3's window already catches up across days, task 1 §2.3).
   - **E4 due** the same way with `digest_ran_on` and `reviewDigestTime`. **Lateness:** up to 2 h past the time;
     later than that, the day is claimed and nothing is sent.
   - **Crash after the claim commits, before the send** [R1-5]: the day's rows were inserted `pending` with a
     `claim_token` in that same transaction, so they are ordinary stale claims and step 2 reclaims them after
     2 minutes (re-check included). A claimed day with no rows had nothing to send. Nothing is lost and nothing runs
     twice.
   - **`last_digest_at` moves only when a digest is `sent`** [R1-5], in the same conditional `UPDATE` that marks the
     row sent, and it is set to the moment the digest's text was built (the re-check time, since task 1 §4.3 rebuilds
     the count at send). So:
     - a skipped day (late), a `dropped` digest (count 0 at release) or a `failed` one leaves `last_digest_at` where
       it was, and the next digest's "new since" still includes those purchases: none lost;
     - purchases that arrived after the text was built are after `last_digest_at`, so they're "new" next time; ones
       already counted in a sent digest are before it: none counted twice.
   - A time that falls inside quiet hours yields `deferred` rows with `send_after` = quiet end (task 1 §4.1).
   - DST (task 1 §3.2): the local time is resolved with `ZonedDateTime.of(date, time, zone)`, which moves a
     spring-forward gap time forward (02:30 → 03:00); the per-date claim makes fall-back run once.
4. **Housekeeping** (cheap, indexed, idempotent; every tick): delete log rows and mutes older than 13 months.

Tick granularity is 1 minute; settings times are 30-minute steps, so a reminder lands 0–60 s after its time plus
Scheduler jitter (typically < 10 s). The tick returns 204 even when some sends failed (those are rows' business); it
returns 500 only if the pass itself crashed (database down), which Scheduler logs as an ERROR.

**Overrun and overlap** [R1-6]:
- **Timing budget:** the last claim starts by 40 s; each FCM call has a 5 s timeout and each batch a 10 s budget
  (§3.3), so a pass ends by about 50 s, inside Scheduler's 60 s attempt deadline. Work not claimed by 40 s waits for
  the next tick; nothing is half-done, because each claim is its own short transaction and no transaction is held
  across a send.
- **If a pass still runs past 60 s** (a slow database): Scheduler records a failed attempt (an ERROR, so it emails),
  but Cloud Run doesn't cancel the request on that; it keeps CPU until it responds or hits the 120 s service timeout.
  With `min-instances = 0` and request-based billing, CPU is throttled only after the response, so the pass doesn't
  stall mid-send. If Cloud Run does kill it at 120 s, its claims are fenced: they become stale and are reclaimed
  after 2 min with `attempts` counted (§3.3). Nothing in delivery relies on code running after the response.
- **Overlapping ticks** (a slow pass, or Scheduler delivering twice) contend only on the conditional claim `UPDATE`s
  (`… RETURNING` on the row or the person-day), so each row and each person-day is handled once. No advisory lock is
  needed.
- **Test:** a `RecordingPushSender` that sleeps 6 s per call (past its 5 s timeout) and a fake clock: the pass stops
  claiming at 40 s; the timed-out batches are reclaimed by a later tick exactly once; a second pass started while the
  first runs never sends a row the first one claimed.

Cost: the tick is the 3rd Scheduler job (3 per billing account are free). With request-based CPU billing it costs a
few hundred ms of CPU a minute, well inside Cloud Run's free tier. It does keep an instance warm most of the time,
which also shortens cold starts for the apps.

### 3.5 Alerts (`deploy/alerts.sh`)

The existing **"QualitySpend API errors"** policy already emails on any ERROR log from the API or a Scheduler job,
rate-limited to one email an hour. Delivery logs ERROR only for things a person must fix:

| ERROR | Cause | Runbook line (deploy/README.md) |
|---|---|---|
| `Notification batch … failed after 3 attempts` | FCM down for 6+ min, or a config error below | Check FCM status; the rows are `failed` and aren't retried |
| `Notification batch … abandoned at attempt 3` [R1-1] | The sender crashed or timed out three times | Look for the crash in the same minute's logs |
| `FCM rejected our payload` (`bad_payload`) [R1-8] | A bug in the message builder | Fix and deploy; the row stays `failed` |
| `FCM rejected our credential` (401/403) | IAM role missing, API disabled | Re-run `./deploy/setup.sh` |
| `APNs auth failed for iOS device …` (`THIRD_PARTY_AUTH_ERROR`) | `.p8` missing/revoked in Firebase | Upload a key in the Firebase console |
| Tick 500 / Scheduler job failed | Database or deploy problem | Existing runbook |

One addition to `alerts.sh` [T3]: a **log-based absence alert**, "Notification tick hasn't run in 15 minutes", on the
INFO line the tick writes each pass (`Notification tick: released 0, retried 0, ran 0`; written every pass, which also
gives a heartbeat in Logs Explorer). This catches a paused or deleted Scheduler job, which no ERROR would show.
Everything else (transient FCM errors, cleared tokens) is WARN or INFO.

## 4. Device tokens: API and rules

### 4.1 Endpoints (README API table + `ApiSpec`)

| Method | Path | Body / result |
|---|---|---|
| POST | `/v1/devices/push-token` | `{ "token": "…" }` (1–4096 chars) → 204. Sets the **caller's current device's** token |
| DELETE | `/v1/devices/push-token` | → 204 (idempotent). Clears the current device's token. For when the app learns its token is dead without signing out (FCM `deleteToken` succeeded, or Firebase is unavailable on the device) |

- No device id in the path: the device is `ctx.deviceId`, which `userContextPlugin` already resolved for the caller
  (a signed-out device never gets that far: 401 `device_signed_out`). So there is no way to name someone else's
  device, and no 404 path is needed. (The existing `DELETE /v1/devices/{id}` keeps its 404 for other people's ids.)
- `X-Device-Platform` `web` → 400 `push_unsupported`.
- Rate limit: the existing per-user `RateLimiter` bucket.
- The token is never returned by any endpoint (`DeviceDto` is unchanged) and never logged; logs carry the device id
  and an 8-character SHA-256 prefix of the token.

### 4.2 Registration rule (one transaction)

1. **Same phone, another person** [R1-7]: `UPDATE devices SET push_token = NULL, revoked_at = CASE WHEN user_id <> :me_user
   THEN COALESCE(revoked_at, now()) ELSE revoked_at END WHERE push_token = :token AND id <> :me`. A token that moves
   to another person's row means that install now belongs to them, so the old person's row on it is also signed out
   (it already was locally). The token can never deliver the old person's alerts after this commits.
2. `UPDATE devices SET push_token = :token, push_token_updated_at = now() WHERE id = :me`.
3. If the person had no device with a token before step 2 (checked in the same transaction), run task 1's "first
   device registers" baselines (E1, E2, E3) after commit.

**Concurrency** [R1-4]:
- **Baselines are idempotent by the log's unique key, not by a lock.** A baseline only ever does
  `INSERT … status = 'silent' … ON CONFLICT (person_id, event, ref_id, period) DO NOTHING`. Two first registrations
  at once (a phone and a tablet signing in together) may both see "no token yet" and both run the baselines; the
  second run inserts nothing, because every key it would write already exists. If a real crossing claimed a key
  first, the baseline loses the conflict and the real row stands, which is task 1's "one decision per key". So no
  lock on the person's settings row is needed, and none is taken.
- **The unique index retry:** two transactions putting the same token on two rows (only possible when the token
  moves, step 1) can collide on `devices_push_token`. The loser gets a unique violation; the whole transaction is
  retried once (it then sees the winner's row and clears it in step 1, so the latest caller wins, which matches the
  phone's current owner). A second violation returns 409 `push_token_conflict`, and the app's WorkManager retry tries
  again later.
- Tests: two concurrent first registrations for one person → baseline rows exactly once each, no pending rows, no
  sends; a baseline racing a real crossing on the same key → one row, the first writer's status; two concurrent
  registrations of one token on two people's rows → one row holds it, the other is cleared and revoked, the loser
  retried once; a forced double violation → 409.

**Shared phone, signed out offline** [R1-7]. A signs out with no connection, so neither `DELETE /v1/devices/{id}`
nor FCM `deleteToken` reaches a server, then B signs in on the same phone:
- B's sign-in needs the network, and registration follows it, so step 1 clears and revokes A's row within seconds of
  B signing in. From then on nothing of A's is sent to that phone.
- **Before that** (the phone back online, signed out, or between B's sign-in and the registration call): a push
  already queued for A can still arrive.
  - **Android** drops it: the recipient guard compares `to` with the stored device id, which is cleared at sign-out
    and becomes B's row id after sign-in (§6.1). Test: a message with A's device id arriving after B signed in is
    not posted; one arriving while signed out is not posted.
  - **iOS** can't drop an alert push without an NSE plus Apple's filtering entitlement. Sign-out calls
    `unregisterForRemoteNotifications()`, which is local and needs no network, so the phone stops accepting the app's
    pushes until the app registers again at B's sign-in. Whether APNs still shows a push that was already queued on
    the phone is checked on a device in N4 (manual checklist). If it does, the remaining window is "pushes for A sent
    while the phone was offline", which is stated here as an accepted risk: such an alert can show A's category name
    and amount to B once, and tapping it does nothing (the guard drops the route).
  - Android also retries `deleteToken` from a WorkManager job with a network constraint (it doesn't need auth), so
    FCM marks A's token `UNREGISTERED` as soon as the phone is online even if nobody opens the app.

### 4.3 Clearing (in the same statement as the existing write)

| Path | Change |
|---|---|
| `revokeDevice`, `revokeOtherDevices` | `SET revoked_at = now(), push_token = NULL` |
| Idle marking (`listDevices`, `touchDevice`) | same |
| `touchDevice` re-admit after sign-in | leaves `push_token` null; the app registers again after sign-in |
| `DELETE /v1/me` | `devices` rows cascade with the user |
| Family join / leave / removal | Devices are the person's own; nothing changes. Task 1 §3.4 resets their settings and log |
| FCM error (§3.3) | `SET push_token = NULL WHERE id = ? AND push_token = :sent` |

Tokens are personal data: stored in plain text (they're useless without our project's credential; encrypting them
would add a key for no gain), deleted with the device or the account, covered by the existing backup policy.

## 5. Shared (`shared/`)

| Piece | What |
|---|---|
| `display/NotificationCopy.kt` (task 1) | + `muteAllDone(count, month)` → `3 categories muted for December` / `No more budget alerts for them this month.`; + `muteAllFailed(count)` → `Couldn't mute 3 categories`; + `muteActionIos(many)` → `Mute for this month` / `Mute all for this month` [T3]; + `muting(name)` → `Muting Groceries…`, `mutingAll(count)` → `Muting 3 categories…`, `unmuting(name)` → `Unmuting Groceries…`, `undoFailed` → `Couldn't undo the mute` [R1-11, R1-14] |
| `model/PushPayload.kt` [T3] | The data map's keys, `PushPayload.build(…): Map<String, String>` (backend) and `parse(map): PushPayload?` (apps; unknown `v` or `type` → null). Holds the allowlist (task 1 §7) |
| `model/NotificationRoute.kt` (task 1) | Parses from `PushPayload` |
| `api/QualitySpendApi` | `registerPushToken(token)`, `clearPushToken()` |
| `prefs/PushTokenStore` [T3] | Per device: `registeredToken`, `registeredAt`, `registeredDeviceId`. Excluded from backup like `NotificationPermissionStore` [M2]; cleared on sign-out |
| `CONTRACT.md` | `PushTokenStore` under Preferences; the register-on-start rule (§6) |

## 6. Clients

### 6.1 Android

- **Dependencies:** `firebase-messaging` from the existing Firebase BOM (35.2.0, no version change) and
  `androidx.work:work-runtime-ktx` at a version that builds on compileSdk 36 / AGP 8.13 (ask before anything that
  needs 37). Without `google-services.json` (`hasGoogleServices` false) messaging is off and registration is skipped.
- **Channels:** the five channels of task 1 §4.4, created in `QualitySpendApp.onCreate`, names from
  `NotificationCopy`. Idempotent; never deleted (deleting resets the person's channel choices).
- **Registration (`PushTokenSync`):** after sign-in and on every app start while signed in, read
  `FirebaseMessaging.getToken()`; if it differs from `PushTokenStore.registeredToken`, or the device id changed, or
  it's ≥ 7 days old, enqueue unique WorkManager work `push-token` (REPLACE, network constraint, exponential backoff)
  → `POST /v1/devices/push-token`. `onNewToken` enqueues the same work. Registered whatever the permission state, so
  granting later works at once.
- **`QsMessagingService : FirebaseMessagingService`:**
  - `parse` → null: drop (log once).
  - **Recipient guard:** drop unless signed in and `to` == the stored device id (`PushTokenStore.registeredDeviceId`,
    readable in a cold process without the network). It is written when a registration succeeds and cleared at
    sign-out, so after A signs out and B signs in it is empty until B's registration returns B's row id [R1-7]. This
    covers a sign-out that couldn't reach the server or FCM, a shared phone, and a phone that switched between the
    local and cloud backends (their device ids differ).
  - `NotificationManagerCompat.areNotificationsEnabled()` false or channel blocked: the system drops the post; no
    extra logic.
  - Build with `NotificationCompat.Builder(channel)`: small icon (monochrome mark), `setColor(accent)`, title, body,
    `BigTextStyle` (or `InboxStyle` from `lines`), `setPublicVersion` from `publicTitle`/`publicBody`,
    `VISIBILITY_PRIVATE`, `setWhen(sentAt)`, `setAutoCancel(true)`, no group (task 1 §2.1).
    `notify(tag = nid, id = 1)`.
  - **Lock screen** [R1-12]: on a locked phone that hides sensitive content, Android shows the public version, which
    has no actions, so Mute (and Fix connection) are reachable only after unlocking. That's accepted: the public
    version exists to keep names and amounts off the lock screen, and an action label names the category. On a phone
    that shows all content on the lock screen, the private version shows with its action; Mute, Mute all and Undo
    are built with `setAuthenticationRequired(false)` (API 31+; explicit, though it's the default) so they run
    without unlocking, since they only silence alerts. Fix connection opens the app, which needs the unlock anyway.
  - **Tap:** `PendingIntent.getActivity` (immutable) → `MainActivity` (already `singleTask`) with extras
    `qs.notification.*` from the payload; `handleDeepLink` gains an extras branch → `NotificationRoute` → `AppNavHost`
    builds the back stack once (task 1 §9). The request code is `nid.hashCode()` so intents don't overwrite each other.
  - **Mute / Mute all** [R1-11]: `PendingIntent.getBroadcast` (immutable, explicit) → `NotificationActionReceiver`,
    which first replaces the alert (same tag `nid`, `setSilent(true)`, no action, not auto-cancel) with
    `Muting Groceries…` (Mute all: `Muting 3 categories…`), so the tap has visible feedback and can't be tapped twice,
    then enqueues expedited `MuteWorker(categoryIds, month, nid, categoryName)` (task 1 §2.1: retries with backoff up
    to 1 h; the "Muting…" notification stays while it waits). Then, on the same tag:
    - success → the silent confirmation + **Undo** (`setTimeoutAfter(10 s)`); Undo → `UnmuteWorker`, which replaces
      it with `Unmuting Groceries…` and then removes it (failure → `Couldn't undo the mute` + `AppError.message`);
    - final failure → `Couldn't mute Groceries` + `AppError.message`, tap opens the category's purchases (task 1);
    - signed out at run time → the notification is removed and the work ends.
  - **Fix connection:** `PendingIntent.getActivity` with `fixConnectionId` (not a broadcast: Android 12+ forbids
    starting an activity from a receiver).
- **Sign-out** (`SessionController.signOutLocally`, so it also runs on 401 `device_signed_out` and account deletion):
  clear `PushTokenStore` first (so the guard drops anything arriving from here on), `NotificationManagerCompat
  .cancelAll()` (the shown alerts are the previous person's), cancel `MuteWorker`/`UnmuteWorker`/`push-token` work,
  then enqueue unique work `push-token-delete` (network constraint, backoff, no auth needed) that calls
  `FirebaseMessaging.deleteToken()`, so the token dies at FCM as soon as the phone is online, even if the app isn't
  opened [R1-7]. The next sign-in's `getToken()` then returns a fresh token.
- **Manifest:** the service (`com.google.firebase.MESSAGING_EVENT`, not exported), the receiver (not exported),
  `POST_NOTIFICATIONS` (task 2 asks for it). Default FCM channel meta-data set to `review`, unused in practice since
  we never send `notification` messages.

### 6.2 iOS

- **Setup:** `FirebaseMessaging` (same SPM pin), Push Notifications capability on `.dev` (Individual team; the real
  bundle id is G1, §2.1), `FirebaseAppDelegateProxyEnabled = NO`. No background modes are needed: alert pushes don't
  need `remote-notification`, and a non-foreground action launches the app in the background by itself.
- **Launch:** `UNUserNotificationCenter.current().delegate = NotificationCenterDelegate`; register the task 1 §4.4
  categories (`OVER_BUDGET` with `Mute for this month`, `OVER_BUDGET_MANY` with `Mute all for this month`, `REAUTH`
  with `Fix connection` `.foreground`, `UPCOMING`, `REVIEW`, `MUTE_DONE` with `Undo`), each with its
  `hiddenPreviewsBodyPlaceholder` and `categorySummaryFormat` from `NotificationCopy`; then
  `registerForRemoteNotifications()` (no permission needed for the token; called again after every sign-in, since
  sign-out unregisters).
  - **Action options** [R1-12]: `MUTE`, `MUTE_ALL` and `UNDO` are registered with `options: []`: neither
    `.authenticationRequired` nor `.foreground`, so they run from the lock screen in the background (they only silence
    alerts). `FIX` is `[.foreground]`, which unlocks and opens the app. With previews hidden on the lock screen, iOS
    still offers the actions on long-press, under the placeholder text.
- **Token:** `didRegisterForRemoteNotificationsWithDeviceToken` → `Messaging.messaging().apnsToken`;
  `MessagingDelegate.didReceiveRegistrationToken` → the same `PushTokenStore` comparison → `registerPushToken`
  (retried on next launch if it fails).
- **Present:** `willPresent` in the foreground → `[.banner, .list]` (same as Android's heads-up), except when the
  recipient guard fails → `[]`.
- **Respond (`didReceive`):** guard (`to` == stored device id, signed in) else ignore the tap. Default tap →
  `NotificationRoute` → the SwiftUI path. `FIX` → foreground with `fixConnectionId`.
- **Mute / Mute all on iOS** [R1-13, R1-14]. All inside one `beginBackgroundTask` (iOS gives a background launch
  about 30 s):
  1. PUT. The alert is **not** removed yet, so while the request runs (or if it fails) the person still has the
     alert and its Mute action, rather than a gap.
  2. Success → remove the delivered alert by its identifier (`nid`) and post the local `MUTE_DONE` confirmation
     (`Groceries muted for December` / `No more Groceries budget alerts this month.`, with Undo).
  3. Failure → wait 30 s inside the same background task and retry once (task 1 §2.1). During the wait, a passive
     local notification `Muting Groceries…` (no action, identifier `muting-<nid>`) shows that the tap was received;
     it's removed when the retry ends. Second failure → `Couldn't mute Groceries` + `AppError.message`; the original
     alert stays, so Mute can be tapped again later.
  4. **Removing `MUTE_DONE` after 10 s:** the app keeps the background task open until 10 s after posting it, then
     removes it and ends the task (step 2 happens well inside the ~30 s budget; after a retry, step 3's budget is
     used first and the removal may not run). If iOS suspends the app earlier, the confirmation simply stays in
     Notification Center. That's acceptable because its text stands on its own: it says what happened and for how
     long, and its Undo still works. While the app is in the foreground, the 10 s removal always runs.
- **Sign-out:** `Messaging.messaging().deleteToken`, `removeAllDeliveredNotifications()`,
  `removeAllPendingNotificationRequests()`, `UIApplication.shared.unregisterForRemoteNotifications()` (local, works
  offline), clear `PushTokenStore`. The offline shared-phone case is in §4.2 [R1-7].

## 7. Security and privacy

- **Credentials:** FCM uses the Cloud Run service account's identity (IAM role `firebasecloudmessaging.admin`, granted
  by `setup.sh`). No service-account key file is created anywhere. The APNs key lives only in the Firebase console.
  Secret Manager gets nothing new.
- **Content:** spending amounts and names, never balances (task 1 §7; the shared allowlist test). Text passes through
  Google (FCM) and Apple (APNs) as plain notification content, as with any push; accepted with the [M] decision to
  show amounts.
- **Tokens:** personal data; caller-scoped endpoints, never returned, never logged in full, unique per device row,
  cleared on every sign-out path, cascade on account deletion (§4).
- **Recipient guard** on both apps (§6) against stale tokens and backend mix-ups.
- **Ownership:** delivery reads only the recipient's own devices and the recipient's data owner's rows (task 1's
  evaluator already scopes by owner and `Visibility.kt`'s sets). No new user-facing reads.
- **Local and tests:**
  - `PUSH_SENDER`: `log` (default when `APP_ENV=local`), `fcm`, `off`. `AppConfig` refuses to start in production
    with anything but `fcm`, except `log` together with `PUSH_DARK_LAUNCH=true` during rollout phase N2 (§10). `log` writes one INFO line per device (type, nid, device id, title) and marks the batch
    `sent`, so the whole pipeline runs locally against Sandbox data.
  - Opt-in real sends locally (decided [M2], §11): `PUSH_SENDER=fcm` with `FCM_ACCESS_TOKEN_SOURCE=gcloud`, which shells out to
    `gcloud auth print-access-token` (cached 50 min). No key file. The recipient guard keeps a phone that also has the
    cloud build from showing local notifications as real ones.
  - Tests: `RecordingPushSender` with scripted per-token outcomes (200, `UNREGISTERED`, 429 with `Retry-After`, 503,
    timeout, `THIRD_PARTY_AUTH_ERROR`).
  - `POST /v1/dev/notifications/test {type}`: local only (dev sign-in on, like `/v1/dev/reset`): sends one sample of
    each type to the caller's devices through the configured sender, for client work. Registered only when
    `devAuthEnabled` is true (which `AppConfig` already allows only with `APP_ENV=local`), in the same block as
    `/v1/dev/reset`; pinned by a test [R1-8].
- **Plaid:** no Plaid calls anywhere in delivery. E2 reads `plaid_items.status`/`reauth_since` only, so Sandbox and
  Production (and Trial vs paid) are unaffected. A local backend never sends for production data, because local has
  none.

## 8. Data needs and migrations

Next free migration number is V27. Flyway runs without `outOfOrder`, so **numbers follow ship order** [R1-9]: all
three ship together in N1 (§10), in this order (the E2 backfill writes log rows). Anything a later phase needs takes
the next free number at that time; no migration is reserved for a later phase.

| Migration | Contents |
|---|---|
| `V27__push_tokens.sql` | `ALTER TABLE devices ADD COLUMN push_token text, ADD COLUMN push_token_updated_at timestamptz`; `CREATE UNIQUE INDEX devices_push_token ON devices (push_token) WHERE push_token IS NOT NULL` |
| `V28__notifications.sql` | Task 1 §5 and §10: `notification_settings` (+ `upcoming_ran_on`, `digest_ran_on`, `last_digest_at` [T3]), `notification_off_categories`, `notification_mutes`, `notification_muted_series`, `notification_log` (+ `batch_id`, `claim_token`, `delivered_to`, `last_error` [T3, R1-2]; unique key; indexes `(status, send_after)`, `(batch_id)`, `(created_at)`) |
| `V29__reauth_since.sql` | Task 1 §2.2: `plaid_items.reauth_since`, backfill, `silent` E2 rows for each backfilled item's owner (and a default settings row for them) |

| Need | Kind | Status |
|---|---|---|
| `POST` / `DELETE /v1/devices/push-token` | endpoints | new; README + `ApiSpec` |
| `POST /internal/notifications/tick` | internal route | new; `AUTH_INTERNAL` |
| `POST /v1/dev/notifications/test` | local-only route | new; README "Local only" row |
| `PUSH_SENDER`, `FCM_ACCESS_TOKEN_SOURCE` | config | new; `.env.example` gets `PUSH_SENDER=log` |
| `setup.sh`: enable `fcm.googleapis.com`, IAM role for `$API_SA`, `PUSH_SENDER: "fcm"` in the env file, Scheduler job `notifications-tick` | infra | new |
| `alerts.sh`: tick-absence policy | infra | new |
| Firebase console: APNs key for `com.qualityspend.app.dev` (Individual team) | Matt | manual, once |
| Everything in events §10 and settings §7 | | as specified there |

## 9. Tests

- **Shared (`shared:jvmTest`):** `PushPayload` build → parse round trip for every type; unknown `v`/`type` → null;
  allowlist (no key outside it, no balance input); worst-case size < 2 KB; iOS action labels; the new `NotificationCopy`
  strings.
- **Backend, tokens:** register sets the current device only; a token held by another person's device moves (the old
  row cleared); web → 400; DELETE idempotent; `revokeDevice`, `revokeOtherDevices`, idle marking clear tokens; a
  re-admitted device has none; `DELETE /v1/me` removes them; the send query skips revoked, idle-but-unmarked and web
  rows; first token runs the baselines once (second device doesn't); the concurrency tests in §4.2 (two first
  registrations, baseline vs real crossing, token collision retry and 409) [R1-4]; the shared-phone move revokes the
  old person's row [R1-7]; the idle boundary tests in §3.3 (59 d 23 h 56 min vs 60 d, the 5-minute write throttle)
  [R1-3].
- **Backend, sender:** FCM request JSON golden per event per platform (priority, TTL, collapse key, category,
  thread-id, interruption level, no `notification` block on Android); error mapping table (§3.3) including
  "clear only if the token still matches"; `INVALID_ARGUMENT` that doesn't name the token → `BadPayload`, token kept,
  batch `failed` at once with no retry [R1-8]; a 429 with `Retry-After: 600` after attempt 1 → `send_after` is 10 min,
  not 1 min [R1-8]; E1 TTL at month end in `America/Chicago`, `Asia/Tokyo` and `Pacific/Auckland` (a send at 23:30
  local on the last day gets 30 min; mid-month gets 24 h), and E3's end-of-day TTL in the same zones [R1-8].
- **Backend, sender contract** [R1-8]: one abstract `PushSenderContractTest` run against `RecordingPushSender`,
  `LogPushSender` and `FcmPushSender` (the last against a fake FCM HTTP server): same `SendOutcome` for accepted,
  each error class, timeout; `LogPushSender` always accepts and never logs a token. So the fakes can't drift from FCM.
- **Backend, pipeline:** inline send after commit (not inside the transaction); send budget exceeded → the row stays
  claimed and the tick reclaims it after 2 min, once; fencing by `claim_token` (a stale sender's sent / backoff /
  failed write changes nothing, also when the row is no longer `pending`) [R1-2]; all-transient → backoff 1 min,
  5 min, then `failed` + one ERROR, `attempts = 3`, exactly 3 sender calls; a stale claim at `attempts = 3` → `failed`
  (`abandoned`) with no 4th call; a deferred release counts as attempt 1 [R1-1]; partial success → `sent`; no devices →
  `sent`, `delivered_to = 0`.
- **Backend, tick:** release batches per person and family; two concurrent ticks → each row and each person-day once;
  E3 lateness (runs later that day), E4 lateness (skips after 2 h and still counts the purchases next day); quiet-hours
  defer from a daily run; DST spring and fall; two family members in different zones; the overrunning tick in §3.4
  (40 s cut-off, timed-out batches reclaimed once, a second pass never re-sends) [R1-6]; a crash after the E3/E4 day
  claim commits → rows reclaimed and sent once [R1-5]; `last_digest_at` moves only on `sent`, to the text-build time
  (late skip, dropped and failed leave it; a purchase arriving between build and send is in the next digest; none
  counted twice) [R1-5]; housekeeping deletes only 13-month-old rows.
- **Backend, config:** production with `PUSH_SENDER` ≠ `fcm` fails to start (except `log` with
  `PUSH_DARK_LAUNCH=true`); `/v1/dev/notifications/test` exists only when `devAuthEnabled` (404 otherwise, including
  local with dev sign-in off) [R1-8]; `/internal/notifications/tick` rejects non-invoker tokens.
- **Android (unit, Robolectric where needed):** payload → `Notification` (channel, tag, public version, action
  intents, InboxStyle, `setAuthenticationRequired(false)` on Mute / Undo [R1-12]); recipient guard drops when signed
  out, and when the stored device id changed (A's `to` after B signed in, and during the gap before B's registration
  returns) [R1-7]; `PushTokenSync` decisions (changed, stale, same); sign-out clears the store first, then
  notifications and work, and enqueues `push-token-delete`; receiver → `Muting Groceries…` on the same tag, then
  expedited work → confirmation with Undo, or `Couldn't mute…` after the last retry [R1-11]. No Paparazzi changes (no
  Compose UI).
- **iOS:** categories registered with the right actions, options (`[]` for Mute / Mute all / Undo, `.foreground` for
  Fix) and placeholders [R1-12]; payload parse and guard; routing; mute: alert kept until the PUT succeeds, then
  removed and `MUTE_DONE` posted; first failure → `Muting…` then retry; second failure → `Couldn't mute…` with the
  alert still there [R1-14]; `MUTE_DONE` removed after 10 s while the background task lives [R1-13]; sign-out
  cleanup including `unregisterForRemoteNotifications`.
- **Manual, once per platform (checklist in the build PR):** app killed, Doze (`adb shell dumpsys deviceidle
  force-idle`), locked phone with hidden content, channel off, permission denied, sign-out offline, token rotation
  (`deleteToken` then relaunch), mute from the lock screen, Fix connection; iOS: whether a push queued before an
  offline sign-out still shows after `unregisterForRemoteNotifications` (§4.2) and whether `MUTE_DONE` is removed
  after a background launch (§6.2).

## 10. Rollout (one /review-council build each)

| Phase | Scope | Exit |
|---|---|---|
| **N1 Backend core** [R1-9] | V27–V29; settings and mute endpoints (task 1 §5); **token endpoints and the registration rule (§4)**, token clearing on every sign-out path; evaluator, log, claim/fence, tick, `LogPushSender`, `RecordingPushSender`, the dev-test route; README, `ApiSpec` and `shared/CONTRACT.md` updates for all of these | Backend and shared tests green |
| **N2 Dark launch** [R1-9] | Deploy with `PUSH_SENDER=log` in production (allowed only with `PUSH_DARK_LAUNCH=true`), the Scheduler job and the absence alert. **Android ships token registration only**: `firebase-messaging`, `PushTokenSync`, `PushTokenStore`, sign-out cleanup with `push-token-delete`; no messaging service, channels or display yet (nothing is sent, so nothing would arrive). Matt installs that `cloud` build, so his first registration runs the real baselines | A week of log lines matches what Matt expected: baselines silent at registration, no floods, sensible times and batching |
| **N3 FCM + Android display** | `FcmPushSender`, IAM role and API in `setup.sh`, `PUSH_SENDER=fcm`; Android messaging service, channels, routes, actions, mute flow, WorkManager; task 2's Android settings screen (the only place the app asks for permission [M2]) can land in the same phase or next | Matt's phone gets each type via `/v1/dev/notifications/test` locally (opt-in `gcloud` sends [M2]), then real ones on `cloud` |
| **N4 iOS** | Messaging SDK, capability and APNs key on `.dev`, categories, actions, routes, iOS token registration; settings screens (task 2). iOS registrations join a person who already has an Android token, so they don't re-baseline (§4.2) | Same checks on Matt's iPhone, plus the two iOS manual checks in §9. The real bundle id's capability waits for G1 |
| Later | Cross-device dismiss (not in v1 [M2], §11), locales | |

## 11. Decisions (Matt, Dec 16 2026) [M2]

1. **iOS mute label:** `Mute for this month` / `Mute all for this month` on iOS (the title already names the category);
   Android keeps `Mute Groceries for this month`. No Notification Service Extension.
2. **Clearing on other devices:** not in v1. An alert acted on from one phone stays on the other until dismissed;
   revisit if it annoys.
3. **Real sends from a local backend:** yes, opt-in only (`PUSH_SENDER=fcm` with `FCM_ACCESS_TOKEN_SOURCE=gcloud`,
   Matt's `gcloud` login, no key file). Default stays `log` (§7).
4. **Dark launch (N2):** yes, one week of logged-only sends in production before FCM is turned on (§10).
5. From tasks 1 and 2, nothing here changes: no `reauth_reminder` event (one E2 per episode), the Upcoming minimum
   defaults to `$25` (a settings-row default, no delivery change), and the permission ask lives only on the
   Notifications screen (no Overview card ships in N3/N4).

## As built (N1a, Dec 16 2026)

- `POST` / `DELETE /v1/devices/push-token` are rate-limited to 3 a second per device, and refuse `web` on both
  (`push_unsupported`). A unique-index collision retries once, then 409 `push_token_conflict`.

## As built (N1b, Dec 16 2026)

- `PUSH_SENDER` takes `log` or `off` until FCM ships (`fcm` refuses to start: "not built yet, N3"). Outside local, unset
  means `off` (nothing evaluated or sent) so N1b deploys without setting it; `log` there needs `PUSH_DARK_LAUNCH=true`.
  N3 adds `fcm` and the "production must be `fcm`" rule.
- On Google Cloud (cloud settings present), any `PUSH_SENDER` but `off` refuses to start unless
  `NOTIFICATIONS_TICK_SCHEDULED=true`: nothing else runs `/internal/notifications/tick` there. The `notifications-tick`
  Scheduler job must exist before the N2 dark launch, and N2's `deploy/setup.sh` sets that flag together with the job.
- A daily time in the spring-forward gap is resolved to the transition (02:30 → 03:00, as events.md §3.2 says);
  `ZonedDateTime.of` alone would give 03:30.
- `RecordingPushSender` lives in the backend's test sources; the contract test runs it and `LogPushSender` (FCM joins in N3).
- Pieces are `service/notify/`: `NotificationEvaluator`, `NotificationDispatcher`, `NotificationTick` (+ `NotificationTicker`),
  `PushSender`, and `NotificationPipeline` (the `NotificationHooks` implementation; `spendingChanged(owner, touched
  category-months, actor, historyReady)` is the hook every spending write and sync calls after commit).
- E1 with "Over budget" switched off still writes the over row, as `silent` (the same as its baseline would).
- `NotificationCopy` has no `locale` parameter yet (English only; nothing to pass).
- events.md §2.1's "longest label is 29 characters" is off: `Mute <14 characters> for this month` is 34.

## As built (N2, Dec 16 2026)

- The `notifications-tick` job runs **every 5 minutes** (Matt's call), not every minute: quiet-hours releases,
  retries, reclaims and the daily Upcoming and digest runs can be up to 5 minutes late. The 1- and 5-minute backoffs
  and the 2-minute reclaim stay as minimums, so in practice each happens at the next tick. Local development still
  ticks every minute in-process. The tick-absence alert waits 20 minutes (4 missed runs) before emailing.

## As built (N3a, Dec 23 2026): the FCM sender

- `cloud/FcmPushSender.kt`: FCM HTTP v1 `messages:send` over the backend's Ktor client, no Firebase Admin SDK. Its own
  4 s call timeout (under the dispatcher's 5 s) answers `timeout`; network errors `network`; a failed token fetch
  `auth`. Nothing throws, and log lines carry the device id, never the token or the text.
- **IAM:** a custom role `qsFcmSend` with only `cloudmessaging.messages.create` for `qs-api` (like `qsAuthUserDelete`),
  not `roles/firebasecloudmessaging.admin` as §2.2 and §7 say. `setup.sh` also enables `fcm.googleapis.com`.
- **Error table (§3.3) as mapped:** `UNREGISTERED`, `SENDER_ID_MISMATCH`, and `INVALID_ARGUMENT` whose `BadRequest`
  names `message.token` → `TokenDead`; any other 400 → `BadPayload` (detail = code, message, field names; FCM doesn't
  echo values); `THIRD_PARTY_AUTH_ERROR` and 401/403 on our credential → `Transient` + ERROR log; **a 404 without
  `UNREGISTERED`** (a wrong project or URL) → `Transient` + ERROR, never a cleared token; 429/5xx → `Transient` with
  `Retry-After` (seconds or HTTP date).
- **iOS payload:** shared `PushPayload.routing()` (the keys in `PushPayload.ROUTING_KEYS`: `v`, `type`, `nid`, `to`,
  `categoryId(s)`, `categoryName`, `month`, `itemId`, `seriesId`, `transactionId`) goes in `message.data`, which FCM
  delivers as top-level keys beside `aps`; title and body are only in `aps.alert`. iOS parses it with
  `PushPayload.parseRouting` → `PushRoute`; Android parses the full map with `PushPayload.parse`
  (shared/CONTRACT.md). `apns-expiration` = `sentAt` + TTL, in seconds.
- **Production rule (§7), amended:** on Cloud Run (`K_SERVICE`) `PUSH_SENDER` must be set: `fcm`; `log` with
  `PUSH_DARK_LAUNCH=true` (keeps deciding and logging, sends nothing); or an explicit `off`, the emergency kill switch
  (stops everything: nothing evaluated, logged or sent; it needs no tick job). Unset, unknown values and `log` without
  the dark launch refuse to start. Outside Cloud Run with `APP_ENV≠local` (tests, other hosts) unset still means `off`.
  Production stays on the dark launch (`log`) until `setup.sh` is switched (its comment says how).
- **Local opt-in (§11 decision 3):** `PUSH_SENDER=fcm` needs `FCM_ACCESS_TOKEN_SOURCE=gcloud` off Google Cloud
  (`metadata` is the default on it; `gcloud` refuses on Cloud Run). `GcloudAccessTokens` shells out to
  `gcloud auth print-access-token`, reuses it for 50 minutes, and the sender adds `x-goog-user-project:
  FIREBASE_PROJECT_ID`, since user credentials otherwise bill gcloud's own OAuth project, where FCM isn't enabled.
- Tests: `FcmPushSenderTest` (request JSON per platform, the error table, timeout, network, auth, no token in logs,
  token caching); `PushSenderContractTest` runs `FcmPushSender` against a mock FCM for every scripted outcome.

## As built (N3 P2, Dec 23 2026): Android display

- `core/push/`: `QsMessagingService` (parse → recipient guard → post), `PushNotifier` (NotificationCompat, channels,
  intents), `NotificationActionReceiver` and one `MuteWorker` for Mute, Mute all and Undo (an `undo` flag, not a separate
  `UnmuteWorker`; unique work per `nid` with REPLACE, so an Undo cancels a mute still waiting), `NotificationOpens` (the
  tap waiting for the signed-in shell). The platform-free parts are shared: `display/PushNotifications` (payload →
  notification, the mute flow's states, the guard) and `repo/NotificationOpening` (`MuteRunner`, Fix connection and
  series outcomes). Notification opens always make a new back stack entry (no `launchSingleTop`), so Fix connection
  while on Accounts still launches Link. WorkManager `work-runtime-ktx` 2.11.2 (minCompileSdk 35, AGP 8.6+;
  `work-testing` for tests).
- The recipient guard reads only `PushTokenStore.registration()?.deviceId` (cleared first at sign-out), not the auth
  state, which isn't known yet in a cold process.
- The mute job retries offline and 5xx errors (shared `NotificationMutes`) with exponential backoff from 30 s, for an
  hour after the tap; a `month_closed` answer removes the notification (the mute has ended either way).
- `POST_NOTIFICATIONS` is declared again (the N2 `tools:node="remove"` is gone); nothing asks for it until P3's sheet.
- `AccountsRoute(fixConnectionId)` and `UpcomingRoute(seriesId)` are read once in their ViewModels. A series gone from
  the list says `NotificationCopy.seriesGone(merchant)`; the payload carries no merchant, so a series missing from both
  the list and the hidden merchants reads "That charge isn't coming up anymore."
- Not built in P2: the `push-token` / `push-token-delete` WorkManager jobs (registration still runs on each start, and
  `deleteToken` is best effort), and E4's "reviewed meanwhile → open the list instead".

## As built (N4, Dec 23 2026): iOS display

- `ios/QualitySpend/Core/Push/`: `PushCenter` (delegate, categories, token, sign-out) and `NotificationResponder` (guard,
  routes, mute flow). `AppDelegate` (`@UIApplicationDelegateAdaptor`) now owns the `AppContainer`, so the delegate is set
  in `didFinishLaunching`. Shared additions: `PushNotifications.muteRequest(route)`; iosMain `UserDefaultsPushTokenStore`
  and `IosPush`.
- The retry is MuteRunner's: the second try, after **8 s** (not §6.2's 30 s, which with two calls would outlast iOS's
  ~30 s background budget), runs with `tappedAt` a full retry window back, so it answers with the failure instead of
  `Retry`. The confirmation isn't removed by a 10 s sleep (step 4) either: the next foreground or launch removes
  confirmations over 10 s old; Undo removes it at once. The background task's expiry handler calls the delegate's
  completion and ends the task. Local notices: `muting-<nid>`, `mute-done-<nid>`, `mute-failed-<nid>`,
  `undo-failed-<nid>`; they carry the shared `MuteRequest.encode()` and the `to` they were posted for, so the shared
  guard (`PushNotifications.accept`) covers them too. Android's intents and MuteWorker input use the same codec.
- Tokens are FCM registration tokens (`Messaging.token()`), which the pinned 13.2.0 SDK marks deprecated in favor of
  installation-id registration; the server sends to tokens, so this stays until the backend changes.
- No team yet (gate G1): the `.dev` configurations carry `aps-environment`, registration fails quietly. Debug in the
  simulator accepts `to: "simulator"` for `ios/dev/push/*.apns`.

