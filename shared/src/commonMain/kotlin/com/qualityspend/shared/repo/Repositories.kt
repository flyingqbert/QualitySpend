package com.qualityspend.shared.repo

import com.qualityspend.shared.api.TransactionSnapshotDto
import com.qualityspend.shared.auth.DevicePlatform
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.BalanceAlertKind
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.ApplyResult
import com.qualityspend.shared.model.AddedBillCard
import com.qualityspend.shared.model.BillCard
import com.qualityspend.shared.model.BillHistory
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillMonth
import com.qualityspend.shared.model.BillRemoval
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.HiddenBillSuggestions
import com.qualityspend.shared.model.NewBillCard
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.Device
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.Me
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Overview
import com.qualityspend.shared.model.ReviewQueue
import com.qualityspend.shared.model.GoalDraft
import com.qualityspend.shared.model.GoalPayment
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.Rule
import com.qualityspend.shared.model.RuleDraft
import com.qualityspend.shared.model.RuleSaved
import com.qualityspend.shared.model.SavingsEntry
import com.qualityspend.shared.model.SavingsGoal
import com.qualityspend.shared.model.PaycheckCandidate
import com.qualityspend.shared.model.SpendingDays
import com.qualityspend.shared.model.SpendingYear
import com.qualityspend.shared.model.Split
import com.qualityspend.shared.model.SyncResult
import com.qualityspend.shared.model.Transaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.yearMonth
import kotlin.time.Instant

/** "Today" for display logic; fixed in fakes so screenshots never change. */
interface AppClock {
    fun now(): Instant
    fun today(): LocalDate
    fun currentMonth(): YearMonth = today().yearMonth
}

sealed interface SessionEvent {
    /** Unauthorized, DeviceSignedOut, AccountDeleted or NotInvited: go to Sign in. */
    data class SignedOut(val reason: AppError) : SessionEvent
}

interface SessionRepository {
    val me: StateFlow<Loadable<Me>>
    val devices: StateFlow<Loadable<List<Device>>>
    val events: SharedFlow<SessionEvent>
    /**
     * Call right after sign-in: registers this device with the backend. On success, this person's pending guides
     * ([com.qualityspend.shared.prefs.PendingGuidesStore]) are in `Me.seenGuides` at once and are sent again.
     */
    suspend fun refreshMe(): ApiResult<Me>
    /**
     * A walkthrough ([Me.GUIDE_BILLS], [Me.GUIDE_WELCOME], [Me.GUIDE_WELCOME_WEB]) reached its write point. In this order:
     * the guide goes into this person's persisted pending set, `Me.seenGuides` has it, then the `PUT` is sent. 2xx or
     * 400 (older server) clears the pending entry and returns Ok; 401, offline or 5xx keep it, to be sent again after
     * the next [refreshMe] as this person (design/onboarding/plan.md §7.1). Show no error. Replays never call this.
     */
    suspend fun markGuideSeen(guide: String): ApiResult<Unit>
    suspend fun refreshDevices(): ApiResult<List<Device>>
    /**
     * Optimistic: the row disappears at once and comes back on error. A device already gone (404 [AppError.NotFound])
     * counts as done: Ok, and the row stays gone.
     */
    suspend fun signOutDevice(id: String): ApiResult<Unit>
    /**
     * Signs out every other device, or only [platform]'s (null = all others). Optimistic: those rows leave at once;
     * on Err the list goes back to exactly what it was. On Ok returns the server's count (it can be lower than the
     * rows removed, e.g. 0 when they were already signed out) and refreshes the list.
     */
    suspend fun signOutOtherDevices(platform: DevicePlatform? = null): ApiResult<Int>
    /**
     * Deletes the account on the server: bank connections end at Plaid and every transaction, category,
     * budget, rule, label and device is removed. Not optimistic; on success the caller signs out locally.
     */
    suspend fun deleteAccount(): ApiResult<Unit>
    /** On sign-out: drops every repository's in-memory cache. */
    fun clear()
}

