package com.qualityspend.shared.api

import kotlinx.datetime.TimeZone
import com.qualityspend.shared.auth.ApiConfig
import com.qualityspend.shared.auth.AuthProvider
import com.qualityspend.shared.auth.DeviceInfo
import com.qualityspend.shared.auth.DevicePlatform
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer

/** The same JSON settings as the backend's `apiJson`. */
val QualitySpendJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = true
    encodeDefaults = true
}

/** Query parameters for `GET /v1/transactions`; null fields are left out. */
data class TransactionQuery(
    val month: String? = null,
    /** Inclusive ISO dates ("2026-11-03"). */
    val from: String? = null,
    val to: String? = null,
    val category: String? = null,
    val accountId: String? = null,
    val labelId: String? = null,
    val needsReview: Boolean? = null,
    val pending: Boolean? = null,
    val search: String? = null,
    val overview: Boolean? = null,
    /** Only what budgets count. */
    val spending: Boolean? = null,
    val limit: Int? = null,
    val cursor: String? = null,
)

/**
 * Every `/v1` endpoint as a suspend function returning [ApiResult]. Adds the bearer token from
 * [AuthProvider] and the device headers to each call, retries once with a refreshed token on 401,
 * and turns error bodies into typed [AppError]s. Never throws (except cancellation).
 */
