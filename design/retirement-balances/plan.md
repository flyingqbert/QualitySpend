# Retirement balances from Plaid: design plan (rev 2)

Status: plan, not built. Android first, then iOS and web. Source: CLAUDE.md › Open items ("Pulling balances from Plaid
is not built"). **Mockups: [`design/retirement-balances/mockups.html`](mockups.html)** (frames A–S: light, dark, 150%,
Hide balances, member, every paused state, release, move, errors). Today in examples = Thu, Dec 17, 2026.

Rev 2 answers round 1 (SE 7, UX 8, Arch 7). Fixes are marked **[R1-n]**. Matt's settled decisions are marked **[D]**.

## 0. Decision summary

- **[D]** Each retirement person can link one or more Plaid retirement accounts.
  - Their balance is the **server-computed sum** of those accounts' current balances, dated by the last successful
    sync.
  - Contributions stay typed. The plan belongs to the household. Linking is owner-only; members can read it.
- **[R1-1] The sum is computed when the plan is read, never stored on each sync.**
  - `RetirementService.load` (the one path behind `GET /v1/retirement` and the preview) overlays each linked person's
    balance and date from their accounts' stored balances.
  - `balance_cents` and `balance_updated_at` on the person are written only at **transitions**: a typed save, release,
    unlinking the last account, and a move that takes a person's last account.
  - There are no sync, exchange, account-PATCH or refresh write hooks.
- **Where linking happens:**
  - the person's **Balance sheet** (one tap from the person card);
  - **wizard step 3** (links are made right after create);
  - Accounts › account settings, **"Counts toward retirement"**.

  **[R1-3]** All three call one idempotent API: `PUT` / `DELETE /v1/retirement/people/{id}/accounts/{accountId}`.
- **[R1-14] Typed people keep today's tap count.** The field comes first with the keyboard up, and the accounts are
  listed below it. Accounts come first only when the person's balance has never been typed: the wizard, and a person
  who was released (§3.2).
- **What happens when a link breaks:**
  - **Fixable problems pause** the person, and their links are kept. The fixable problems are: the bank needs
    re-auth, the account is hidden, Plaid stopped listing it, or Plaid sent no balance.
  - While paused, the typed field is back, prefilled with the last synced total, with the helper "The next sync
    replaces this." **[R1-13]**
  - **Lasting problems release** the person: the bank was unlinked, or the person's last account was moved to the
    other person **[R1-12]**. Their links are cleared, and the balance goes back to typed at the last synced total,
    with a one-time note.
- **An account counts for one person only.** It's a database constraint. A 401(k) or IRA is owned by one person, and
  two owners would count it twice. Ticking "Counted for Kelly" moves it. The snackbar names both people and offers
  Undo.
- **Hide balances:** the Balance sheet is an editor, so it shows real amounts (hide-balances.md §4). The card caption
  has no amount, so it's never masked.
- **Overview:** the Retirement card looks the same, and its number is now synced. Re-auth is already flagged by
  Overview's `ReauthCard`.

## 1. Goal and flows

Goal: Matt links his Fidelity 401(k) and Vanguard Roth IRA once. After that, the projection stays current without
anyone typing a balance.

| Flow (owner unless noted) | Steps | Taps |
|---|---|---|
| Type a balance (unchanged) [R1-14] | Person card "Balance today" › type › Save | **2** + typing, as today |
| Link the first account, from Retirement | Balance today › tick the account (saves) | **2** if the account list shows above the keyboard. **3** if the keyboard covers it: Back or tap outside the field closes it first. |
| Same, for a released person, or in the wizard | The accounts come first: tick | **2** / ticks + Next |
| Link a second account | Tick it in the open sheet | **+1** |
| Link from the account's side | Accounts › account row › "Counts toward retirement" › pick a person (saves and closes) | **3** from the Accounts tab |
| Unlink one account | Balance today › untick | **2** |
| Unlink the last account | Balance today › untick. The field comes back prefilled. Snackbar "Matt's balance is typed in again." Undo | **2** |
| Move an account from Kelly to Matt | Matt's Balance today › tick "Counted for Kelly". The snackbar names both (§2.5). Undo | **2** |
| Fix re-auth from a paused person | Balance today › **Fix Fidelity** (Plaid update mode) | **2** + Plaid |
| Type a balance while paused | Balance today › type (the field is prefilled and focused) › Save | 2 + typing |
| Member: see what's linked | Balance today (read-only) | **1** |

## 2. Rules

### 2.1 Which accounts can be linked [R1-6: the server owns the list]

The list lives in the backend, next to `VISIBLE_TRANSACTIONS` in **`Visibility.kt`**. `RETIREMENT_ACCOUNTS` is a SQL
fragment, and `retirementAccountLabel(subtype)` gives each account's label.
- Eligible accounts are `shown`, of Plaid `type` `investment` (or the legacy `brokerage`), with a lower-cased
  `subtype` in a group below.
- `eligibleAccounts` sends each account's server `label` and an `unmarked` flag.
- Shared keeps only words ("counted for Kelly", headers). Clients never check subtypes.