interface ConnectionsRepository {
    val connections: StateFlow<Loadable<List<Connection>>>
    suspend fun refresh(): ApiResult<List<Connection>>
    /** Token for Plaid Link; pass [fixItemId] to open update mode ("Fix connection"). */
    suspend fun createLinkToken(fixItemId: String? = null, androidPackageName: String? = null): ApiResult<String>
    /** [accounts]: what Link says was picked (lets the server refuse a login that's already linked before exchanging). */
    suspend fun exchange(
        publicToken: String,
        institutionId: String?,
        institutionName: String?,
        accounts: List<com.qualityspend.shared.api.LinkedAccountDto> = emptyList(),
    ): ApiResult<Connection>
    suspend fun syncNow(itemId: String): ApiResult<SyncResult>
    /** Pull-to-refresh: "Sync now" for every connected item, then refresh everything shown. */
    suspend fun syncAll(): ApiResult<SyncResult>
    suspend fun reauthComplete(itemId: String): ApiResult<Connection>
    suspend fun remove(itemId: String): ApiResult<Unit>
    /**
     * "Show in QualitySpend" for one account. Optimistic (rolled back on failure); on success the
     * transactions, review queue, budgets and overview refresh, since accounts that aren't shown are left out of all of them.
     */
    suspend fun setAccountShown(accountId: String, shown: Boolean): ApiResult<Account>
    /** "Count in Overview & budgets". Optimistic; on success Overview and budgets reload. */
    suspend fun setAccountInOverview(accountId: String, inOverview: Boolean): ApiResult<Account>
    /**
     * "Pending charges come in reversed" (cards). Optimistic; on success transactions, budgets and Overview reload,
     * since the server flips the card's pending amounts.
     */
    suspend fun setPendingReversed(accountId: String, reversed: Boolean): ApiResult<Account>
    /**
     * A typed-in credit limit, or null to go back to what the bank reports. Optimistic, through the account's settings
     * save queue (see [setBalanceAlert]), so a limit and an alert amount typed one after the other reach the server in
     * that order. Returns Err only for a failure that was rolled back (show its `AppError.message`).
     */
    suspend fun setCreditLimit(accountId: String, limit: Money?): ApiResult<Unit>
    /**
     * A 529 account's projection plan: every save sends the full plan (null clears it). Optimistic, serialized per
     * account and latest-wins (design/529-projection/projection.md §7.2): edits made while one save is in flight replace
     * the queued one; a failure rolls back to the last confirmed plan unless a newer save is pending. Returns Err only
     * for a failure that was rolled back (show its `AppError.message`); a save replaced by a newer one returns Ok.
     */
    suspend fun setPlan529(accountId: String, plan: com.qualityspend.shared.model.Plan529?): ApiResult<Unit>
    /**
     * A balance alert's switch (design/balance-alerts/custom-amounts.md §3.3, §3.4): [cents] turns [kind] on at that
     * amount (the pre-fill, `BalanceAlertDisplay.prefillCents`), null turns it off. Optimistic, through one serialized
     * save queue per account (the switch, the alert amount and the credit limit): one PATCH in flight at a time, queued
     * saves of one field collapse to the newest, a save equal to what's already saved or queued sends nothing, and a
     * failure rolls back to the last server-confirmed values with the saves still queued re-applied on top. Returns Err
     * only for the save that failed (show `BalanceAlertDisplay.SAVE_FAILED` + `AppError.message`). Nothing counted moves,
     * so nothing reloads.
     */
    suspend fun setBalanceAlert(accountId: String, kind: BalanceAlertKind, cents: Long?): ApiResult<Unit>
    /**
     * A typed alert amount (keyboard Done, blur, the sheet closing), through the same queue as [setBalanceAlert]. Never
     * turns an alert on: dropped (Ok, nothing sent) when the alert is off by then, or a later queued save turns it off.
     */
    suspend fun saveBalanceAlertAmount(accountId: String, kind: BalanceAlertKind, cents: Long): ApiResult<Unit>
    /**
     * DEBUG BUILDS + LOCAL BACKEND ONLY: deletes every transaction (optionally every rule and label) and
     * syncs each bank from the beginning. On success every transaction list and derived screen reloads.
     */
    suspend fun devResetAndResync(removeRules: Boolean, removeLabels: Boolean): ApiResult<DevResetOutcome>
}

/** What a debug reset did: transactions deleted, transactions synced back, banks that failed to sync. */
data class DevResetOutcome(val removed: Int, val added: Int, val failedConnections: Int)

data class TransactionFilter(
    val month: YearMonth? = null,
    /** Inclusive date range (a year, or a custom range); either end may be open. */
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    /** A category id, or [Category.UNCATEGORIZED_ID]. */
    val categoryId: String? = null,
    val accountId: String? = null,
    val labelId: String? = null,
    val needsReview: Boolean? = null,
    val pending: Boolean? = null,
    val search: String? = null,
    /** Only accounts counted on Overview (its review card and Recent transactions). */
    val overviewOnly: Boolean = false,
    val pageSize: Int = 50,
    /**
     * Only what budgets count: accounts counted on Overview, not excluded, not paid from savings, and a split purchase
     * by its lines alone. With [month] and [categoryId] the rows add up to that budget line.
     */
    val spendingOnly: Boolean = false,
) {
    /** For Swift, which has no default arguments: every filter but [spendingOnly]. */
    constructor(
        month: YearMonth?, from: LocalDate?, to: LocalDate?, categoryId: String?, accountId: String?, labelId: String?,
        needsReview: Boolean?, pending: Boolean?, search: String?, overviewOnly: Boolean, pageSize: Int,
    ) : this(month, from, to, categoryId, accountId, labelId, needsReview, pending, search, overviewOnly, pageSize, spendingOnly = false)
}