class QualitySpendApi(
    engine: HttpClientEngine,
    private val config: ApiConfig,
    private val auth: AuthProvider,
    private val device: DeviceInfo,
    /** Called with Unauthorized / DeviceSignedOut / AccountDeleted so the session can send the person to Sign in. */
    private val onSignedOut: (AppError) -> Unit = {},
) {
    private val client = HttpClient(engine) {
        expectSuccess = false
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 15_000
        }
        defaultRequest {
            header("X-Device-Id", device.id)
            header("X-Device-Name", device.name)
            header("X-Device-Platform", device.platform.header)
            header("X-Time-Zone", TimeZone.currentSystemDefault().id)
            header("X-Client-Platform", device.platform.header)
            config.clientVersion?.let { header("X-Client-Version", it) }
        }
    }

    // ---------- Account & devices ----------
    suspend fun me(): ApiResult<MeResponse> = get("/v1/me")
    /** The signed-in person has seen a walkthrough ("bills", "welcome", "welcome_web"). Idempotent; an unknown one is 400. */
    suspend fun markGuideSeen(guide: String): ApiResult<Unit> = send(HttpMethod.Put, "/v1/me/guides/${guide.p}")
    suspend fun devices(): ApiResult<List<DeviceDto>> = get("/v1/devices")
    suspend fun signOutDevice(id: String): ApiResult<Unit> = send(HttpMethod.Delete, "/v1/devices/${id.p}")
    /** Delete account: ends bank connections and deletes everything this user owns, on every device. */
    suspend fun deleteAccount(): ApiResult<Unit> = send(HttpMethod.Delete, "/v1/me")
    /** [platform] null sends no body (every other device; works on any server); else `{"platform":"web"}`. */
    suspend fun signOutOtherDevices(platform: DevicePlatform? = null): ApiResult<SignOutOthersResponse> =
        if (platform == null) send(HttpMethod.Post, "/v1/devices/sign-out-others")
        else send(HttpMethod.Post, "/v1/devices/sign-out-others", SignOutOthersRequest(platform.header))
    /** Sets this device's push token (moving it off any other device row). 409 `push_token_conflict`: retry later. */
    suspend fun registerPushToken(token: String): ApiResult<Unit> = send(HttpMethod.Post, "/v1/devices/push-token", PushTokenRequest(token))
    /** Clears this device's push token (idempotent). */
    suspend fun clearPushToken(): ApiResult<Unit> = send(HttpMethod.Delete, "/v1/devices/push-token")

    // ---------- Notification settings (the caller's own) ----------
    suspend fun notificationSettings(): ApiResult<NotificationSettingsDto> = get("/v1/notifications/settings")
    /** Scalar fields only; a member sending `reauthEnabled` gets [com.qualityspend.shared.core.AppError.OwnerOnly]. */
    suspend fun updateNotificationSettings(update: NotificationSettingsUpdate): ApiResult<NotificationSettingsDto> =
        send(HttpMethod.Patch, "/v1/notifications/settings", update)
    /** Budget alerts for one category: [off] true adds it to "never alert", false removes it. Idempotent. */
    suspend fun setCategoryAlertsOff(categoryId: String, off: Boolean): ApiResult<Unit> =
        send(if (off) HttpMethod.Put else HttpMethod.Delete, "/v1/notifications/off-categories/${categoryId.p}")
    /** Mutes ([muted] true) or unmutes one Upcoming series' reminders. Idempotent. */
    suspend fun setSeriesMuted(seriesId: String, muted: Boolean): ApiResult<Unit> =
        send(if (muted) HttpMethod.Put else HttpMethod.Delete, "/v1/notifications/muted-series/${seriesId.p}")
    /**
     * Mutes ([muted] true) or unmutes one category's budget alerts for [month] ("YYYY-MM": the current month, or the
     * previous one, which changes nothing). An older month is 400 `month_closed`: that mute has already ended.
     */
    suspend fun setCategoryMuted(categoryId: String, month: String, muted: Boolean): ApiResult<Unit> =
        send(if (muted) HttpMethod.Put else HttpMethod.Delete, "/v1/notifications/mutes/${categoryId.p}/${month.p}")

    // ---------- Connections ----------
    suspend fun linkToken(req: LinkTokenRequest): ApiResult<LinkTokenResponse> = send(HttpMethod.Post, "/v1/plaid/link-token", req)
    suspend fun exchange(req: ExchangeRequest): ApiResult<ConnectionDto> = send(HttpMethod.Post, "/v1/plaid/exchange", req)
    suspend fun connections(): ApiResult<List<ConnectionDto>> = get("/v1/connections")
    suspend fun syncConnection(id: String): ApiResult<SyncResultDto> = send(HttpMethod.Post, "/v1/connections/${id.p}/sync", itemId = id)
    suspend fun reauthComplete(id: String): ApiResult<ConnectionDto> = send(HttpMethod.Post, "/v1/connections/${id.p}/reauth-complete", itemId = id)
    suspend fun removeConnection(id: String): ApiResult<Unit> = send(HttpMethod.Delete, "/v1/connections/${id.p}")
    suspend fun updateAccount(id: String, update: AccountUpdate): ApiResult<AccountDto> =
        send(HttpMethod.Patch, "/v1/accounts/${id.p}", update)

    // ---------- Transactions ----------
    /** LOCAL ONLY: 404 on any server that isn't running with APP_ENV=local. */
    suspend fun devReset(req: DevResetRequest): ApiResult<DevResetResult> = send(HttpMethod.Post, "/v1/dev/reset", req)
    suspend fun transactions(q: TransactionQuery): ApiResult<TransactionPage> = get("/v1/transactions") {
        filterParameters(q)
        parameter("limit", q.limit)
        parameter("cursor", q.cursor)
    }

    /** Totals over every transaction [q]'s filters match (limit and cursor are ignored). */
    suspend fun transactionSummary(q: TransactionQuery): ApiResult<TransactionSummaryDto> =
        get("/v1/transactions/summary") { filterParameters(q) }

    private fun io.ktor.client.request.HttpRequestBuilder.filterParameters(q: TransactionQuery) {
        parameter("month", q.month)
        parameter("from", q.from)
        parameter("to", q.to)
        parameter("category", q.category)
        parameter("accountId", q.accountId)
        parameter("labelId", q.labelId)
        parameter("needsReview", q.needsReview)
        parameter("pending", q.pending)
        parameter("search", q.search?.takeIf { it.isNotBlank() })
        parameter("overview", q.overview)
        parameter("spending", q.spending)
    }
    suspend fun transaction(id: String): ApiResult<TransactionDto> = get("/v1/transactions/${id.p}")
    suspend fun updateTransaction(id: String, update: TransactionUpdate): ApiResult<TransactionDto> =
        send(HttpMethod.Patch, "/v1/transactions/${id.p}", update)
    suspend fun bulkUpdate(req: BulkTransactionUpdate): ApiResult<BulkUpdateResponse> = send(HttpMethod.Post, "/v1/transactions/bulk", req)
    /** Undo a bulk change: puts each snapshot back; rows that are gone, hidden or not the caller's are skipped and counted. */
    suspend fun restoreTransactions(req: RestoreTransactionsRequest): ApiResult<RestoreTransactionsResponse> =
        send(HttpMethod.Post, "/v1/transactions/restore", req)
    suspend fun setSplits(id: String, splits: List<SplitDto>): ApiResult<TransactionDto> =
        send(HttpMethod.Put, "/v1/transactions/${id.p}/splits", SplitsRequest(splits))

    // ---------- Categories ----------
    suspend fun categories(includeArchived: Boolean = false): ApiResult<List<CategoryDto>> =
        get("/v1/categories") { if (includeArchived) parameter("includeArchived", true) }
    suspend fun createCategory(req: CreateCategoryRequest): ApiResult<CategoryDto> = send(HttpMethod.Post, "/v1/categories", req)
    suspend fun updateCategory(id: String, req: UpdateCategoryRequest): ApiResult<CategoryDto> =
        send(HttpMethod.Patch, "/v1/categories/${id.p}", req)
    suspend fun reorderCategories(ids: List<String>): ApiResult<Unit> = send(HttpMethod.Post, "/v1/categories/reorder", ReorderRequest(ids))
    suspend fun mergeCategory(id: String, intoId: String): ApiResult<Unit> =
        send(HttpMethod.Post, "/v1/categories/${id.p}/merge", MergeCategoryRequest(intoId))

    // ---------- Labels ----------
    suspend fun labels(): ApiResult<List<LabelDto>> = get("/v1/labels")
    suspend fun createLabel(name: String): ApiResult<LabelDto> = send(HttpMethod.Post, "/v1/labels", CreateLabelRequest(name))
    suspend fun deleteLabel(id: String): ApiResult<Unit> = send(HttpMethod.Delete, "/v1/labels/${id.p}")

    // ---------- Rules ----------
    suspend fun rules(): ApiResult<List<RuleDto>> = get("/v1/rules")
    suspend fun createRule(req: RuleRequest): ApiResult<RuleWithResult> = send(HttpMethod.Post, "/v1/rules", req)
    suspend fun updateRule(id: String, req: RuleRequest): ApiResult<RuleWithResult> = send(HttpMethod.Put, "/v1/rules/${id.p}", req)
    suspend fun deleteRule(id: String): ApiResult<Unit> = send(HttpMethod.Delete, "/v1/rules/${id.p}")
    suspend fun reorderRules(ids: List<String>): ApiResult<Unit> = send(HttpMethod.Post, "/v1/rules/reorder", ReorderRequest(ids))
    suspend fun applyAllRules(): ApiResult<ApplyRuleResult> = send(HttpMethod.Post, "/v1/rules/apply")
    suspend fun applyRule(id: String): ApiResult<ApplyRuleResult> = send(HttpMethod.Post, "/v1/rules/${id.p}/apply")

    // ---------- Budgets & overview ----------
    suspend fun budget(month: String): ApiResult<BudgetMonthDto> = get("/v1/budgets/${month.p}")
    /** One category's running totals by day for [month], and the month before. */
    suspend fun budgetDays(month: String, categoryId: String): ApiResult<SpendingDaysDto> = get("/v1/budgets/${month.p}/${categoryId.p}/days")
    /** Year in review: each month's spending in [year]. */
    suspend fun spendingYear(year: Int): ApiResult<SpendingYearDto> = get("/v1/spending/years/$year")
    // Bills: [today] is the device's local date (YYYY-MM-DD) on every call that returns a month or acts in one.
    suspend fun bills(month: String, today: String): ApiResult<BillMonthDto> = get("/v1/bills/${month.p}") { parameter("today", today) }
    /** The 12 months up to [month] for one bill card. */
    suspend fun billHistory(typeId: String, month: String): ApiResult<List<BillPointDto>> = get("/v1/bill-types/${typeId.p}/history?month=${month.p}")
    /** The 12 months up to [month] for one bill card, with the server's average / high / low (the chart sheet). */
    suspend fun billChart(typeId: String, month: String): ApiResult<BillHistoryDto> = get("/v1/bill-types/${typeId.p}/chart?month=${month.p}")
    /** Adds a card from [month] on. The same `createId` again changes nothing and returns the card. */
    suspend fun createBillType(month: String, req: CreateBillTypeRequest, today: String): ApiResult<CreatedBillTypeDto> =
        send(HttpMethod.Post, "/v1/bills/${month.p}/types?today=${today.p}", req)
    suspend fun updateBillType(typeId: String, req: BillTypeUpdate, today: String): ApiResult<BillCardDto> =
        send(HttpMethod.Patch, "/v1/bill-types/${typeId.p}?today=${today.p}", req)
    /** Takes a card off the screen from [month] on. Its `previous` is what [restoreBillType] (Undo) needs. */
    suspend fun removeBillType(typeId: String, month: String, today: String): ApiResult<RemovedBillTypeDto> =
        send(HttpMethod.Post, "/v1/bill-types/${typeId.p}/remove?today=${today.p}", RemoveBillTypeRequest(month))
    suspend fun restoreBillType(typeId: String, req: RestoreBillTypeRequest, today: String): ApiResult<BillMonthDto> =
        send(HttpMethod.Post, "/v1/bill-types/${typeId.p}/restore?today=${today.p}", req)
    suspend fun dismissBillSuggestions(req: BillSuggestionsRequest): ApiResult<Unit> = send(HttpMethod.Post, "/v1/bill-suggestions/dismiss", req)
    suspend fun restoreBillSuggestions(req: BillSuggestionsRequest): ApiResult<Unit> = send(HttpMethod.Post, "/v1/bill-suggestions/restore", req)
    suspend fun setBillAmount(month: String, typeId: String, cents: Long, today: String): ApiResult<BillMonthDto> =
        send(HttpMethod.Put, "/v1/bills/${month.p}/types/${typeId.p}?today=${today.p}", BillAmountUpdate(cents))
    /** Removes a bill amount typed in for [month]. */
    suspend fun removeBillAmount(month: String, typeId: String, today: String): ApiResult<BillMonthDto> =
        send(HttpMethod.Delete, "/v1/bills/${month.p}/types/${typeId.p}?today=${today.p}")
    suspend fun setBillBalance(month: String, cents: Long?, today: String): ApiResult<BillMonthDto> =
        send(HttpMethod.Put, "/v1/bills/${month.p}/balance?today=${today.p}", BillBalanceUpdate(cents))
    suspend fun setMonthBudget(month: String, categoryId: String, amountCents: Long?): ApiResult<BudgetMonthDto> =
        send(HttpMethod.Put, "/v1/budgets/${month.p}/${categoryId.p}", SetBudgetRequest(amountCents))
    suspend fun clearMonthBudget(month: String, categoryId: String): ApiResult<BudgetMonthDto> =
        send(HttpMethod.Delete, "/v1/budgets/${month.p}/${categoryId.p}")
    suspend fun overview(month: String): ApiResult<OverviewDto> = get("/v1/overview") { parameter("month", month) }

    // ---------- Savings goals ----------
    /** "Paid from savings": returns the purchase and the goal after it. */
    suspend fun payFromGoal(transactionId: String, goalId: String): ApiResult<PaidFromGoalResult> =
        send(HttpMethod.Post, "/v1/transactions/${transactionId.p}/paid-from-goal", PayFromGoalRequest(goalId))
    /** Undo "Paid from savings": the purchase counts in budgets again. */
    suspend fun removePaidFromGoal(transactionId: String): ApiResult<PaidFromGoalResult> =
        send(HttpMethod.Delete, "/v1/transactions/${transactionId.p}/paid-from-goal")
    suspend fun goals(): ApiResult<List<SavingsGoalDto>> = get("/v1/goals")
    /** Repeating deposits into [accountId] to save on (newest payer first). */
    suspend fun paycheckCandidates(accountId: String): ApiResult<List<PaycheckCandidateDto>> =
        get("/v1/goals/paycheck-candidates") { parameter("accountId", accountId) }
    suspend fun createGoal(req: CreateGoalRequest): ApiResult<SavingsGoalDto> = send(HttpMethod.Post, "/v1/goals", req)
    suspend fun updateGoal(id: String, req: UpdateGoalRequest): ApiResult<SavingsGoalDto> = send(HttpMethod.Patch, "/v1/goals/${id.p}", req)
    suspend fun deleteGoal(id: String): ApiResult<Unit> = send(HttpMethod.Delete, "/v1/goals/${id.p}")
    /** One page of the ledger, newest first; pass the previous page's `nextCursor` for the next. */
    suspend fun goalEntries(id: String, limit: Int? = null, cursor: String? = null): ApiResult<SavingsEntryPage> =
        get("/v1/goals/${id.p}/entries") {
            parameter("limit", limit)
            parameter("cursor", cursor)
        }
    suspend fun addGoalEntry(id: String, req: AddEntryRequest): ApiResult<GoalEntryResult> = send(HttpMethod.Post, "/v1/goals/${id.p}/entries", req)
    /** "Remove this entry"; returns the goal after it. */
    suspend fun deleteGoalEntry(id: String, entryId: String): ApiResult<SavingsGoalDto> =
        send(HttpMethod.Delete, "/v1/goals/${id.p}/entries/${entryId.p}")
    /** Undo a removal: the entry comes back as it was. */
    suspend fun restoreGoalEntry(id: String, entryId: String): ApiResult<GoalEntryResult> =
        send(HttpMethod.Post, "/v1/goals/${id.p}/entries/${entryId.p}/restore")

    // ---------- Retirement ----------
    suspend fun retirement(): ApiResult<RetirementDto> = get("/v1/retirement")
    suspend fun updateRetirementSettings(req: UpdateRetirementSettingsRequest): ApiResult<RetirementSettingsDto> =
        send(HttpMethod.Patch, "/v1/retirement/settings", req)
    suspend fun createRetirementPerson(req: CreateRetirementPersonRequest): ApiResult<RetirementPersonDto> =
        send(HttpMethod.Post, "/v1/retirement/people", req)
    suspend fun updateRetirementPerson(id: String, req: UpdateRetirementPersonRequest): ApiResult<RetirementPersonDto> =
        send(HttpMethod.Patch, "/v1/retirement/people/${id.p}", req)
    suspend fun deleteRetirementPerson(id: String): ApiResult<Unit> = send(HttpMethod.Delete, "/v1/retirement/people/${id.p}")
    /** Counts [accountId] toward [personId]'s balance (moving it from the other person if it counted for them). Idempotent. */
    suspend fun linkRetirementAccount(personId: String, accountId: String): ApiResult<RetirementLinkResultDto> =
        send(HttpMethod.Put, "/v1/retirement/people/${personId.p}/accounts/${accountId.p}")
    /** Stops counting [accountId] toward [personId]'s balance. Idempotent. */
    suspend fun unlinkRetirementAccount(personId: String, accountId: String): ApiResult<RetirementLinkResultDto> =
        send(HttpMethod.Delete, "/v1/retirement/people/${personId.p}/accounts/${accountId.p}")

    // ---------- Family ----------
    suspend fun family(): ApiResult<FamilyDto> = get("/v1/family")
    /** Owner only. The code in the answer is shown only now (the server keeps its hash). */
    suspend fun createInvite(email: String): ApiResult<CreatedInviteDto> = send(HttpMethod.Post, "/v1/family/invites", CreateInviteRequest(email))
    suspend fun cancelInvite(id: String): ApiResult<Unit> = send(HttpMethod.Delete, "/v1/family/invites/${id.p}")
    suspend fun removeMember(personId: String): ApiResult<Unit> = send(HttpMethod.Delete, "/v1/family/members/${personId.p}")
    /** Deletes the caller's own data and joins; returns the family as the new member sees it. */
    suspend fun joinFamily(code: String): ApiResult<FamilyDto> = send(HttpMethod.Post, "/v1/family/join", JoinFamilyRequest(code))
    suspend fun leaveFamily(): ApiResult<Unit> = send(HttpMethod.Post, "/v1/family/leave")

    // ---------- Upcoming ----------
    /** [today] is the device's local date (YYYY-MM-DD); the server uses it when within 2 days of its own and echoes it. */
    suspend fun upcoming(today: String): ApiResult<UpcomingListDto> = get("/v1/upcoming") { parameter("today", today) }
    /** A series' newest 6 charges, newest first. 404 once the series is gone (or the id is stale). */
    suspend fun upcomingCharges(id: String, today: String): ApiResult<List<TransactionDto>> =
        get("/v1/upcoming/${id.p}/charges") { parameter("today", today) }
    suspend fun dismissUpcoming(id: String): ApiResult<UpcomingDismissResult> = send(HttpMethod.Post, "/v1/upcoming/${id.p}/dismiss")
    suspend fun restoreUpcoming(id: String): ApiResult<UpcomingDismissResult> = send(HttpMethod.Post, "/v1/upcoming/${id.p}/restore")

    // ---------- plumbing ----------

    private val String.p get() = encodeURLPathPart()

    private suspend inline fun <reified T> get(
        path: String,
        noinline block: HttpRequestBuilder.() -> Unit = {},
    ): ApiResult<T> = call(HttpMethod.Get, path, null, serializer(), null, block)

    private suspend inline fun <reified T> send(
        method: HttpMethod,
        path: String,
        itemId: String? = null,
    ): ApiResult<T> = call(method, path, null, serializer(), itemId) {}

    private suspend inline fun <reified B, reified T> send(
        method: HttpMethod,
        path: String,
        body: B,
        itemId: String? = null,
    ): ApiResult<T> = call(method, path, QualitySpendJson.encodeToString(serializer<B>(), body), serializer(), itemId) {}

    @PublishedApi
    internal suspend fun <T> call(
        method: HttpMethod,
        path: String,
        body: String?,
        serializer: KSerializer<T>,
        itemId: String?,
        block: HttpRequestBuilder.() -> Unit,
    ): ApiResult<T> {
        try {
            var response = execute(method, path, body, forceRefresh = false, block)
            if (response.status == HttpStatusCode.Unauthorized && errorCode(response) == "unauthorized") {
                response = execute(method, path, body, forceRefresh = true, block)
            }
            if (response.status.value in 200..299) {
                @Suppress("UNCHECKED_CAST")
                if (serializer.descriptor.serialName == "kotlin.Unit") return ApiResult.Ok(Unit as T)
                return ApiResult.Ok(QualitySpendJson.decodeFromString(serializer, response.bodyAsText()))
            }
            val err = parseError(response, itemId)
            if (err == AppError.Unauthorized || err == AppError.DeviceSignedOut || err == AppError.AccountDeleted || err == AppError.NotInvited) onSignedOut(err)
            return ApiResult.Err(err)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpRequestTimeoutException) {
            return ApiResult.Err(AppError.Offline)
        } catch (e: kotlinx.io.IOException) {
            return ApiResult.Err(AppError.Offline)
        } catch (e: kotlinx.serialization.SerializationException) {
            return ApiResult.Err(AppError.Server("bad_response", "The server sent something unexpected."))
        } catch (e: Exception) {
            // Platform network errors that aren't kotlinx.io.IOException (e.g. UnresolvedAddressException).
            return ApiResult.Err(AppError.Offline)
        }
    }

    private suspend fun execute(
        method: HttpMethod,
        path: String,
        body: String?,
        forceRefresh: Boolean,
        block: HttpRequestBuilder.() -> Unit,
    ): HttpResponse {
        val token = auth.token(forceRefresh)
        return client.request(config.baseUrl.trimEnd('/') + path) {
            this.method = method
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            if (body != null) setBody(TextContent(body, ContentType.Application.Json))
            block()
        }
    }

    private suspend fun errorCode(response: HttpResponse): String? = runCatching {
        QualitySpendJson.decodeFromString(ErrorResponse.serializer(), response.bodyAsText()).code
    }.getOrNull()

    private suspend fun parseError(response: HttpResponse, itemId: String?): AppError {
        val parsed = runCatching { QualitySpendJson.decodeFromString(ErrorResponse.serializer(), response.bodyAsText()) }.getOrNull()
        return AppError.fromCode(response.status.value, parsed?.code, parsed?.message, itemId, parsed?.field)
    }

    fun close() = client.close()
}