| Group | Subtypes → label | Why |
|---|---|---|
| **Retirement** (offered first) | `401a` → 401(a), `401k` → 401(k), `403b` → 403(b), `457b` → 457(b), `roth 401k` → Roth 401(k), `thrift savings plan` → TSP, `profit sharing plan` → Profit sharing, `ira` → IRA, `roth` → Roth IRA, `sep ira` → SEP IRA, `simple ira` → SIMPLE IRA, `sarsep` → SARSEP, `keogh` → Keogh, `pension` → Pension, `retirement` → Retirement | These are US employer plans, individual retirement accounts, pensions, and Plaid's generic `retirement`. That's exactly "All retirement accounts, today". |
| **Not marked as retirement** (offered second, `unmarked = true`) | `null`, `other`, `non-taxable brokerage account` → Investment | Recordkeepers (Empower, Principal, NetBenefits) often send a 401(k) as `other` or with no subtype. Leaving them out would hide some people's main account. |
| **Never offered** | `529`, `education savings account`, `hsa`, `brokerage`, `ugma`, `utma`, `stock plan`, `crypto exchange`, `trust`, `mutual fund`, the annuities, life insurance, `gic`, and the non-US ones (`rrsp`, `tfsa`, `isa`, `sipp`, `lira`…) | 529s have their own projection. HSAs and taxable brokerage aren't retirement money by default (Q1). Annuity and insurance values aren't balances you can draw down. The app is US-only. |

The account row title is "{label} ••{mask}". The server label is used, not Plaid's account name: Plaid's names are
long ("Fidelity Investments 401(k) Plan for Acme…").

### 2.2 Balance sign and negative balances [R1-8]

- Plaid's `balances.current` on investment accounts is the **total value, positive = money held**. Only investment
  types are eligible, so the sign is the same for every link. This is unlike credit, where positive means owed.
- Each account's amount shows as reported, so a negative one (margin, a reversal) reads "−$120.00".
- **The person's total is `max(0, Σ)`.** `retirement_people.balance_cents` is `CHECK ≥ 0`, and `RetirementMath`
  can't project a negative start.
- The total row says "From 2 accounts" either way. A negative account still shows its own minus sign, so nothing is
  hidden.
- Tests: one account negative; the sum below 0 clamps to 0.

### 2.3 State, worked out when the plan is read [R1-1]

- **Links:** rows in `retirement_person_accounts`, with `UNIQUE (account_id)`.
- **Usable link:** the account is `shown`, its item is `connected`, `balance_current IS NOT NULL`, and
  `missing_since IS NULL` (§2.6).
- **State:**
  - no links → **Typed**;
  - every link usable → **Linked**;
  - otherwise → **Paused**, with the first reason in this order: re-auth > hidden > missing > no balance.
- **The overlay, in `RetirementService.load`** (one query joining links, accounts and items, used by GET and preview):