data class PagedState(
    val items: List<Transaction> = emptyList(),
    /** First page / refresh in flight. */
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val endReached: Boolean = false,
    val error: AppError? = null,
    /** True once the first page has arrived (tells "empty" apart from "not loaded yet"). */
    val loaded: Boolean = false,
)

/** One list (one filter). Rows come from the shared cache, so edits anywhere show up here at once. */
interface TransactionPager {
    val filter: TransactionFilter
    val state: StateFlow<PagedState>
    /**
     * While true, a reload (a pull, a rule run elsewhere, a refused save) goes as deep as the list was and swaps in at
     * once; if one of its pages fails, the old list stays with the error. False (the default) reloads page one only. Set
     * it while selecting several, until a bulk save under way has ended too.
     */
    var keepDepth: Boolean
    suspend fun refresh()
    /** No-op when the end is reached or a load is running. */
    suspend fun loadMore()
}

/** Which purchases a bulk change is for. */
sealed interface BulkTarget {
    data class Rows(val ids: List<String>) : BulkTarget
    /**
     * Everything [filter] matches, found by the server; [expectedCount] is the number the person saw (a different one now
     * is refused: [AppError.CountChanged]). [loadedIds]: that list's loaded rows, the only ones changed before the server
     * answers.
     */
    data class Matching(val filter: TransactionFilter, val expectedCount: Int, val loadedIds: List<String>) : BulkTarget
}

sealed interface BulkChange {
    /** By hand, and marks them reviewed. Split purchases are skipped: they keep their lines and review state. */
    data class SetCategory(val categoryId: String) : BulkChange
    data class AddLabel(val labelId: String) : BulkChange
    data class RemoveLabel(val labelId: String) : BulkChange
}

/**
 * The server's numbers: [updated] rows changed, [reviewed] of them left Needs review, [splitsKept] split purchases
 * skipped. The words are `BulkDisplay.resultMessage`. [undo] is null when nothing changed, or when one of the rows was
 * edited while this was saving.
 */
data class BulkOutcome(val updated: Int, val reviewed: Int, val splitsKept: Int, val undo: BulkUndo?)

/** Takes one bulk change back ([TransactionsRepository.undoBulk]). Compared by identity. */
class BulkUndo internal constructor(
    internal val previous: List<TransactionSnapshotDto>,
    /** The change reached rows no list had loaded, so lists reload after Undo. */
    internal val reload: Boolean,
    /** [TransactionStore.reloads] when the change began: a list that reloaded since has dropped rows Undo brings back. */
    internal val reloads: Int = 0,
)

/** [skipped]: rows that couldn't be put back (gone or hidden now). */
data class BulkUndone(val restored: Int, val skipped: Int)

interface TransactionsRepository {
    fun pager(filter: TransactionFilter): TransactionPager
    /** Totals over everything [filter] matches, not just the pages loaded (paging fields are ignored). */
    suspend fun summary(filter: TransactionFilter): ApiResult<TransactionSummary>
    fun observe(id: String): Flow<Transaction?>
    suspend fun get(id: String): ApiResult<Transaction>

    /** Needs-review transactions, newest first. */
    val reviewQueue: StateFlow<ReviewQueue>
    suspend fun refreshReviewQueue()
    /**
     * The item to open after [afterId] is handled, passing over ones [skip] says are taken care of (e.g. a rule
     * being saved will file them: [Transaction.filedByMerchantRule]); null when nothing is left.
     */
    fun nextToReview(afterId: String, skip: (Transaction) -> Boolean = { false }): Transaction?

    suspend fun categorize(id: String, categoryId: String?, markReviewed: Boolean = true): ApiResult<Transaction>
    suspend fun markReviewed(id: String, reviewed: Boolean = true): ApiResult<Transaction>
    suspend fun setLabels(id: String, labelIds: List<String>): ApiResult<Transaction>
    /** An empty string clears the note. */
    suspend fun setNote(id: String, note: String): ApiResult<Transaction>
    suspend fun setExcluded(id: String, excluded: Boolean): ApiResult<Transaction>
    /** Empty list un-splits. Checked locally first: lines must add up ([AppError.SplitMismatch]). */
    suspend fun setSplits(id: String, splits: List<Split>): ApiResult<Transaction>
    /**
     * Undo: puts a transaction back the way it was before an edit ([previous] is the row captured
     * before the edit). Restores category and its source (a bank/rule suggestion comes back as a
     * suggestion), review state, labels, note, excluded and splits. Optimistic, like every edit.
     */
    suspend fun restore(previous: Transaction): ApiResult<Transaction>

