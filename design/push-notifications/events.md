# Push notifications, part 1: events, rules, copy and settings model (rev 2)

Status: plan, not built. Android and iOS; web is out of scope. This is task 1 of 3:
- **This file:** every event, its trigger, dedupe, batching, copy, tap destination, actions, defaults, and the
  settings model (fields, defaults, ranges).
- Task 2 (`design/push-notifications/settings.md`, with mockup): the settings screens.
- Task 3: backend delivery (FCM / APNs, device tokens, the job runner).

Matt's settled decisions are marked **[M]** and aren't reopened here. Rev 2 answers review round 1; its fixes are
marked **[R1-n]**. Matt's answers to the open questions (Dec 16 2026) are marked **[M2]** and recorded in §12.

## 0. Decision summary

- **Four events.** Each person has their own switches [M]. Each event fires once per "thing" (§3), never on a timer
  that repeats.

| # | Event | Fires when | Default | Who |
|---|---|---|---|---|
| E1 | **Over budget** (with an optional "nearing" warning) | A spending change moves a budgeted category past 100% (or past the person's warn %) in the current month | Over: **on**. Warn: **off** | Owner and members |
| E2 | **Bank needs re-auth** | A connection goes from Connected to needs re-auth | **on** | **Owner only** [M] |
| E3 | **Upcoming charge** ("bills due soon") | A recurring series' first possible date is N days away | **on**, 2 days before | Owner and members |
| E4 | **Purchases to review** (daily digest) | At the person's digest time, if new purchases are waiting | **off** [M] | Owner and members |

- **"Bills" means Upcoming series, not the Bills sheet.**
  - Budgets › Bills cards have no dates. A card is a month's amount: imported, summed from a label, or typed. Nothing
    on it says *when* a bill is due, so "due soon" can't be computed from it.
  - Upcoming (`/v1/upcoming`, built) has, for every recurring charge, an `expectedOn`, `earliest`, `latest`,
    `dateKind`, `status` and a usual amount, all computed on the server.
  - The bills people care about (Xcel, AT&T, insurance) are recurring card charges and already show up there. So E3
    is "an Upcoming series is coming up", and its user-facing name is **Upcoming charges**, to match the Overview card
    and screen.
  - Bills paid outside the card (rent by check) aren't in Upcoming, and Bills cards get no due day in v1 [M2] (§12).
- **The server writes all notification text**, using shared `NotificationCopy` (the backend already depends on
  `shared`). Android and iOS show the same words even when the app isn't running. The apps write only the mute
  confirmation, the undo and the mute failure (§2.1), and those strings also come from `NotificationCopy`.
- **Spending amounts appear; balances never do** [M]. No event uses a balance, Free to spend, set-aside or retirement
  amount. Hide balances doesn't change any notification (§7).
- **Taps reuse existing screens.** Each core flow is 1 tap on Android (§1). Two routes gain an optional argument:
  `UpcomingRoute(seriesId)` and `AccountsRoute(fixConnectionId)`.
- **Quiet hours are on by default, 22:00–07:00**, in the person's time zone. Anything that comes due during quiet hours
  waits until they end. It's checked again before sending and dropped if it's no longer true (§4.3).

## 1. Goal and flows

Each person hears only what they've asked for, at most once per thing, and gets from the notification to the fix in
one tap.

| Flow | Steps | Taps (Android · iOS) |
|---|---|---|
| See why a category is over | Tap the notification → that category's purchases and graph (`CategoryTransactionsRoute`) | 1 · 1 |
| Mute that category for the rest of the month | Tap **Mute Groceries for this month**. On Android the newest notification is expanded with its action showing; if the system has bundled it, expand it first. On iOS, long-press, then tap the action [R1-9] | 1 (2 if bundled) · 2 |
| Undo a mute | Tap **Undo** on the confirmation that replaces the alert (Android) or arrives as a local notification (iOS) [R1-9] | 1 · 2 |
| Several categories went over at once | One notification. Tap it → Budgets › Spending for the month, or tap **Mute all for this month**. To mute only some of them: wait for the next single alert, or use the per-category switches in settings (task 2) [R1-10] | 1 · 1 (2 for the action) |
| Fix a bank (owner) | Tap **Fix connection** → the app opens straight into Plaid Link update mode | 1 · 2 (+ Plaid's steps) |
| See where a broken bank is (owner) | Tap the notification body → Accounts, with the re-auth row pinned | 1 · 1 |
| See one upcoming charge | Tap → Upcoming screen with that series' sheet open | 1 · 1 |
| See several upcoming charges | Tap → Upcoming screen | 1 · 1 |
| Review new purchases | Tap the digest → the newest waiting purchase in review mode. Mark reviewed auto-advances; Back returns to Transactions › Needs review (§2.4) [R1-13] | 1, then the usual 2 per purchase |
| Turn one event off from the shade (Android) | Long-press → the system's channel switch | 2 |
| Change thresholds, quiet hours, times | In-app settings (task 2) | n/a |

## 2. Events

All amounts use shared `Money.format()` ("$42.18", "$1,204.00"), as everywhere else. Category, merchant and bank
names are the ones the app already shows.

### 2.1 E1: Over budget (and the optional warning)

**What counts:** the categories and totals Budgets shows for the month (`BudgetService`, over
`SPENDING_TRANSACTIONS`, carry-in included).
- Only lines with a budget (`status != no_budget`) and categories that aren't archived.
- Uncategorized never counts.
- "Over" is the line's `status == over`: `remaining < 0`, where the limit is budget + carry-in.
- "Warn" is the line's uncapped `percent ≥ warnPercent` while it's not yet over.

**Trigger: a crossing caused by a spending change, in the current month only.**
- **When it's evaluated** [R1-2]: after the change **commits**, never inside the write's own transaction.
  - The evaluator reads committed totals for the touched category-months, so a rolled-back edit can't alert.
  - It runs after anything that changes a category's spent total:
    - a sync that adds, updates or removes transactions;
    - a person's single or bulk edit (category, split, exclude);
    - Run all rules, and apply-to-past.
  - Budget edits (raise or lower), rollover switches and archiving don't trigger anything by themselves. The next
    spending change sees the new state.
  - Carry-in changes come from last month's spending or budget. They are evaluated the same way: only when a
    spending change touches *this* month's line [R1-8].
- **Current month** is the month of today in the *recipient's* time zone. A December purchase that posts on Jan 2 can
  push December over, but nothing is sent: December is closed, and Budgets shows it.
- **Fire-once:** one log row per `(person, event, category, month)`, where event is `budget_warn` or `over_budget`
  (§3.1).
  - Once a row is `sent`, nothing more is sent that month. That holds even if a refund, split or exclude takes the
    category back under and a later purchase pushes it over again.
  - A new month is a new row. Month rollover needs no job.
  - If one change crosses both levels, only **over** is sent. The warn row is written as `silent`, so a warning never
    arrives after the over alert.
- **The person who made the change** [R1-4]:
  - The **actor** is the signed-in person whose request committed the change. That covers a single or bulk edit,
    Run all rules and apply-to-past, since each is an explicit in-app action. A sync (webhook, scheduled run, or
    Sync now) has **no actor**: the bank's data changed, not the person's choice.
  - The actor's row is written as `silent`: they're in the app, and the Budgets row shows it. Every other family
    member is notified as usual.
  - **Two people editing at once:** each commit runs its own evaluation, carrying its own actor. The first evaluation
    to see the crossing inserts every recipient's row; the other one conflicts and does nothing. So the crossing
    belongs to whichever commit was evaluated first. In the rare tie, the person who made the second edit may get an
    alert about a change they helped make. That's accepted; the result is still exactly one decision per person.
- **Baseline: rows written as `silent`, so nothing old floods in** [R1-5]. When any of these happens, each category
  already past a level this month gets a `silent` row:
  - the person turns E1 (or the warning) on, or lowers `warnPercent`;
  - the person's first device registers for push;
  - the person joins a family (the owner's months are new to them);
  - transactions arrive from an item whose `plaid_items.history_ready` is false. That is the per-item flag the
    sync already sets when Plaid's history is complete. While it's false, the item is importing back-dated history,
    and every category-month those rows touch is baselined instead of alerted.
- **Muted:** nothing is sent while `(person, category, month)` is muted or the category is in the person's
  "never alert" list. The row is still written as `silent`, so unmuting doesn't replay anything.

**Batching** (one change can push several categories over) [R1-10]:
- **1 crossing in one evaluation run:** a single notification with the **Mute [category]** action.
- **2 or more:** **one combined notification** with one action, **Mute all for this month**, which mutes each
  listed category. Tapping the notification opens Budgets › Spending for the month.
  - There's no per-category action here, on purpose. Android allows 3 actions, but three category names don't fit.
  - Muting just one of them is a gap that's documented: it's reachable from the category switches in settings
    (task 2), or from that category's next single alert.
- E1 notifications aren't put in an app-defined Android group. Each run's notification stands alone, so its action
  shows whenever it's expanded.
  - If the system bundles 4 or more of the app's notifications, a child's action needs one expand tap first (§1).
  - On iOS, E1 uses `threadIdentifier` `over-budget` for grouping in Notification Center only.

**Copy:**

| | Title | Body |
|---|---|---|
| Over | `Groceries is over by $42.18` | `$642.18 spent of $600.00 in December.` |
| Warn | `Groceries is at 82% of its budget` | `$108.40 left for December, 15 days to go.` ("1 day to go"; on the last day: "Last day of the month.") |
| Combined (2) | `2 categories went over budget` | `Groceries and Dining out.` |
| Combined (3+) | `3 categories went over budget` | `Groceries, Dining out and Gas.` (5 or more: `Groceries, Dining out, Gas and 2 more.`) |
| Android lock-screen public version | `Over budget` / `Budget warning` | none (no category, no amounts) |

- The title matches the existing `overBudgetNote()` wording ("Dining out is over by $39.40 this month").
- "of $600.00" is the line's limit, budget plus carry-in: the same number its Budgets row measures against.
- When warnings and over alerts are mixed in one run, the combined title says `went over or near budget`.

**Action: Mute for this month** [M] [R1-11]
- **Label:** `Mute Groceries for this month` when the category name is 14 characters or fewer, else
  `Mute for this month` (the title already names the category). Combined: `Mute all for this month`.
  - The longest label is 29 characters, and it's the notification's only action, so it gets the whole action row.
    At 1.5× font on a 360dp phone, 29 characters fit on one line.
  - Built by `NotificationCopy.muteAction(name)`.
- **What it does:** silences that category's E1 alerts (both levels) for the person until the month ends in their
  time zone. It's stored as `(person, category, month)`, so it expires on its own: next month is a different key.
- **The request** [R1-1]: `PUT /v1/notifications/mutes/{categoryId}/{month}`.
  - It's added to the README API table and `ApiSpec`. Both platforms send the `month` **carried in the payload**, not
    the device's current month.
  - The server accepts the person's current month or the **previous** month. A mute tapped at 23:55 and retried after
    midnight gets 200 and changes nothing, because that month has ended. Any other month → 400.
  - It's idempotent, so two devices muting at once is fine. `DELETE` on the same path undoes it.
  - `DELETE` takes the same months: current → 204 (unmuted), previous → 204 and no change (the mute already ended),
    older → 400 `month_closed`. The settings screen treats `month_closed` as "already ended", not as an error
    (settings.md §3.1) [settings R1-4].
- **It runs in the background**; no app screen opens.
  - **Android:** `BroadcastReceiver` → expedited `WorkManager` job → PUT. The alert is replaced by a silent
    confirmation (auto-dismissed after 10 s): title `Groceries muted for December`, body
    `No more Groceries budget alerts this month.`, action **Undo** (DELETE).
  - **iOS** [R1-9]: a `UNNotificationAction` without `.foreground`. In `didReceive`, the app sends the PUT inside a
    background task, removes the alert, and posts a **local** notification with the same title and body. It has
    category `MUTE_DONE` with a background **Undo** action, and the app removes it after 10 s while it's running.
    Undo is long-press + tap (2 taps).
  - **Failure:** WorkManager retries with backoff for up to 1 hour. iOS retries once, after 30 s (a background task
    can't wait longer). If it still fails, a local notification says: title `Couldn't mute Groceries`, body
    `AppError.message` (it's a save). Tapping it opens the category's purchases.

**Tap:** `CategoryTransactionsRoute(categoryId, month)`, over the Budgets tab (Spending, that month), so Back goes
to Budgets. This matches the rule that phone Budgets rows open the category's purchases. Combined:
`BudgetsRoute(view = "Spending", month)`.

### 2.2 E2: Bank needs re-auth (owner only) [M]

**Trigger:** a connection's `plaid_items.status` moves from `connected` to `login_required` or
`pending_disconnect`.
- **One writer** [R1-7]: every status change goes through `SyncService.markStatus` (already used by the webhook
  handler in `ConnectionService` and by sync's `ITEM_LOGIN_REQUIRED` path).
  - `reauth-complete` is moved onto it too, so no other code writes `status`.
  - In the same `UPDATE`, it sets
    `reauth_since = CASE WHEN status = 'connected' THEN NULL ELSE COALESCE(reauth_since, now()) END`.
    So the episode start is set only when it's null, and cleared only on `connected`.
  - After commit, the move from connected → not connected calls the E2 evaluator.
- **Episode** runs from that move until the item is `connected` again (`LOGIN_REPAIRED` or `reauth-complete`).
- **Fire-once:** one log row per `(owner, reauth, item, reauth_since)`.
  - Sync retries, duplicate webhooks, and Sync now hitting `needs_reauth` again all land on the same row.
  - `pending_disconnect` → `login_required` keeps the same `reauth_since`, so it's the same episode and nothing new is
    sent. The app's re-auth row is already showing.
- **No reminder** [M2]: one alert per episode, however long the bank stays broken. There's no `reauth_reminder`
  event; the pinned re-auth rows on Overview and Accounts carry it after that.
- **Flapping:** if the item reconnects and breaks again within 24 hours of the last sent E2 for that item, the new
  episode's row is `silent`.
- **Baseline** [R1-5, R1-7]:
  - Turning E2 on, or the first device registering, while an item is already broken writes its row as `silent`.
    Overview's pinned re-auth card already says so.
  - **Migration:** an additive, nullable `ALTER TABLE plaid_items ADD COLUMN reauth_since timestamptz`, then backfill
    `reauth_since = now()` where `status <> 'connected'`. The same migration inserts a `silent` E2 row for each
    backfilled item's owner, so shipping the feature doesn't alert about banks that were already broken.
- Members never get E2. Their settings have no E2 field (§5), and the server never sends it to them.
- Whether an account is hidden doesn't matter: the connection is what's broken, and every account on it stops
  syncing.

**Copy.** The name is the **institution name** ("BCU"). Connection names carry "••4417", which TalkBack and
VoiceOver read as "bullet bullet". With two connections at the same institution, add `, card ending in 4417` (or
`, account ending in`).

| Status | Title | Body |
|---|---|---|
| `login_required` | `BCU needs re-auth` | `Sign in to your bank again so purchases keep syncing.` |
| `pending_disconnect` | `BCU needs re-auth soon` | `Sign in to your bank again before it stops syncing.` |

- Title wording matches Overview's `reauthTitle()` ("… needs re-auth").
- Android lock-screen public version: `Bank connection` / `A bank needs re-auth.`

**Action: `Fix connection`** (an Android action; on iOS a `.foreground` action). It opens the app on
`AccountsRoute(fixConnectionId = itemId)`, which launches Plaid Link in update mode once (read once in the VM, per
ARCHITECTURE › Navigation).
- If the item is already connected when the app opens (fixed on another device), there's no Link, and a snackbar says
  `BCU is connected again.`
- If a member opens it (their role changed since the send), the route ignores the argument and shows Accounts.

**Tap (body):** `AccountsRoute` with the re-auth row pinned. No auto-launch: only the explicit button starts Link.

### 2.3 E3: Upcoming charge ("bills due soon")

**Source:** `UpcomingPlanner` for the family's data owner, with `today` = the recipient's local date. A series is
included only if all of these hold:
- `status == upcoming` (never `late` or `unknown`);
- its `cadence` is Monthly, every 28 days, Quarterly or Yearly. Weekly and Biweekly count only if the person turned on
  `upcomingIncludeWeekly` (default off, since a weekly charge would remind every week);
- `usualCents ≥ upcomingMinCents` (for a varying amount, the usual amount);
- the series isn't muted by the person, and isn't hidden by Not recurring (hidden series aren't in the planner
  output).

**When:** once a day, at the person's `upcomingTime` (default 09:00 local). A series is **due for a reminder** when
`earliest − upcomingDaysBefore ≤ today ≤ earliest`.
- `earliest` is the first day the charge could plausibly come, so a `range` or `around` series reminds before its
  window opens.
- The window catches up: if the job missed a day, the next run still sends while `today ≤ earliest`. After that the
  reminder is skipped; Overview's card carries it.

**Fire-once:** one log row per `(person, upcoming, merchant_key, lastChargedOn)`. That's one reminder per charge being
waited for. The `merchant_key` is the stable part of the series id (§3.1).
- Re-runs and planner recomputes (a usual day moving by one) can't double-fire, because the row doesn't depend on the
  predicted date.
- When the charge arrives (pending counts, as in Upcoming §2.1), `lastChargedOn` changes and the next cycle gets a
  fresh row.
- If the charge comes early, before the reminder day, the next cycle is far off and nothing is sent. That's correct.
- **Baseline** [R1-5]: joining a family, turning E3 on, or the first device registering writes `silent` rows for the
  series that are already inside their reminder window that day.

**Batching:** every series due in the same run goes into one notification.

| | Title | Body |
|---|---|---|
| One, fixed amount | `Netflix, $15.49` | `Expected Thursday, Dec 17.` |
| One, varies | `Xcel Energy, about $84.00` | `Expected Dec 16 to 19.` / `Expected around Dec 18.` / `Expected by Dec 19.` / `Expected today.` |
| Several (collapsed) | `3 charges coming up` | `Xcel Energy, Netflix and AT&T, about $219.49 in all.` (`about` only if any amount varies or any date isn't single) |
| Several (expanded: Android `InboxStyle`, iOS shows the body) | same | One line each: `Xcel Energy, about $84.00, Dec 16 to 19` |
| Android lock-screen public version | `Upcoming charge` / `3 upcoming charges` | none |

- Dates come from shared `UpcomingDisplay`, in a notification variant:
  - absolute dates only, since a notification may be read days later;
  - full weekday names;
  - "to" instead of an en dash, because screen readers speak "–" inconsistently.
- **No actions.** "Not recurring" hides the series for the whole family, with an Undo. Doing that from the shade
  without seeing the series is too blunt. Stopping one series' reminders is in settings (task 2).

**Tap:**
- One series: `UpcomingRoute(seriesId)` opens Upcoming with that series' sheet open, over Overview.
  - If the id is gone (charged meanwhile, or a 404), the screen opens without the sheet and a snackbar says
    `Netflix isn't coming up anymore.`
- Several: `UpcomingRoute()`.

### 2.4 E4: Purchases to review (daily digest), off by default [M]

**When:** once a day at `digestTime` (default 19:00 local).

**Sent only if** the person's review count is ≥ 1 **and** at least one purchase entered Needs review since their
last digest (or since they turned E4 on, or joined the family). An old backlog nobody touches doesn't nag every
evening.
- The count is the same number as the app's review badge (the `needsReview=true` queue, `VISIBLE_TRANSACTIONS`).
- Review state is shared by the family, so one person catching up empties everyone's queue.

**Fire-once:** one log row per `(person, review_digest, localDate)`. `lastDigestAt` is kept for the "new since"
check.

| | Title | Body |
|---|---|---|
| 1 | `1 purchase to review` | `Trader Joe's, $42.18.` |
| 2 | `2 purchases to review` | `Trader Joe's, $42.18, and Shell, $38.00.` |
| 3+ | `5 purchases to review` | `Newest: Trader Joe's, $42.18, and Shell, $38.00, and 3 more.` |
| Android lock-screen public version | `Purchases to review` | none |

The word is "purchases", not the Overview card's "transactions", on purpose. A notification is about new spending,
and it matches the E1 body's "spent".

**Tap: the newest waiting purchase in review mode** [R1-13]. That's `TransactionDetailRoute(newestId, fromReview =
true)`, over `TransactionsRoute(needsReview = true)`.
- **The tradeoff:**
  - Opening the purchase saves a tap, and puts the person straight into the categorize → Mark reviewed →
    auto-advance loop. The fewest-taps rule says to do that.
  - The cost: they don't first see how many purchases are waiting, or which ones. The notification already said how
    many, and Back shows the list.
  - Opening the filtered list instead costs a tap per session and gains only that overview.
- **Pick: open the purchase.** The newest one is the queue's head (the queue is newest first), so auto-advance walks
  the rest in order.
- If that purchase was reviewed meanwhile, the list opens instead.

## 3. Shared delivery rules

### 3.1 The notification log: dedupe, claim and re-runs [R1-2, R1-3]

**One table, real columns** (no opaque key strings):

| Column | Meaning |
|---|---|
| `person_id` | The recipient (FK `users`, `ON DELETE CASCADE`) |
| `event` | `over_budget`, `budget_warn`, `reauth`, `upcoming`, `review_digest` |
| `ref_id` | The category id, plaid item id or `merchant_key`; `''` for the digest |
| `period` | `YYYY-MM` (E1), the `reauth_since` ISO instant (E2), `lastChargedOn` (E3), or the local date (E4) |
| `status` | `pending`, `deferred`, `sent`, `silent`, `dropped`, `failed` |
| `send_after`, `claimed_at`, `attempts`, `sent_at`, `created_at` | Scheduling and the claim |
| `batch_id`, `claim_token`, `delivered_to`, `last_error` [T3] | Added by task 3 (delivery.md §3.2): the notification a row was sent in (its id is the notification id), the claim fence, how many devices accepted it, the last send error code. `attempts` counts claims that lead to a send (delivery.md §3.3) |

Unique key: `(person_id, event, ref_id, period)`.

**Claim, send, reclaim:**
1. The evaluator (after commit, §2.1) runs `INSERT … ON CONFLICT DO NOTHING` with status `pending` and
   `claimed_at = now()`, or `deferred` (quiet hours), or `silent`. Only the instance whose insert returned a row
   goes on. With two instances, exactly one sends.
2. It sends to FCM / APNs, then sets `sent`.
3. **Crash between insert and send:** a sweeper (every minute) reclaims rows that are `pending` with `claimed_at`
   older than 2 minutes, using `UPDATE … SET claimed_at = now(), attempts = attempts + 1 … RETURNING`. Only one
   instance wins that update.
   - It re-checks the event (§4.3) before sending.
   - After 3 attempts the row becomes `failed`. Task 3 logs that and raises an alert.
4. `deferred` rows are claimed the same way once `send_after` passes.

**`dropped` can be revived; `sent` can't** [R1-3]:
- A row dropped at release (§4.3, the event was no longer true) stays in the table as `dropped`.
- A later real crossing of the same key revives it with one conditional statement:
  `UPDATE … SET status = 'pending', claimed_at = now() WHERE <key> AND status = 'dropped' RETURNING`.
  - It's atomic, so one instance wins.
  - Nothing is deleted, so it can't race an insert.
- `sent` and `silent` rows are never revived. That's what makes "refund, then re-cross" send nothing after a real send.
  A crossing that was only deferred and then dropped (the person never saw it) still alerts when it really happens
  again.

**Re-runs:**
- A sync re-run with unchanged data finds no crossing, or finds an existing row, and sends nothing.
- Webhook retries, overlapping syncs, Run all rules twice, and several Cloud Run instances are all safe for the same
  reason.

**Other rules:**
- A person with no registered device still gets rows written, so installing later never replays history.
- Rows older than 13 months are deleted.

### 3.2 Time zone

- Each person's own `users.time_zone` decides:
  - their current month and their "today" for Upcoming;
  - their digest and upcoming times;
  - quiet hours;
  - when a mute ends.
- A member has their own `users` row and zone, so two people in a family can be in different zones.
- If `time_zone` is null (no request with `X-Time-Zone` yet), use the family owner's zone, else `America/Chicago`.
- A device in a new zone updates `time_zone` on its next request (last caller wins, as today). Scheduled sends use the
  zone as of the job run.
- DST: times are local wall-clock.
  - On the spring-forward night, a 02:30 time sends at 03:00.
  - On the fall-back night it sends once, since the row is per date.

### 3.3 Month rollover

- Nothing runs at midnight. The E1 row and the mute both carry the month, so the new month starts clean.
- A deferred E1 from last month that's released after the month ends is `dropped`.
- E3 and E4 don't depend on the month.

### 3.4 Family [R1-5, R1-6]

- Settings, mutes, rows and devices are per **person**. The data (budgets, series, review state, connections) is the
  data owner's.
- **Joining a family:** the joiner's own data is deleted, as today. In the same transaction, their notification
  child rows (§5) and log are deleted and settings reset to defaults. The E1, E3 and E4 baselines (§2) then run, so
  nothing from the owner's month replays.
- **Leaving or being removed:** in the same transaction as leaving, delete the member's child rows that point at the
  owner's data, and their log. Their settings row resets to defaults (E2 back to on, since they now own an empty
  account).
- E2 is never sent to a member, whatever their stored settings say.

### 3.5 Every device

- A notification goes to every signed-in device of the person that has a push token. Signing a device out, or its
  dropping after 60 days idle (`/v1/devices`), removes its token.
- Every device uses the same notification id (derived from the log row), so a resend replaces rather than stacks.
- Clearing a notification on one device when it's acted on elsewhere is left for later (task 3 may add it with a
  silent push).

## 4. Quiet hours, deferral and channels

### 4.1 Quiet hours

- Default **on, 22:00–07:00** local. A window crossing midnight is normal. Start equal to end means off; the settings
  UI prevents it.
- They apply to all four events, scheduled ones included. A digest time inside quiet hours waits until quiet hours
  end (task 2 shows a hint).

### 4.2 Deferral

- An event that comes due during quiet hours is written as `deferred`, with `send_after` = the quiet end.
- At release, a person's deferred items are sent together under the batching rules: several E1s → one combined, and
  several E3s → one.

### 4.3 Re-check before sending (release, and any reclaim)

| Event | `dropped` when |
|---|---|
| E1 | The category is no longer past the level, the month has ended, or the person muted it meanwhile. The row stays `dropped`, so a later real crossing this month revives it (§3.1) |
| E2 | The item is connected again, or `reauth_since` changed |
| E3 | The charge has arrived (`lastChargedOn` changed), or `today > earliest` |
| E4 | The count is 0. Otherwise the body is rebuilt with the current count |

Text is always rebuilt from current data at send time, so amounts are never stale.

### 4.4 Channels, interruption levels, lock screen

| Event | Android channel id · name · importance | iOS category · level · hidden-preview placeholder · summary format |
|---|---|---|
| E1 | `over_budget` · "Over budget" · DEFAULT | `OVER_BUDGET` (Mute action) · `.active` · `Budget alert` · `%u budget alerts` |
| E1 combined | same channel | `OVER_BUDGET_MANY` (Mute all) · `.active` · `Budget alert` · `%u budget alerts` |
| E2 `login_required` [R1-12] | `bank_stopped` · "Bank stopped syncing" · HIGH | `REAUTH` (Fix connection, `.foreground`) · `.active` · `Bank connection` · `%u bank alerts` |
| E2 `pending_disconnect` [R1-12] | `bank_soon` · "Bank needs re-auth soon" · DEFAULT | `REAUTH` · `.active` · same |
| E3 | `upcoming` · "Upcoming charges" · DEFAULT | `UPCOMING` · `.active` · `Upcoming charge` · `%u upcoming charges` |
| E4 | `review` · "Purchases to review" · LOW (no sound) | `REVIEW` · `.passive` · `Purchases to review` · `%u reminders` |
| Mute confirmation | `over_budget`, silent (`setSilent`) | `MUTE_DONE` (Undo) · `.passive` · `Budget alert` · `%u budget alerts` |

- An Android channel's importance is fixed once it's created, so E2's two states get two channels.
- **iOS lock screen** [R1-14]:
  - Each category is created with `hiddenPreviewsBodyPlaceholder` (the column above) and
    `categorySummaryFormat`.
  - So with Show Previews set to "When Unlocked" or "Never", iOS shows only "QualitySpend · Budget alert", with no
    title, body or amounts.
  - The summary strings come from `NotificationCopy`.
- **Android lock screen:** every notification sets `VISIBILITY_PRIVATE` with the public versions in §2.
- An Android channel the person turned off in system settings is respected, and the in-app switch (task 2) reads its
  state.
- Small icon: the monochrome app mark, tinted accent `#2153C4` (`setColor`) for every event. Color never tells the
  events apart; the words do.

## 5. Settings model (per person, on the server) [R1-6]

Settings are stored on the server so a person's choices follow them to every device and the server can decide what
to send. The OS permission and Android channel state are per device and aren't stored.

**`notification_settings`** (one row per person; `person_id` PK and FK `users` `ON DELETE CASCADE`; created with
defaults on first read):

| Field | Type | Default | Range / values | Notes |
|---|---|---|---|---|
| `overBudgetEnabled` | Boolean | `true` | | E1 "over" |
| `warnPercent` | Int? | `null` (off) | 50–95, step 5 | E1 warn. 80 is preselected when it's switched on |
| `reauthEnabled` | Boolean? | `true` for the owner, `null` for members | | A member's GET returns `null`. A member's PATCH including it → 403 `owner_only` |
| `upcomingEnabled` | Boolean | `true` | | E3 |
| `upcomingDaysBefore` | Int | `2` | 0–7 (0 = on the day) | |
| `upcomingMinCents` | Long | `2500` [M2] | `0, 1000, 2500, 5000, 10000, 25000` | "Any amount", "$10 or more", … Default "$25 or more" |
| `upcomingIncludeWeekly` | Boolean | `false` | | Weekly and biweekly series |
| `upcomingTime` | LocalTime | `09:00` | 00:00–23:30, 30-min steps | |
| `reviewDigestEnabled` | Boolean | `false` [M] | | E4 |
| `reviewDigestTime` | LocalTime | `19:00` | 00:00–23:30, 30-min steps | |
| `quietHoursEnabled` | Boolean | `true` | | |
| `quietStart` / `quietEnd` | LocalTime | `22:00` / `07:00` | 30-min steps, start ≠ end | |

Server-only columns on the same row [T3] (never in the API; delivery.md §3.2, §3.4): `upcoming_ran_on date` and
`digest_ran_on date` (the per-day claims for E3 and E4), and `last_digest_at timestamptz` (§2.4's "new since"; moves
only when a digest is sent, to the moment its text was built).

**Child tables** (every one has `person_id` FK `users` `ON DELETE CASCADE`):

| Table | Columns | On delete / archive |
|---|---|---|
| `notification_off_categories` | `(person_id, category_id)` PK; `category_id` FK `categories` `ON DELETE CASCADE` | **Deleted or merged away:** cascades. **Archived:** the row stays, and E1 ignores archived categories anyway, so unarchiving brings back the person's choice |
| `notification_mutes` | `(person_id, category_id, month)` PK; `category_id` FK cascade | Same as above. A row past its month is inert and deleted after 13 months |
| `notification_muted_series` | `(person_id, owner_id, merchant_key)` PK, `key_version`, `merchant` (display name); `owner_id` FK `users` cascade | Stored by **merchant key, not series id**. The startup re-key step that already updates `recurring_dismissals` on a `MERCHANT_KEY_VERSION` bump updates these rows too. So a key change never silently un-mutes a series, and the API still speaks series ids, mapped at the edge |

**Endpoints** (all scoped to the caller; no person id in any path). Revised by settings.md review round 1
[settings R1-1, R1-2]:
- `GET /v1/notifications/settings` returns every scalar field above, plus:
  - `reauthEnabled`: `null` for a member, always (§3.4);
  - `offCategoryIds`;
  - `mutesMonth` (`"YYYY-MM"`): the caller's current month in their time zone (§3.2). The app labels mutes with it
    ("Muted for December") and sends it as `{month}` when unmuting; it never uses the device's month;
  - `mutedCategoryIds`: the mutes for `mutesMonth` only;
  - `mutedSeries` (`[{ id, merchant }]`): `id` is the series id rebuilt from the stored merchant key, so it round-trips
    to the endpoint below even while the series isn't in the planner's output.
- `PATCH /v1/notifications/settings`: partial, **scalar fields only**. Lists are never written whole. A member's PATCH
  including `reauthEnabled` → 403 `owner_only`.
- `PUT` / `DELETE /v1/notifications/off-categories/{categoryId}`: add or remove one category from the "never alert"
  list. Idempotent (PUT on an off category or DELETE on an on one → 204, no change). A category that isn't the data
  owner's (another family's, or deleted / merged away) → 404. An archived category is accepted (its row stays, §5
  child tables).
- `PUT` / `DELETE /v1/notifications/muted-series/{seriesId}`: mute or unmute one series' E3 reminders. The id is mapped
  to `merchant_key` at the edge, and the row is stored by merchant key (child tables above). Idempotent. PUT on an id
  that doesn't map to the data owner's series → 404. DELETE of an id with no muted row → 204 (nothing to undo).
- `PUT` / `DELETE /v1/notifications/mutes/{categoryId}/{month}`: §2.1 (current or previous month; older → 400
  `month_closed`). A category from another family → 404.
- Every id is checked against the caller's data owner. Another family's ids → **404**, and nothing reveals that other
  people's rows exist.
- **All six routes** (settings GET and PATCH; off-categories, muted-series and mutes, each PUT and DELETE) join the
  README API table and `ApiSpec` (so OpenAPI picks them up) [R1-1].

**Rules:**
- Turning an event on, or turning the warning on or lowering it, runs that event's baseline (§2) so the change itself
  never sends anything.
- Raising `upcomingMinCents` or muting a series affects the next run only.
- Every write is optimistic in the app, one key at a time, and rolls back on failure with `AppError.message` only
  when no newer value for that key is pending (settings.md §3.1).

## 6. States

| State | Behavior |
|---|---|
| OS permission not granted (Android 13+ `POST_NOTIFICATIONS`, iOS authorization) | The server still writes rows (§3.1), so granting later doesn't replay history. The app asks only from the Notifications settings screen (its banner, or turning a switch on) [M2]; no Overview prompt, never on launch. Details and the "Turned off in system settings" row are in task 2 (settings.md §3.2) |
| Signed out | The token is removed at sign-out. If a notification is tapped while the sign-in gate shows, the destination is kept and opened after sign-in only if it's the same person; otherwise it's dropped |
| Tapped destination gone | Category archived or deleted → Budgets › Spending for the month. Series gone → Upcoming with a snackbar (§2.3). Item or account removed → Accounts. Purchase reviewed or deleted → Needs review list |
| Load fails on the destination | That screen's existing error state (`AppError.readMessage` + Try again). Nothing notification-specific |
| Mute fails offline | Retried; a final failure posts `Couldn't mute Groceries` + `AppError.message` (§2.1) |
| Family role | E2 is owner only. Every other event, the mute and every setting are per person and the same for both roles |
| 150% font | The OS lays out notifications. Our part: titles stay short (≤ 40 characters typical), and each notification has at most one action, with a label of ≤ 29 characters (§2.1), so it doesn't clip at 1.5× |

## 7. Privacy and Hide balances

- Notification text may contain spending: purchase amounts, a category's spent, left or over, and an upcoming
  charge's usual amount [M].
- It never contains a balance, available credit, Free to spend, set-aside, savings-goal saved amount or retirement
  number (hide-balances §10, row "Notifications").
  - **Exception (Matt, Dec 27 2026): alert levels may appear, balances never.** Balance alerts
    (`design/balance-alerts/plan.md`) may name the level the person set ("below $500", "90% of its limit"), never the
    balance or available credit itself; lock-screen public versions show neither name nor amount.
  - Test: `NotificationCopy` takes no balance-typed inputs, and a payload check fails on any field outside the
    allowlist (§9).
- **Hide balances is a per-device display pref and doesn't change notifications.** Nothing it masks ever appears in
  them, so there's nothing to mask.
- **Lock screen:**
  - Android: public versions without amounts or names (§2).
  - iOS: hidden-preview placeholders and summary formats (§4.4).
  - A phone set to hide sensitive content shows "Over budget", never "$642.18".
- The payload's data fields carry only what routing needs: `type`, `categoryId`, `month`, `itemId`, `seriesId`,
  `transactionId`. No amounts appear outside the visible text.

## 8. Accessibility and color

- Notifications have no custom accessibility label on either platform. TalkBack and VoiceOver read the title, then
  the body, so the copy is written to be read aloud:
  - no "••", "·" or en dashes ("card ending in 4417", commas, "Dec 16 to 19");
  - full weekday names;
  - "$42.18" reads correctly.
- Actions are text buttons drawn by the OS, with the system's ≥ 48dp targets. Labels say what happens:
  "Mute Groceries for this month", "Mute all for this month", "Fix connection", "Undo".
- State is in words ("over by", "needs re-auth", "Expected"), never color.
  - The notification tint is accent for every event.
  - Warning orange isn't used in notifications. The color rule allows it for over budget and re-auth, but a system
    tint isn't a reliable contrast surface in light and dark shades.

## 9. Platforms and shared

- **shared/**
  - `display/NotificationCopy.kt` holds every title, body, public version, action label, iOS placeholder, summary
    format, and the mute confirmation, undo and failure strings. The backend builds payloads with it, and the apps use
    it for local notifications and category registration.
  - `model/NotificationRoute.kt` parses a payload's data map into a sealed destination: `CategoryMonth`, `Budgets`,
    `Accounts(fixConnectionId?)`, `Upcoming(seriesId?)`, `ReviewItem(transactionId)`. Both apps map it to their own
    navigation.
  - `model/NotificationSettings.kt` holds the DTO, defaults and allowed values; task 2's pickers read the ranges from
    here.
  - The payload field allowlist lives here too, so the backend test and the apps' parsing agree.
- **Android:**
  - The five channels are created at app start.
  - A tap opens `MainActivity` with the destination in intent extras. `AppNavHost` builds the back stack (tab root,
    then the pushed screen) and applies it once.
  - Mute, Mute all and Undo go through a `BroadcastReceiver` and WorkManager.
- **iOS** [R1-9]:
  - The `UNNotificationCategory`s in §4.4 are registered at launch.
  - Mute and Mute all are background actions. Fix connection is `.foreground`.
  - After a mute, the app posts a local confirmation with an Undo action. iOS can't edit a delivered remote
    notification from an action, but it can remove it and post a local one, which is what this does.
  - A tap routes through `NotificationRoute` into the SwiftUI path.
- **Web:** out of scope [M]: no web push, and no web settings page either [M2] (§12).

## 10. Data needs (none of this exists yet)

| Need | Kind | Notes |
|---|---|---|
| `notification_settings` | table | §5 |
| `notification_off_categories`, `notification_mutes`, `notification_muted_series` | tables | §5. They cascade on person and category |
| `notification_log` | table | §3.1. Unique `(person_id, event, ref_id, period)`, plus an index on `(status, send_after)` for the sweeper. Task 3 adds `batch_id`, `claim_token`, `delivered_to`, `last_error` and indexes on `batch_id` and `created_at` [T3] |
| `notification_settings.upcoming_ran_on`, `digest_ran_on`, `last_digest_at` | columns | Server-only [T3] (§5) |
| `plaid_items.reauth_since timestamptz` | column | Additive and nullable. Backfilled to `now()` for broken items, with `silent` E2 rows (§2.2) |
| Every `status` write goes through `SyncService.markStatus` (including `reauth-complete`) | backend refactor | §2.2 |
| `GET` / `PATCH /v1/notifications/settings`; `PUT` / `DELETE` on `/v1/notifications/off-categories/{categoryId}`, `/v1/notifications/muted-series/{seriesId}` and `/v1/notifications/mutes/{categoryId}/{month}` | endpoints | §5. Added to README and `ApiSpec` |
| Device push tokens: `devices.push_token`, `push_token_updated_at`; `POST` / `DELETE /v1/devices/push-token`, cleared on every sign-out path | endpoint + columns | Task 3, delivery.md §4. README and `ApiSpec` in build N1 |
| A post-commit evaluation hook after every spending-changing write and sync, carrying the actor (null for syncs) and the item's `history_ready` | backend | Task 3. Recomputes only the touched category-months |
| A scheduler (each minute) for E3, E4, deferred releases and reclaims, by local time | backend | Task 3: Cloud Scheduler `notifications-tick` → `POST /internal/notifications/tick` (delivery.md §3.4) |
| Shared `PushPayload` (payload keys, build/parse, the allowlist of §7) and `NotificationCopy` additions: `muteActionIos` (iOS can't set an action title per notification, so iOS shows `Mute for this month` / `Mute all for this month`), `muteAllDone`, `muteAllFailed`, `muting`, `mutingAll`, `unmuting`, `undoFailed` | shared | Task 3 [T3], delivery.md §2.3, §5 |
| `UpcomingRoute(seriesId: String? = null)`, `AccountsRoute(fixConnectionId: String? = null)` | app routes | `AccountsRoute` becomes a data class. The tab tap passes no arguments |

## 11. Tests (the rules to pin)

- **Shared:**
  - `NotificationCopy` strings for every row in §2: singular and plural; 2, 3 and 5+ names; the action label at 14 and
    15 characters of name; fixed vs varying amounts; each `dateKind`; placeholders and summaries.
  - No "••", "·" or "–" in any output.
  - `NotificationRoute` parsing, including unknown types (ignored).
  - Settings defaults and ranges.
- **Backend: the log** [R1-2, R1-3, R1-8]
  - Two instances evaluating the same crossing → exactly one send.
  - A crash after insert, before send: the row is reclaimed after 2 min and sent once. After 3 failed attempts → `failed`.
  - A sync re-run with unchanged data → nothing sent.
  - A deferred E1 dropped at release, then really re-crossed → sent once (revived). A sent E1, then a refund, then a
    re-cross → nothing.
  - Two instances reviving the same `dropped` row → one send.
- **Backend: E1:**
  - A crossing vs a category that was already over.
  - A split or exclude that drops the category below, then back over → nothing after a send.
  - Warn and over in one change → only over.
  - Budget raised or lowered mid-month → no alert by itself. The next spending change uses the new limit.
  - Carry-in changed by a last-month edit → no alert until this month's spending changes.
  - Actor: single edit, bulk, Run all rules and apply-to-past are skipped for the actor and sent to the others. A sync
    has no actor.
  - Two members editing at once → one decision per person.
  - Mute and permanent off. The mute's month: current → 200, previous → 200 and no change, older → 400, another
    family's category → 404.
  - Baselines: on enable, first device, family join, and an item with `history_ready = false`.
  - A past-month posting → nothing. 2+ crossings → one combined, with Mute all.
  - A deleted or merged category cascades its mutes and off rows. An archived one is ignored and keeps its rows.
- **Backend: E2:**
  - One per episode. Duplicate webhooks. `pending_disconnect` → `login_required` stays one.
  - No reminder [M2]: an item still broken 3 and 7 days later → still exactly one row, nothing new sent.
  - `reauth_since` is set only when null and cleared only on connected, through `markStatus` only.
  - The 24 h flap rule.
  - A member never gets it.
  - The migration backfill writes `silent` rows and sends nothing.
  - Removing the connection or an account: the destination falls back to Accounts.
- **Backend: E3:**
  - The window and the catch-up.
  - One row per `lastChargedOn`; an early charge.
  - Weekly gating, the minimum amount (default 2500: a $24.99 series skips, $25.00 sends [M2]), and muted series surviving a `MERCHANT_KEY_VERSION` re-key.
  - The join baseline.
- **Backend: E4:** off by default; needs a new purchase since the last digest.
- **Backend: quiet hours:** defer, batch on release, drop when no longer true, and month end.
- **Backend: family:** member removal and leaving delete their child rows and log and reset settings. Joining
  baselines.
- **Backend: time zones:** two family members in different zones; the null-zone fallback; DST.
- **Backend: payload allowlist:** no balance fields, ever.
- **Apps:** route handling and back stacks for each destination and each "gone" fallback. Android: the
  mute → confirmation → Undo flow. iOS: the local confirmation and Undo. There are no new screens in task 1, so no
  Paparazzi changes.

## 12. Decisions (Matt, Dec 16 2026) [M2]

1. **Bills paid outside the card:** no "due day" on Bills cards in v1. Upcoming covers card charges with real dates.
2. **Upcoming's default minimum: $25** (`upcomingMinCents` default `2500`, shown as `$25 or more`). Weekly stays off.
   A person who wants Spotify-size reminders picks `Any amount`.
3. **Re-auth: one alert per episode, no reminder.** No day-3 reminder and no `reauth_reminder` event (§2.2).
4. **Whole-month budget:** per-category alerts only; no event for the month's total.
5. **Web settings page:** no. Settings live where the notifications arrive (phones).
6. **Mute one of several:** "Mute all for this month" plus the per-category switches in settings is enough; no
   "Mute alerts this month" row on the category screen.
7. **Permission** (from task 2): the app asks only from the Notifications settings screen, never from Overview (§6).

## As built (N1a, Dec 16 2026)

Where the build differs from the text above, the build wins (both council reviewers agreed):
- Every per-item `PUT` / `DELETE` (mutes, off-categories, muted series) returns **204**, not 200; a previous-month
  mute is still accepted and changes nothing.
- A **later** month on a mute → 400 `bad_request`; an **older** month → 400 `month_closed`.
- PATCH turns the warning off with `clearWarnPercent: true` (null means "unchanged"); sending it with `warnPercent`
  is rejected.
- `reauth_since` is stored to whole seconds, so the E2 log `period` is identical from Kotlin and from V29's backfill.
- When an owner deletes their account, members' notification settings reset, as on removal and leave.