| State | `balance` sent and projected | `balanceUpdatedAt` (what the math grows from) |
|---|---|---|
| Typed | stored `balance_cents` | stored `balance_updated_at` |
| Linked | `max(0, Σ balance_current)` over the links | **snapshot date** = the oldest link's `coalesce(balance_as_of, balance_updated_at)` (§2.4) |
| Paused, re-auth / hidden / missing | Whichever is newer: the stored typed value (`balance_cents` at `balance_updated_at`), or `max(0, Σ balance_current)` at the snapshot date. These accounts keep their last stored balances, so this sum is the last synced total. | the date of the value used |
| Paused, no balance (any link's `balance_current` is null) | stored `balance_cents`. The null link's last value is gone: `upsertAccounts` overwrote it. | stored `balance_updated_at` |

- **Paused and Q3 [R1-1]: "newest wins".**
  - A balance typed while paused is a typed save: a transition that writes `balance_cents` and `balance_updated_at =
    now()`.
  - It shows until a sync brings a snapshot date newer than it. At that point every link is usable again, the person
    is Linked, and the synced sum shows.
  - No hook overwrites anything. The read picks the newer of the two.
- **Linked people can't take a typed balance.** PATCH `balanceCents` → 409 `balance_linked` ("This balance syncs from
  linked accounts.").
- **Transitions that write `balance_cents` and `balance_updated_at`** (the only writes):
  1. a typed save;
  2. unlinking a person's last account;
  3. a move that takes a person's last account (§2.5);
  4. release (§2.5).

  Transitions 2–4 write the **overlay's value and date at that moment**, so the typed field is prefilled with exactly
  what was on screen.
- **[R1-10] Existing people:** the migration adds no rows to `retirement_person_accounts`. Everyone stays Typed with
  their stored balance and date, and the projection doesn't change (golden test).

### 2.4 Which date, and how it reads [R1-2]

- `upsertAccounts` stamps `accounts.balance_updated_at` with **our** sync time. Plaid caches investment balances,
  refreshing them about once a day, so "synced" isn't "as of".
- **Fix:** store Plaid's own time when it sends one.
  - Plaid sends `balances.last_updated_datetime` for some institutions only.
  - New column `accounts.balance_as_of`, set from that field on each upsert (null when Plaid doesn't send it).
  - Snapshot date = `coalesce(balance_as_of, balance_updated_at)`.
- **What each row says:**
  - With `balance_as_of`: "**Balance as of** Dec 16".
  - Without it: "**Synced** 3 hours ago". We only claim when we fetched it.
  - The Linked sheet's helper explains once: "Banks can report investment balances up to a day late."
  - The person-level text uses the oldest link's snapshot date and the same wording rule. If any link lacks
    `balance_as_of`, it says "Synced".
- **Relative text** (shared `Formatters`): "just now", "3 hours ago", "yesterday", then "Dec 2". Paused says "Last
  synced Dec 9". It's never colored: stale isn't a warning.
- **The projection grows synced balances from their date [D8].** When the balance shown is synced data (Linked; Paused
  while showing the synced sum; typed again at the last synced total after a release or unticking the last account,
  until a typed save), the server sends `growsFrom` (its snapshot instant: `balance_as_of` when Plaid sent it, else our
  sync time). Shared `RetirementMath` grows it to now at the before-retirement return, compounded on the exact elapsed
  time, `balance × (1 + r)^(days / 365)`, before the normal projection. A typed balance (`growsFrom` null) counts as
  entered today, and a future date never grows, so typed projections are byte-identical to before. "Today" in the parts
  stays the balance as shown; the catch-up counts as growth. Test: a synced balance dated 30 days ago starts at
  balance × 1.07^(30/365); the same value typed starts at the balance.

### 2.5 Link, unlink, move, release [R1-3, R1-4, R1-5, R1-12]

**API** (owner-only: 403 `owner_only`; 404 for anything outside the household):
- `PUT /v1/retirement/people/{id}/accounts/{accountId}` links the account. It's idempotent: if it's already this
  person's, it's a no-op returning 200.
- `DELETE /v1/retirement/people/{id}/accounts/{accountId}` unlinks it. Also idempotent: 200 if it wasn't linked.
- Both return the whole `/v1/retirement` shape, plus `change: {movedFrom?: personId, releasedPersonId?: personId}`
  for the snackbar.
- 400 `not_retirement` when the account isn't in `RETIREMENT_ACCOUNTS`, hidden accounts included.

**Locking [R1-4]:** every transition starts with `SELECT id FROM retirement_people WHERE user_id = ? AND id IN (…)
ORDER BY id FOR UPDATE`. That covers link, unlink, move, typed save, release and person delete.
- It locks every person the change touches: the target and, on a move, the current owner, always in id order so two
  moves can't deadlock.
- Release locks the people linked into the item.
- Then it re-reads the links under the lock.

**Move:** `PUT` for an account that belongs to Kelly:
- It's one transaction. The account's row now names Matt.
- If that was **Kelly's last account**, Kelly is **released**. Her `balance_cents` and date are set to her overlay
  value from before the move (incl. this account's balance), with `released_kind = 'moved'` and
  `released_name = 'Roth IRA ••0912'`.
- Snackbar on Matt's sheet: "Roth IRA ••0912 moved to Matt. Kelly's balance is typed in again." When Kelly keeps
  other accounts, it's only "Roth IRA ••0912 moved to Matt."
- **Undo** sends `PUT kelly/accounts/{id}`:
  - Kelly is Linked again, exactly as before, and her release note is cleared.
  - Matt loses the account. If it was his only link, unlinking his last account writes his overlay value at that
    moment, so **Matt ends Typed at the synced number, not at the typed value he had before the move**. The
    snackbar's Undo doesn't promise more than that.
  - Undo restores both people's *links*. Matt's earlier typed number isn't kept anywhere.
- Mockup frame S.

**Unlinking the last account** writes the overlay value and date. The snackbar says "Matt's balance is typed in
again." Undo links it again.

**Release [R1-5]**
- `ConnectionService.remove` calls `RetirementLinks.releaseForAccounts(tx, accountIds of the item)`. It runs in the
  same transaction as the item delete, before it (the balances are gone afterwards).
- For each person with any link among them:
  - set `balance_cents` and `balance_updated_at` to that person's overlay value at that moment;
  - delete **all** their links (Q6);
  - set `links_released_at = now()`, `released_kind = 'unlinked'`, `released_name = institution_name`.
- No sentence is stored. Shared `RetirementBalanceDisplay` builds the note from kind, name and date.
- **When the person was already Paused:**
  - The kept value is the Paused overlay (§2.3 table).
  - Hidden and missing links count at their last stored balances, because they still exist and were in the total
    the household saw.
  - A null-balance link means the stored typed value is used.
- **Release while a second link (at another bank) is Paused:** same rule. Every link is cleared, and the paused
  link's last stored balance is part of the kept value.
- Tests cover: released from Linked, Paused-hidden, Paused-missing, Paused-no-balance, and a second link paused at
  another bank.
- **Account deletion:**
  - Plaid accounts are only ever deleted with their bank (`ON DELETE CASCADE` from `plaid_items`), and that path
    releases first.
  - V7's `deleted_accounts` records **sign-in** deletion. `DELETE /v1/me` deletes the user's retirement people along
    with everything else, so there's nothing to release. A family owner's delete wipes the family's data, and a
    member's delete leaves the owner's plan alone (a member owns no accounts).
  - Any future per-account delete must call `releaseForAccounts`. The cascade on `account_id` is only a safety net:
    the read treats "no links + `links_released_at`" as Typed with the note.
- **Clearing the note:** a typed save or a new link clears `links_released_at`, `released_kind` and `released_name`.
- Deleting a retirement person cascades their links.

### 2.6 Missing accounts

The sync code changes once, outside retirement: `upsertAccounts` also sets `accounts.missing_since = now()` on this
item's accounts that Plaid didn't list, and clears it on the ones it did. It's one `UPDATE … WHERE item_id = ? AND
plaid_account_id <> ALL(?)` in the same transaction. That's a fact about the account, not a retirement hook. The column
lives on `accounts`, so Accounts can use it later.

### 2.7 Ownership [R1-9]

- Link writes check that the person's `user_id` **and** the account's `user_id` are both the household's.
- A person from another household → 404. An account from another household → 404, even when the person is yours.
  Tests cover both directions.
- `eligibleAccounts` reads only `RETIREMENT_ACCOUNTS` (shown accounts) of the household, for the owner and members
  alike. A linked account that has since been hidden appears only through its person's `paused` (account label and
  bank, no balance), never in `eligibleAccounts`.

### 2.8 Daily refresh [R1-7]

Investment-only banks rarely get transactions webhooks, so without a refresh a Vanguard IRA could go weeks without a
sync.
- **New Cloud Scheduler job** in `deploy/setup.sh`: `qs-retirement-refresh`, daily at 06:00 America/Chicago. It's its
  own job, not the notification tick, and calls `POST /internal/retirement/refresh` (`AUTH_INTERNAL`).
- **Selection:**
  ```sql
  SELECT DISTINCT i.id FROM retirement_person_accounts l
  JOIN accounts a ON a.id = l.account_id JOIN plaid_items i ON i.id = a.item_id
  WHERE i.status = 'connected' AND (i.last_synced_at IS NULL OR i.last_synced_at < now() - interval '20 hours')
  ```
- **For each item,** it enqueues the **existing** Cloud Task `/internal/sync/{itemId}`, the same one webhooks use.
  - That runs `SyncService.sync` under the item's lock: `/transactions/sync` from the saved cursor, then
    `/accounts/get`.
  - **No balances-only path and no flag.** The cursor advances exactly as it does on a webhook sync.
    `/transactions/sync` with nothing new returns an empty page and the same cursor (test with the fake Plaid).
- **Errors and backoff:** the queue's own policy (5 attempts, 30 s–10 min backoff).
  - An item that hits re-auth is marked `login_required` by `syncOnce`. Tomorrow's selection skips it, because it
    only picks `connected` items.
  - One item failing doesn't stop the others: each is its own task. The endpoint logs `{selected, enqueued}` (ids
    only).
- **Cost:** under Plaid's Trial, Transactions is billed per item and not per call, and `/accounts/get` returns cached
  balances for free. No `/accounts/balance/get`, which is billed per call.
  - It's one sync per linked-retirement item per day, at most. With 1–3 such items that's well under Plaid's
    `/transactions/sync` rate limits.
  - It adds no items, so it doesn't touch the Trial's item cap.

## 3. Screens and sheets

### 3.1 Retirement › person card (`PersonCard`)

The Balance today row gains a muted caption under the label. The caption is inside the 48dp clickable row and part of
its merged TalkBack sentence.

| State | Caption |
|---|---|
| Typed / Released | none (as today) |
| Linked | "Synced 3 hours ago · 2 accounts" / "Balance as of Dec 16 · 401(k) ••3318" (one account: its title) |
| Paused, re-auth | `ConnectionStatusText(NeedsReauth, compact = true, label = "Fidelity needs re-auth")`: warning icon + words |
| Paused, other | "Not syncing · last synced Dec 9" |

At 150% the label, amount and caption stack (`isLargeFontScale()`). The caption wraps.

### 3.2 Balance sheet (`RetirementSheetUi.Balance`, `FeatureSheet`)

The title is always "{Name}'s balance". The layout depends on the state. Every account row is a `QsCheckboxRow` with
an amount (§3.6).

**Typed (owner) [R1-14]:** subtitle "Updated Nov 3, 2026". **The keyboard is up**, as today.
```
FieldLabel  All retirement accounts, today
RetirementBalanceField  $ 416,672.81        (focused)
SectionHeader  Sync from your accounts           (only if any are offered)
QsListCard   [ ] Traditional IRA ••5521   $416,672.81 / Vanguard
             [ ] 401(k) ••3318            $612,400.12 / Fidelity · counted for Matt
SectionHeader  Not marked as retirement          (only if any)
QsListCard   [ ] Investment ••4402        $28,115.00 / Empower
HelperText  Ticked accounts sync this balance. Contributions stay as you typed them.
footer: QsPrimaryButton "Save"
```
Ticking an account saves it (optimistic). The sheet becomes Linked, and the footer goes away.

**Released, and wizard step 3 (accounts first):** the account cards go above the field, and the keyboard stays down.
The note comes first, built by shared from kind, name and date:
- `unlinked`: "Fidelity was unlinked, so this balance is typed in again. It's the last synced balance, from Dec 14."
- `moved`: "Roth IRA ••0912 moved to Matt, so this balance is typed in again. It's the last synced balance, from
  Dec 17."

**Linked:** subtitle "Synced 3 hours ago" or "Balance as of Dec 16". There's no footer.
```
QsCard + AtRow   Balance today / From 2 accounts          $1,007,700.58
SectionHeader  Synced accounts
QsListCard   [x] 401(k) ••3318     $612,400.12 / Fidelity · synced 3 hours ago
             [x] Roth IRA ••0912   $395,300.46 / Vanguard · balance as of Dec 16
             [ ] Traditional IRA ••5521 $416,672.81 / Vanguard · counted for Kelly
(Not marked as retirement card, if any)
HelperText  Banks can report investment balances up to a day late. Contributions stay as you typed them.
```

**Paused:** subtitle "Last synced Dec 9". Footer "Save".
```
re-auth:  QsCard: ConnectionStatusText(NeedsReauth, label = "Fidelity needs re-auth")
          muted: Showing the balance from Dec 9. It syncs again once Fidelity is fixed.
          QsSecondaryButton  Fix Fidelity          (owner; canManageBanks)
hidden:   InfoNote(EyeOff)  Roth IRA ••0912 is hidden in Accounts. Show it there to sync again.
missing:  InfoNote(Info)    Fidelity stopped sending 401(k) ••3318. It syncs again if it comes back.
no bal.:  InfoNote(Info)    Fidelity didn't send a balance for 401(k) ••3318. It syncs again when it does.
FieldLabel  Balance until it syncs again
RetirementBalanceField  $ 1,007,700.58   (prefilled; not focused)
HelperText  A newer sync replaces this.                [R1-13]
SectionHeader  Synced accounts  (rows still tick; the paused row's subtitle names the reason)
```
**Fix** uses Accounts' Plaid update-mode path (`plaid.fix(itemId)`). When it comes back, the sync runs and the next
read shows Linked.

**No accounts to offer (owner):** today's sheet, plus a HelperText under the field: "Link the bank that holds your
401(k) or IRA in Accounts, and this fills in by itself."

**Member:**
- Typed: today's sheet, with no accounts and no helper.
- Linked: the total, then the ticked accounts as plain rows with no checkboxes, then "Only {Owner} can change synced
  accounts."
- Paused re-auth: no Fix. The body ends "Ask {Owner} to fix it in Accounts." The field and Save stay: members can
  type balances, as today.

### 3.3 Wizard step 3

- Body: "Tick the accounts to sync, or type the total." The accounts come first (it has never been typed). Ticking any
  account swaps the field for the read-only total row, and Next stays enabled.
- The draft holds `accountIds`.
- **[R1-3] Create, then link:**
  1. The wizard sends `POST /v1/retirement/people` with `balanceCents` = the ticked sum, clamped (§2.2).
  2. Then it sends one `PUT …/accounts/{id}` per tick.
  3. If a link fails, the person exists, typed with that sum, and a snackbar shows `AppError.message`. Nothing is
     lost, and the Balance sheet can retry.
- Ticking "Counted for Kelly" moves it when its `PUT` runs.
- Review line: "$1,007,700.58 · synced from 2 accounts". The preview sends the ticked sum as `balanceCents`, so the
  preview endpoint doesn't change.

### 3.4 Person settings sheet

"Balance today"'s subtitle adds a suffix: "· synced 3 hours ago" / "· Fidelity needs re-auth" / "· not syncing". The
amount follows the card's mask. The row opens the Balance sheet. Links stay out of the settings-visit Undo: they have
their own.

### 3.5 Accounts › account settings (eligible accounts, ≥ 1 retirement person) [R1-3, R1-11]

- **The row:** a `NavigationRow` "Counts toward retirement", subtitle "Matt" / "Kelly" / "No". The person comes from
  `eligibleAccounts[].personId`: Accounts reads the retirement repository, which is already cached for Overview.
- **The picker:** a pick-one sheet titled "Counts toward retirement", subtitle "Its balance syncs into that person's
  retirement balance." It has `OptionRow`s **Matt**, **Kelly** and **Not counted**, as **plain names with no person
  squares**. `QsColors.person` stays Retirement-only.
  - Picking a person sends `PUT {person}/accounts/{id}`.
  - "Not counted" sends `DELETE {current}/accounts/{id}`.
  - The move snackbar is the same as §2.5.
- Read-only for members. Hidden on accounts that aren't eligible and when Retirement has nobody.

### 3.6 Components

- `QsCheckboxRow` gains `amount: String?` (tabular `MoneyText`, under the description at `isLargeFontScale()`) and
  `inCard: Boolean` (list-card padding).
- Everything else already exists: `AtRow`, `ConnectionStatusText`, `InfoNote`, `HelperText`, `SectionHeader`,
  `FieldLabel`, `QsSecondaryButton`, `OptionRow`, `NavigationRow`. **No new components.**

## 4. States

| State | Behavior |
|---|---|
| Loading | No new loads: `GET /v1/retirement` carries links, overlay and `eligibleAccounts` |
| Load error | Unchanged (`AppError.readMessage`) |
| Save error (tick, untick, move, Counts-toward) | Optimistic. On failure, roll back the tick and the total, then a snackbar with `AppError.message`. Examples: 409 `account_taken` after a refetch ("This account was just linked to Kelly."), `OwnerOnly`, offline |
| Concurrent edits | The per-person lock orders them (§2.5). The loser sees the winner's result on its refetch |
| Old clients | They ignore the new fields. A PATCH of a balance on a Linked person gets 409 `balance_linked` |
| Paused / Released | §2.3, §2.5, §3.2 |
| No eligible accounts | Typed with the helper (owner) |
| Plaid coverage gaps | (1) The bank or recordkeeper isn't on Plaid: the person stays typed. (2) The subtype is unlabeled: offered under "Not marked as retirement". (3) No balance: Paused. (4) A brokerage-only institution may not link at all with Transactions-only Link (Q4). (5) Balances cached about a day: the wording in §2.4 |
| Member | Read-only links, no Fix, Counts-toward row read-only |
| Hide balances | The editor shows real amounts. The caption, settings suffix and status line carry no amounts. The Overview card is masked as today. TalkBack never reads amounts while masked |
| 150% font | The checkbox row's amount moves under. The total row wraps. The re-auth line wraps with its icon beside the first line. Fix is full-width. The card caption wraps |

## 5. Copy (shared `RetirementBalanceDisplay`; Android strings only for fixed labels)

| Where | Text |
|---|---|
| Sheet title / subtitles | {Name}'s balance · Updated Nov 3, 2026 · Synced 3 hours ago · Balance as of Dec 16 · Last synced Dec 9 |
| Section headers | Sync from your accounts · Synced accounts · Not marked as retirement |
| Account row | {label} ••{mask} / {Bank} · {Bank} · synced 3 hours ago · {Bank} · balance as of Dec 16 · {Bank} · counted for {Other} · {Bank} · needs re-auth · {Bank} · hidden in Accounts |
| Total row | Balance today / From 2 accounts · From {label} ••{mask} |
| Helpers | Ticked accounts sync this balance. Contributions stay as you typed them. · Banks can report investment balances up to a day late. Contributions stay as you typed them. · A newer sync replaces this. · Link the bank that holds your 401(k) or IRA in Accounts, and this fills in by itself. · Only {Owner} can change synced accounts. |
| Paused | {Bank} needs re-auth / Showing the balance from Dec 9. It syncs again once {Bank} is fixed. / (member) Ask {Owner} to fix it in Accounts. · Fix {Bank} · {label} ••{mask} is hidden in Accounts. Show it there to sync again. · {Bank} stopped sending {label} ••{mask}. It syncs again if it comes back. · {Bank} didn't send a balance for {label} ••{mask}. It syncs again when it does. · Balance until it syncs again |
| Released notes | {Bank} was unlinked, so this balance is typed in again. It's the last synced balance, from Dec 14. · {label} ••{mask} moved to {Other}, so this balance is typed in again. It's the last synced balance, from Dec 17. |
| Snackbars (Undo) | Matt's balance is typed in again. · Roth IRA ••0912 moved to Matt. · Roth IRA ••0912 moved to Matt. Kelly's balance is typed in again. |
| Card caption | Synced 3 hours ago · 2 accounts · {Bank} needs re-auth · Not syncing · last synced Dec 9 |
| Wizard | Tick the accounts to sync, or type the total. · $1,007,700.58 · synced from 2 accounts |
| Account settings | Counts toward retirement · Matt / Kelly / No · Its balance syncs into that person's retirement balance. · Not counted |
| Server errors (`message`) | This balance syncs from linked accounts. · This account was just linked to {Other}. · This account can't count toward retirement. · (existing) Only the family's owner can do this. |

## 6. Color and accessibility

- **Colors:**
  - ink and muted for text; accent for checked boxes and Fix's text;
  - **warning only for "{Bank} needs re-auth"**, always with its icon;
  - **person squares only on Retirement's own cards and chart, never in Accounts' picker [R1-11]**;
  - no success, series or danger color.
- **Contrast:** muted #55575C on #FFF is 7.4:1. Warning #A9480A on #FFF is 5.6:1. In dark, #A4A6AB and #F2A46E on
  #1B1C1F are both above 7:1.
- **Never color alone:** ticked is the checkmark plus "checked". Paused is words plus an icon. Another person's
  account says "counted for Kelly".
- **TalkBack:**
  - Checkbox row: "401(k) ••3318, Fidelity, $612,400.12, checkbox, checked". Another person's: "…, counted for
    Kelly, checkbox, not checked", with the custom action "Move to Matt".
  - Card row: "Matt's balance today $1,007,700.58, synced 3 hours ago from 2 accounts. Open". Paused: "…, Fidelity
    needs re-auth, last synced Dec 9. Update". Hidden: "Matt's balance today hidden, synced 3 hours ago from 2
    accounts. Open".
  - The sheet's state line is a polite live region.
- **Targets:** every checkbox row, Fix and every OptionRow are at least 48dp.

## 7. Data needs (none exist yet)

### Migration `V30__retirement_linked_accounts.sql`
```sql
-- A retirement person's synced accounts (design/retirement-balances/plan.md §2). One person per account.
-- The linked total is computed when read (RetirementService.load); the person's balance is written only at transitions.
CREATE TABLE retirement_person_accounts (
    person_id  uuid NOT NULL REFERENCES retirement_people(id) ON DELETE CASCADE,
    account_id uuid NOT NULL UNIQUE REFERENCES accounts(id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (person_id, account_id)
);
ALTER TABLE retirement_people
    ADD COLUMN links_released_at timestamptz,
    ADD COLUMN released_kind     text CHECK (released_kind IN ('unlinked', 'moved')),
    ADD COLUMN released_name     text CHECK (char_length(released_name) <= 80);
-- Plaid's own as-of time for the balance, when the institution sends one; and accounts Plaid stopped listing.
ALTER TABLE accounts
    ADD COLUMN balance_as_of timestamptz,
    ADD COLUMN missing_since timestamptz;
```

### Backend
- **Visibility.kt:** `RETIREMENT_ACCOUNTS`, `retirementAccountLabel`.
- **`RetirementLinks`:** link, unlink and move with their locks, plus `releaseForAccounts`.
- **The overlay in `RetirementService.load`.**
- **`PlaidBalances.lastUpdatedDatetime`** → `balance_as_of`. `missing_since` is set and cleared in `upsertAccounts`.
- **`/internal/retirement/refresh`** and the `setup.sh` scheduler job.

### API (README table + `shared/CONTRACT.md`)
| Method | Path | Change |
|---|---|---|
| GET | `/v1/retirement` | Each person gains these fields: <ul><li>`balanceSource`: `typed` / `linked` / `paused`</li><li>`balanceAsOf`: true when the date is Plaid's</li><li>`paused`: `{reason, accountId, itemId, institutionName, accountLabel}` or null</li><li>`released`: `{at, kind, name}` or null</li><li>`accountIds`</li></ul>`balanceCents` and `balanceUpdatedAt` are the overlay's. Top level gains `eligibleAccounts`: `[{accountId, label, mask, institutionName, unmarked, balanceCents?, balanceDate?, balanceAsOf, personId?, itemStatus}]`, from shown accounts only. Members get the same |
| POST | `/v1/retirement/preview` | Same overlay, through the same `load` |
| PUT / DELETE | `/v1/retirement/people/{id}/accounts/{accountId}` | Link / unlink (§2.5). Idempotent and owner-only. Returns the `/v1/retirement` shape + `change` |
| PATCH | `/v1/retirement/people/{id}` | `balanceCents`: 409 `balance_linked` on a Linked person. On Typed and Paused it's a transition that clears `released` |
| POST | `/internal/retirement/refresh` | Daily job (§2.8) |

Dropped from rev 1: the replace-set PUT, `PATCH /v1/accounts` `retirementPersonId`, `GET /v1/connections`
`retirementPersonId`, and `accountIds` on create. [R1-3]

### Shared
- **Model:** `RetirementPerson` gains `balanceSource`, `balanceAsOf`, `paused`, `released` and `accountIds`.
  `Retirement` gains `eligibleAccounts` (server labels). `RetirementPersonDraft.accountIds` is client-only.
- **`RetirementBalanceDisplay`:**
  - the sheet model per state, and the field-first or accounts-first order;
  - notes built from kind and name; captions, suffixes, TalkBack, snackbars, wizard rows.
- **Repository:** `link(personId, accountId)` / `unlink(…)`, optimistic with rollback, returning `change` for the
  snackbar and Undo.
- **Fake data** and the golden JSON gain the new states.

## 8. Platforms

- **Android:** as in §3.
- **iOS:** the SwiftUI Balance sheet draws the same shared model.
  - Rows with checkmark toggles (`.accessibilityAddTraits(.isSelected)`).
  - The keyboard rule: `@FocusState` is set only in the Typed state.
  - Fix goes through the existing Plaid update flow.
  - Wizard and account settings match Android. Snapshots in light, dark and AX1.
- **Web:** `retirement.ts` follows the golden.
  - The desktop Balance editor is the existing dialog with native checkboxes and right-aligned amounts.
  - Phone web is the same as Android. Fix uses the web redirect URI.
  - Playwright screenshots: light, dark, 200% zoom.
- **Shared owns** words, states, dates and TalkBack. **The server owns** eligibility, labels, the overlay and the
  sum.

## 9. Tests and checks

**Backend (`RetirementLinkedTest`)**
- **Eligibility:** each group; hidden, 529 and HSA refused; labels.
- **Ownership [R1-9]:**
  - another household's person with your account → 404;
  - your person with another household's account → 404;
  - a member's link → 403;
  - a member's `eligibleAccounts` leave out hidden accounts.
- **Idempotency:** PUT twice, DELETE twice.
- **Move:**
  - when it isn't the last account: no release;
  - when it's the last: release with `moved`, value and date kept;
  - Undo restores the links, and Matt ends Typed at the synced value.
- **Locking [R1-4]:** two concurrent moves of the same account end with one owner and consistent release flags; a
  concurrent typed save and link serialize.
- **Overlay [R1-1]:**
  - Linked sum and min snapshot date;
  - `balance_as_of` preferred over `balance_updated_at` [R1-2];
  - **projection grows from the snapshot date** [R1-2];
  - no person row is written by a sync (assert `retirement_people.updated_at` doesn't change).
- **Paused:** reason order; newest wins (a typed save during pause shows; a later snapshot replaces it); the
  no-balance case uses the stored value.
- **Negative balances [R1-8]:** one account negative shows; a sum below 0 clamps to 0.
- **Release [R1-5]:** from Linked, from Paused-hidden, Paused-missing and Paused-no-balance, and with a second link
  paused at another bank. A typed save and a relink each clear the note. Deleting a person frees its accounts.
  `DELETE /v1/me` removes links.
- **Missing:** `missing_since` set and cleared by `upsertAccounts`.
- **Refresh [R1-7]:** the selection (connected, linked, older than 20 h); it enqueues one task per item; the cursor
  matches a webhook sync with no new data.
- **Migration [R1-10]:** an existing typed person reads the same before and after, golden included. A linked PATCH
  gets 409.

**Shared**
- `RetirementBalanceDisplay`: every state × owner/member × Hide balances × one or two accounts.
- Field-first vs accounts-first. Date wording (Synced vs Balance as of). Snackbar text for a move with and without a
  release. The golden.

**Android Paparazzi (light, dark, 150%)**
- Balance sheet: typed field-first with offers, released accounts-first, linked, linked with "counted for Kelly",
  paused re-auth owner and member, paused hidden, moved-release (Kelly), no accounts, member linked.
- Wizard step 3. Person card linked and paused, with Hide balances. Settings sheet. Account settings row and picker.
- Look at the `_light` and `_font150` PNGs.

**iOS and web:** the same set, and an e2e: tick → total → untick → prefilled field; move with Undo.

**Manual (Sandbox):**
- Link `ins_109508`, which has the sandbox 401k and IRA.
- `/sandbox/item/reset_login` → Paused → Fix → Linked.
- Unlink → Released.
- Run the refresh endpoint by hand.

## 10. Build phases (for /review-council, one commit each)

1. **R1 Backend + shared:**
   - the migration, Visibility list, `RetirementLinks` with its locks, the overlay;
   - `balance_as_of` / `missing_since` in `upsertAccounts`; the API; release on unlink; the refresh endpoint and
     scheduler job;
   - shared model, display, repository, fakes, golden; README, CONTRACT; tests.
   - Deploy first: it's additive.
2. **R2 Android:** `QsCheckboxRow` amount, the Balance sheet states and order, caption, settings suffix, wizard
   create-then-link, account settings row and picker, Fix, snackbars and Undo, Paparazzi.
3. **R3 iOS:** the same screens, plus snapshots.
4. **R4 Web:** TS display from the golden, dialog and phone sheet, e2e.

## 11. Decisions (Matt, Dec 17 2026)

Matt accepted all seven recommendations below. Build to them; they are no longer open.

1. HSAs and taxable brokerage are **not** retirement money in v1.
2. One account counts for **one person**, with tap-to-move and Undo.
3. **Newest wins** while paused.
4. **No** Plaid Investments product for now.
5. **Daily refresh** at 06:00 Central for banks with linked retirement accounts.
6. Unlinking one of two banks **releases the whole person** (all links cleared, last total kept, one-time note).
7. Undo after a move gives the synced number, not the older typed one.
8. Matt, Dec 17 2026: synced balances grow from their date; typed ones count as entered today (§2.4).

### Questions as asked

1. **HSAs and taxable brokerage as retirement money?** *Recommend no for v1.* Adding them later is one line in the
   server list.
2. **One account, one person?** *Recommend yes*, with tap-to-move and Undo.
3. **"Newest wins" while paused:** a balance typed during a re-auth shows until a newer sync arrives, then the sync
   replaces it. *Recommend yes.*
4. **Plaid Investments product** for brokerage-only custodians? *Recommend not now*: it's billed separately and
   switching plans ends the Trial.
5. **Daily refresh** at 06:00 Central for linked-retirement banks? *Recommend yes.*
6. **Unlinking one of two banks releases the whole person** (both links cleared, last total kept). *Recommend yes*:
   otherwise the total silently drops.
7. **[R1-12] Undo after a move** gives Matt the synced number, not the older typed one. *Recommend accepting this*:
   keeping a second "previous typed" value for one Undo adds a column and a rule for very little.