    /**
     * One change to many purchases. Optimistic like every edit (split purchases are left alone for a category). Fails with
     * [AppError.CountChanged] when "all matching" is a different number now, and [AppError.NotFound] when a row is gone;
     * the lists reload after both.
     */
    suspend fun bulkUpdate(target: BulkTarget, change: BulkChange): ApiResult<BulkOutcome>
    /** Puts the purchases back as they were before that change. [AppError.NotFound] if [openBulkUndo] has moved on. */
    suspend fun undoBulk(undo: BulkUndo): ApiResult<BulkUndone>
    /**
     * The bulk change that can still be undone. Null once one of its purchases is edited again, a rule runs over past
     * purchases or categories are merged: Undo would wipe that too, so take its message away.
     */
    val openBulkUndo: StateFlow<BulkUndo?>
}

interface CategoriesRepository {
    /** Active categories in display order. */
    val categories: StateFlow<Loadable<List<Category>>>
    /** Including archived ones (Manage categories). */
    val allCategories: StateFlow<Loadable<List<Category>>>
    suspend fun refresh(): ApiResult<List<Category>>
    suspend fun create(name: String, monthlyBudget: Money?, rollover: Boolean): ApiResult<Category>
    suspend fun rename(id: String, name: String): ApiResult<Category>
    /** Null = "No budget (track only)". */
    suspend fun setBudget(id: String, monthlyBudget: Money?): ApiResult<Category>
    suspend fun setRollover(id: String, rollover: Boolean): ApiResult<Category>
    suspend fun setArchived(id: String, archived: Boolean): ApiResult<Category>
    /**
     * [ids]: the active categories in their new order. The server wants every category once, so the ones not listed
     * (archived) are appended in their current order; callers don't need to add them.
     */
    suspend fun reorder(ids: List<String>): ApiResult<Unit>
    suspend fun merge(id: String, intoId: String): ApiResult<Unit>
    /** "Uncategorized" for null or an unknown id. */
    fun nameOf(id: String?): String
}

interface LabelsRepository {
    val labels: StateFlow<Loadable<List<Label>>>
    suspend fun refresh(): ApiResult<List<Label>>
    suspend fun create(name: String): ApiResult<Label>
    suspend fun delete(id: String): ApiResult<Unit>
    fun nameOf(id: String): String?
}

interface RulesRepository {
    val rules: StateFlow<Loadable<List<Rule>>>
    suspend fun refresh(): ApiResult<List<Rule>>
    suspend fun create(draft: RuleDraft, applyToPast: Boolean = false): ApiResult<RuleSaved>
    suspend fun update(id: String, draft: RuleDraft, applyToPast: Boolean = false): ApiResult<RuleSaved>
    suspend fun setEnabled(id: String, enabled: Boolean): ApiResult<RuleSaved>
    suspend fun delete(id: String): ApiResult<Unit>
    suspend fun reorder(ids: List<String>): ApiResult<Unit>
    suspend fun applyToPast(id: String): ApiResult<ApplyResult>
    /** "Run all rules" over every transaction not categorized by hand; rule-filed ones leave Needs review. */
    suspend fun applyAll(): ApiResult<ApplyResult>
    /** "Always categorize Chipotle as Dining out": a merchant-is rule, applied to past transactions. */
    suspend fun alwaysCategorize(merchant: String, categoryId: String): ApiResult<RuleSaved>
}

interface BudgetsRepository {
    fun month(month: YearMonth): StateFlow<Loadable<BudgetMonth>>
    suspend fun refresh(month: YearMonth): ApiResult<BudgetMonth>
    /** One month only; null = "No budget" that month. */
    suspend fun setMonthOverride(month: YearMonth, categoryId: String, amount: Money?): ApiResult<BudgetMonth>
    suspend fun clearMonthOverride(month: YearMonth, categoryId: String): ApiResult<BudgetMonth>

    /**
     * One category's running totals by day in [month], against the month before (its graph); the last total is the
     * category's `spent`. Follows edits like [month] while someone watches it.
     */
    fun categoryDays(month: YearMonth, categoryId: String): StateFlow<Loadable<SpendingDays>>
    suspend fun refreshCategoryDays(month: YearMonth, categoryId: String): ApiResult<SpendingDays>
}

interface OverviewRepository {
    fun overview(month: YearMonth): StateFlow<Loadable<Overview>>
    suspend fun refresh(month: YearMonth): ApiResult<Overview>

    /**
     * Year in review: what each month of [year] spent, each equal to [overview]'s total for that month. Reloads after any
     * edit while someone watches it; a year nobody watches is dropped instead and loads again when opened.
     */
    fun spendingYear(year: Int): StateFlow<Loadable<SpendingYear>>
    suspend fun refreshSpendingYear(year: Int): ApiResult<SpendingYear>
}

/**
 * Savings goals and their ledgers. Money is set aside on paper only; the server adds the monthly
 * contributions (after every sync and hourly). Edits are optimistic and roll back on failure.
 */
/** A ledger's paging: [hasMore] older lines on the server, [loadingMore] while the next page loads, [error] if it failed. */
data class EntriesPaging(val hasMore: Boolean = false, val loadingMore: Boolean = false, val error: AppError? = null)

interface GoalsRepository {
    /** Every goal (completed and paid too), in display order. Filter on `status.holdsMoney`. */
    val goals: StateFlow<Loadable<List<SavingsGoal>>>
    /** Also reloads every ledger that's been loaded, so an open goal's history follows a sync. */
    suspend fun refresh(): ApiResult<List<SavingsGoal>>
    /** A goal's ledger, newest first: the pages loaded so far. [refreshEntries] loads the first page. */
    fun entries(goalId: String): StateFlow<Loadable<List<SavingsEntry>>>
    suspend fun refreshEntries(goalId: String): ApiResult<List<SavingsEntry>>
    /** Whether older ledger lines are left to load, and the load-more state ([refreshEntries] resets it). */
    fun entriesPaging(goalId: String): StateFlow<EntriesPaging>
    /** Appends the next page to [entries]; a no-op (Ok with what's loaded) when nothing is left or a load is running. */
    suspend fun loadMoreEntries(goalId: String): ApiResult<List<SavingsEntry>>
    /** Not optimistic (the server assigns the id); added to [goals] on success. */
    suspend fun create(draft: GoalDraft): ApiResult<SavingsGoal>
    /** Sends only what changed from the cached goal (so an untouched, no-longer-shown account isn't re-checked). */
    suspend fun update(id: String, draft: GoalDraft): ApiResult<SavingsGoal>
    /**
     * Mark complete ([GoalStatus.Completed]), "Release it" after paying from a goal ([GoalStatus.Paid]), or reopen
     * a completed or paid goal ([GoalStatus.Active]).
     */
    suspend fun setStatus(id: String, status: GoalStatus): ApiResult<SavingsGoal>
    /** "Pause saving" ([paused]) / "Resume saving" (saves again from today, no catch-up). Only goals that [SavingsGoal.canPause]. */
    suspend fun setSavingPaused(id: String, paused: Boolean): ApiResult<SavingsGoal>
    /** Repeating deposits into [accountId] to save on ("Every [N] paychecks"), newest payer first. Not cached. */
    suspend fun paycheckCandidates(accountId: String): ApiResult<List<PaycheckCandidate>>
    /** Deletes the goal and its history; purchases paid from it count in budgets again. */
    suspend fun delete(id: String): ApiResult<Unit>
    /** One-time add; allowed past the goal. */
    suspend fun addMoney(goalId: String, amount: Money, note: String? = null): ApiResult<SavingsEntry>
    /** Withdrawal; more than is saved fails locally with [AppError.Validation]. */
    suspend fun takeOut(goalId: String, amount: Money, note: String? = null): ApiResult<SavingsEntry>
    /** "Remove this entry" (any kind); returns the goal after it. Undo with [restoreEntry]. */
    suspend fun removeEntry(goalId: String, entryId: String): ApiResult<SavingsGoal>
    /** Puts a removed entry back as it was (same date and kind). */
    suspend fun restoreEntry(goalId: String, entry: SavingsEntry): ApiResult<SavingsEntry>
    /**
     * "Paid from savings": the purchase is paid from [goalId] (optimistic on the purchase and the goal; budgets
     * refresh after). The goal gives at most what it has saved ([GoalMath.paidAmount]); the purchase leaves budgets
     * in full. Emptied, the goal closes ([GoalStatus.Paid]); with money left ([GoalPayment.moneyLeft]) ask
     * Keep / Release ([setStatus] Paid). A non-purchase, a paid purchase or an empty goal fails locally ([AppError.Validation]).
     */
    suspend fun payFromGoal(transactionId: String, goalId: String): ApiResult<GoalPayment>
    /** Undo "Paid from savings" (optimistic): the purchase counts in budgets again and the goal reopens as needed. */
    suspend fun removePaidFromGoal(transactionId: String): ApiResult<GoalPayment>
    fun goal(id: String): SavingsGoal? = goals.value.value?.firstOrNull { it.id == id }
}

/**
 * Budgets › Bills: the household's bill cards, month by month. Months are cached and reload after edits elsewhere.
 *
 * Adding a suggestion, removing a card and hiding suggestions show at once, also over a refetch that lands meanwhile, and
 * go back if the server says no. Everything else shows when it's saved. After any change to the cards, labels or
 * suggestions, saved or not, the loaded months refetch once. Methods taking a `month` want the month on screen.
 */
interface BillsRepository {
    fun month(month: YearMonth): StateFlow<Loadable<BillMonth>>
    suspend fun refresh(month: YearMonth): ApiResult<BillMonth>
    /** The 12 months up to [month] for one card (oldest first) and the server's average / high / low. Not cached. */
    suspend fun history(typeId: String, month: YearMonth): ApiResult<BillHistory>

    /**
     * A card to [add] from [month] on. [amount]: withholding only (required). [suggestionKey]: the suggestion it's from,
     * which shows it at once. After an add that got no answer, the same card again reuses its `createId`, so it can't be
     * added twice.
     */
    fun newCard(month: YearMonth, kind: BillKind, name: String, amount: Money? = null, suggestionKey: String? = null): NewBillCard
    /** Adds [card]; a request that gets no answer is sent once more. A name that's taken is an error about the "name" field. */
    suspend fun add(card: NewBillCard): ApiResult<AddedBillCard>
    /** The saved card's id for a [NewBillCard.pendingId], known before [add] puts that card in the months; null until then. */
    fun savedCardId(pendingId: String): String?

    // rename, setLabel, createLabel and remove take a pending card's id too: they wait for its add and go out with the
    // real id. If the add fails they return its error, and a sign-out ends the wait; neither sends anything.

    /** Renames a card, in every month. Its label keeps its name. */
    suspend fun rename(typeId: String, name: String, month: YearMonth): ApiResult<BillCard>
    /** Ties a bill card to a label (null clears it). The card's `labelFrom` says from when the label counts. */
    suspend fun setLabel(typeId: String, labelId: String?, month: YearMonth): ApiResult<BillCard>
    /** Makes the label called [name] (or uses the one there is) and ties the card to it, in one step. */
    suspend fun createLabel(typeId: String, name: String, month: YearMonth): ApiResult<BillCard>
    /** Takes a card off the screen from [month] on; earlier months keep it. */
    suspend fun remove(typeId: String, month: YearMonth): ApiResult<BillRemoval>
    /** Undo of a [remove]: the card is back as it was, or an error says what changed since. */
    suspend fun undoRemove(removal: BillRemoval): ApiResult<Unit>

    /** Hides one suggestion for the household, or all of them (null). [month]: whose suggestions are on screen. */
    suspend fun hideSuggestions(month: YearMonth, key: String?): ApiResult<HiddenBillSuggestions>
    /** Undo of a [hideSuggestions], or every hidden suggestion (null: "Show suggestions"). */
    suspend fun restoreSuggestions(hidden: HiddenBillSuggestions?): ApiResult<Unit>

    /** One card's amount for [month] (withholding: saves the month's whole set, so the next month carries from it). */
    suspend fun setAmount(typeId: String, month: YearMonth, amount: Money): ApiResult<BillMonth>
    /** Removes a bill amount typed in for [month] (the card shows "—" again). */
    suspend fun removeAmount(typeId: String, month: YearMonth): ApiResult<BillMonth>
    /** The month's "Balance before" (null clears it and hides the month's math). */
    suspend fun setBalanceBefore(month: YearMonth, balance: Money?): ApiResult<BillMonth>

    /** The walkthrough was closed: [SessionRepository.markGuideSeen] for [Me.GUIDE_BILLS]. Show no error. */
    suspend fun markWalkthroughSeen(): ApiResult<Unit>
}


/**
 * The manual retirement calculator: household assumptions and 0–2 people, typed in by hand. The projection is
 * computed on device by [com.qualityspend.shared.model.RetirementMath]. Edits are optimistic and roll back on failure.
 */
interface RetirementRepository {
    val retirement: StateFlow<Loadable<com.qualityspend.shared.model.Retirement>>
    suspend fun refresh(): ApiResult<com.qualityspend.shared.model.Retirement>
    /** Returns and tax (slider values save on release). Optimistic; out-of-range values fail locally. */
    suspend fun updateSettings(settings: com.qualityspend.shared.model.RetirementSettings): ApiResult<com.qualityspend.shared.model.RetirementSettings>
    /** Not optimistic (the server assigns the id); added on success. A third person fails locally ("Two people max"). */
    suspend fun addPerson(draft: com.qualityspend.shared.model.RetirementPersonDraft): ApiResult<com.qualityspend.shared.model.RetirementPerson>
    /**
     * Sends only what changed from the cached person (optimistic). Undo is this call with the snapshot taken when the
     * editor opened (`person.toDraft()`).
     */
    suspend fun updatePerson(id: String, draft: com.qualityspend.shared.model.RetirementPersonDraft): ApiResult<com.qualityspend.shared.model.RetirementPerson>
    /**
     * The balance sheet's Save: always sent, so "updated" moves to now even when the amount didn't change. Optimistic.
     * Clears the release note. A Linked person's balance syncs: that fails locally with [com.qualityspend.shared.model.BALANCE_LINKED_MESSAGE].
     */
    suspend fun setBalance(id: String, balance: Money): ApiResult<com.qualityspend.shared.model.RetirementPerson>
    /** Optimistic: the person disappears at once and comes back if the delete fails. */
    suspend fun deletePerson(id: String): ApiResult<Unit>
    /**
     * Ticks [accountId] to count toward [personId]'s balance (owner only; idempotent). An account that counted for the
     * other person moves; if it was their last, their balance is typed in again. Optimistic (the tick and the totals,
     * worked out like the server: `Retirement.withLink`), rolled back on failure; the server's plan replaces it on
     * success. Returns what changed for the snackbar ("Roth IRA ••0912 moved to Matt.") and Undo (link it back to
     * `movedFrom`, or [unlink]).
     */
    suspend fun link(personId: String, accountId: String): ApiResult<com.qualityspend.shared.model.RetirementLinkChange>
    /** Unticks it (idempotent). The person's last account: their balance is typed in again at the synced total. Optimistic. */
    suspend fun unlink(personId: String, accountId: String): ApiResult<com.qualityspend.shared.model.RetirementLinkChange>
    fun person(id: String): com.qualityspend.shared.model.RetirementPerson? = retirement.value.value?.person(id)
}

/**
 * The Add person wizard's Save (design/retirement-balances §3.3): [RetirementRepository.addPerson] with the ticked, clamped sum, then one
 * [RetirementRepository.link] per `draft.accountIds`. Failure policy: a failed create is the error; a failed link doesn't stop the others,
 * the person stays typed at the ticked sum (the Balance sheet can retry), and the first failure's message is the
 * notice. Otherwise the notice is the last move's snackbar ("IRA ••5521 moved to Kelly. Matt's balance is typed in
 * again.") with its Undo.
 * An extension, not a member: a decorator (`by repo`) that overrides `addPerson`/`link` is still the one called.
 */
suspend fun RetirementRepository.addPersonAndLink(
    draft: com.qualityspend.shared.model.RetirementPersonDraft,
): ApiResult<com.qualityspend.shared.model.RetirementAdded> {
    val created = when (val r = addPerson(draft)) {
        is ApiResult.Ok -> r.value
        is ApiResult.Err -> return r
    }
    val steps = draft.accountIds.map { accountId ->
        when (val r = link(created.id, accountId)) {
            is ApiResult.Err -> com.qualityspend.shared.model.RetirementLinkStep(r.error.message, null)
            is ApiResult.Ok -> com.qualityspend.shared.model.RetirementLinkStep(
                null,
                retirement.value.value?.let { after ->
                    com.qualityspend.shared.display.RetirementBalanceDisplay.linkOutcome(after, created.id, accountId, true, r.value)
                },
            )
        }
    }
    val notice = com.qualityspend.shared.display.RetirementBalanceDisplay.addedNotice(steps)
    return ApiResult.Ok(com.qualityspend.shared.model.RetirementAdded(person(created.id) ?: created, notice))
}

/**
 * Family: who shares this data (`GET /v1/family`). Gate screens on `family.capabilities` / `me.role.capabilities`.
 * Joining or leaving swaps the whole data set, so on success every repository cache is dropped (like sign-out, without
 * [SessionEvent.SignedOut]) and `SessionRepository.me` is reloaded; the app then goes back to Overview, which reloads.
 */
interface FamilyRepository {
    val family: StateFlow<Loadable<com.qualityspend.shared.model.Family>>
    suspend fun refresh(): ApiResult<com.qualityspend.shared.model.Family>
    /**
     * Owner: invite [email] (trimmed). Not optimistic (the server makes the code); on Ok the pending invite is listed,
     * replacing an older one for the same email. `AlreadyMember` if they're in the family, `OwnerOnly` for a member.
     */
    suspend fun invite(email: String): ApiResult<com.qualityspend.shared.model.CreatedInvite>
    /** Owner: withdraw an invite. Optimistic: it disappears at once and comes back if the call fails. */
    suspend fun cancelInvite(id: String): ApiResult<Unit>
    /** Owner: remove a member (they get a fresh, empty account). Optimistic, restored on failure. */
    suspend fun removeMember(personId: String): ApiResult<Unit>
    /**
     * Join with a typed or scanned code (any case, dash and spaces optional). A malformed code fails locally with
     * `InvalidCode` (no request). Server errors: `InvalidCode`, `HasBanks`, `AlreadyMember`, `Validation` (has members,
     * too many tries). Not optimistic: the caller's own data is deleted on the server. On Ok every cache is dropped.
     */
    suspend fun join(code: String): ApiResult<com.qualityspend.shared.model.Family>
    /** Member: leave; back to a fresh, empty account. Not optimistic; on Ok every cache is dropped. */
    suspend fun leave(): ApiResult<Unit>
}

/** [total] = purchases minus refunds; card payments, transfers and income ([excludedCount]) aren't added. */
data class TransactionSummary(val count: Int, val total: Money, val excludedCount: Int)

/**
 * The device's local date as it changes: emits today's date on collection, then again each time the local date moves
 * (midnight, a time zone or clock change). Collect it only while a screen is shown.
 */
interface LocalDateTicker {
    val dates: kotlinx.coroutines.flow.Flow<LocalDate>
}

/**
 * Upcoming expenses (`GET /v1/upcoming`): recurring series as of the device's date. The server decides every status,
 * section, card row and total; format with `UpcomingDisplay`. The list is **stale** when the device's date isn't the
 * list's `today`: show it with `fresh = false` (absolute dates, no totals) until a refetch succeeds. While [list] is
 * collected, a date change ([LocalDateTicker]) refetches; it also reloads after data changes (sync, labels, rules).
 */
interface UpcomingRepository {
    val list: StateFlow<Loadable<com.qualityspend.shared.model.UpcomingList>>
    /** A list is cached and was made for another day than [localToday]. False with nothing cached. */
    fun isStale(localToday: LocalDate): Boolean
    /** Fetches for the device's date (`?today=`). Failures keep the cached list (`Loadable.error`: show `readMessage`). */
    suspend fun refresh(): ApiResult<com.qualityspend.shared.model.UpcomingList>
    /** App foreground and screen resume: fetches when nothing is cached or the list is stale; otherwise null (no request). */
    suspend fun refreshIfStale(): ApiResult<com.qualityspend.shared.model.UpcomingList>?
    /** A series' newest 6 charges for its sheet, newest first. Not cached. `NotFound` once the series is gone. */
    suspend fun charges(id: String): ApiResult<List<Transaction>>
    /**
     * "Not recurring": optimistic, the row leaves the list and the merchant joins `dismissed` at once; it comes back if
     * the call fails (show `.message`). On success the list is refetched for the server's new total and card rows.
     */
    suspend fun dismiss(id: String): ApiResult<Unit>
    /** "Bring back" / Undo: optimistic (Undo puts the row back where it was); rolled back on failure; then refetched. */
    suspend fun restore(id: String): ApiResult<Unit>
}

/**
 * This person's notification settings (`GET` / `PATCH /v1/notifications/settings`; design/push-notifications/settings.md
 * §3.1). Every write is one field (a key) and optimistic: per key one request in flight and at most one pending (a newer
 * tap replaces it); a failure rolls back to the last confirmed value only when nothing newer is pending, and only then
 * returns Err (show `.message`). A refresh keeps the on-screen value of keys with a save pending.
 */
interface NotificationSettingsRepository {
    val settings: StateFlow<Loadable<com.qualityspend.shared.model.NotificationSettings>>
    /** Failures keep the cached settings (`Loadable.error`: show `readMessage`). */
    suspend fun refresh(): ApiResult<com.qualityspend.shared.model.NotificationSettings>
    /**
     * Screen resume: fetches when nothing is cached, the copy is over [STALE_AFTER] old, or the device's date changed
     * since it loaded (a new month's mutes). Otherwise null (no request).
     */
    suspend fun refreshIfStale(): ApiResult<com.qualityspend.shared.model.NotificationSettings>?
    /**
     * One switch. A member's [com.qualityspend.shared.model.NotificationSwitch.Reauth] fails locally (`OwnerOnly`, no
     * request); a 403 `owner_only` from the server (the role changed) rolls back with "Only the family owner gets bank
     * alerts." and refetches.
     */
    suspend fun setEnabled(switch: com.qualityspend.shared.model.NotificationSwitch, on: Boolean): ApiResult<Unit>
    /** A quiet-hours time ("22:00"). Fails locally (`Validation`, no request) on a time off the half hour or equal to the other edge. */
    suspend fun setQuietTime(edge: com.qualityspend.shared.model.QuietEdge, time: String): ApiResult<Unit>

    companion object {
        val STALE_AFTER: kotlin.time.Duration = kotlin.time.Duration.parse("5m")
    }
}
