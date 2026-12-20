package com.qualityspend.routes

import com.qualityspend.shared.api.BillSuggestionsRequest
import com.qualityspend.shared.api.BillTypeUpdate
import com.qualityspend.shared.api.CreateBillTypeRequest
import com.qualityspend.shared.api.RemoveBillTypeRequest
import com.qualityspend.shared.api.RestoreBillTypeRequest
import com.qualityspend.Services
import com.qualityspend.auth.authProviders
import com.qualityspend.auth.ctx
import com.qualityspend.auth.userContextPlugin
import com.qualityspend.badRequest
import com.qualityspend.service.ENTRIES_PAGE
import com.qualityspend.service.TransactionFilter
import com.qualityspend.service.TransactionSort
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.AddEntryRequest
import com.qualityspend.shared.api.BulkTransactionUpdate
import com.qualityspend.shared.api.CreateGoalRequest
import com.qualityspend.shared.api.GoalPreviewRequest
import com.qualityspend.shared.api.RetirementPreviewRequest
import com.qualityspend.shared.api.CreateRetirementPersonRequest
import com.qualityspend.shared.api.UpdateRetirementPersonRequest
import com.qualityspend.shared.api.UpdateRetirementSettingsRequest
import com.qualityspend.shared.api.PayFromGoalRequest
import com.qualityspend.shared.api.UpdateGoalRequest
import com.qualityspend.shared.api.RestoreTransactionsRequest
import com.qualityspend.shared.api.CreateCategoryRequest
import com.qualityspend.shared.api.CreateLabelRequest
import com.qualityspend.shared.api.CreateInviteRequest
import com.qualityspend.shared.api.JoinFamilyRequest
import com.qualityspend.shared.api.ExchangeRequest
import com.qualityspend.shared.api.LinkTokenRequest
import com.qualityspend.shared.api.MeResponse
import com.qualityspend.shared.api.MergeCategoryRequest
import com.qualityspend.shared.api.ReorderRequest
import com.qualityspend.shared.api.DevResetRequest
import com.qualityspend.shared.api.RuleRequest
import com.qualityspend.shared.api.RuleWithResult
import com.qualityspend.shared.api.SetBudgetRequest
import com.qualityspend.shared.api.SignOutOthersRequest
import com.qualityspend.shared.api.NotificationSettingsUpdate
import com.qualityspend.shared.api.PushTokenRequest
import com.qualityspend.shared.model.NotificationSettingsRules
import com.qualityspend.shared.api.SignOutOthersResponse
import com.qualityspend.shared.api.SplitsRequest
import com.qualityspend.shared.api.TransactionUpdate
import com.qualityspend.shared.api.UpdateCategoryRequest
import com.qualityspend.toUuidOr400
import com.qualityspend.ApiException
import com.qualityspend.ClientPlatform
import com.qualityspend.apiJson
import kotlinx.serialization.SerializationException
import io.ktor.server.request.receiveText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.header
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import com.qualityspend.service.YEARS
import java.time.YearMonth
import java.time.format.DateTimeParseException
import java.util.UUID

/** Every app-facing endpoint: signed in, and tied to a known (not signed-out) device. */
fun Route.apiRoutes(s: Services) {
    authenticate(*authProviders(s.devAuthEnabled)) {
        install(userContextPlugin(s.users))
        route("/v1") {
            accountRoutes(s)
            familyRoutes(s)
            connectionRoutes(s)
            transactionRoutes(s)
            categoryRoutes(s)
            labelRoutes(s)
            ruleRoutes(s)
            budgetRoutes(s)
            goalRoutes(s)
            retirementRoutes(s)
            upcomingRoutes(s)
            notificationRoutes(s)
            // LOCAL ONLY: dev sign-in is never on unless APP_ENV=local, so elsewhere this is a 404.
            if (s.devAuthEnabled) {
                post("/dev/reset") { call.respond(s.dev.resetAndResync(call.ctx.userId, call.receive<DevResetRequest>())) }
                // One sample of each notification type to the caller's devices, through the configured sender.
                post("/dev/notifications/test") {
                    val req = call.receiveText().takeIf { it.isNotBlank() }
                        ?.let { apiJson.decodeFromString(com.qualityspend.shared.api.DevNotificationTestRequest.serializer(), it) }
                    val type = req?.type?.let { com.qualityspend.shared.model.PushType.parse(it) ?: throw badRequest("Unknown notification type", field = "type") }
                    val push = s.push ?: throw ApiException(HttpStatusCode.Conflict, "push_off", "Push notifications are off (PUSH_SENDER=off)")
                    call.respond(com.qualityspend.shared.api.DevNotificationTestResult(push.sendSamples(call.ctx.personId, type)))
                }
            }
            get("/overview") {
                // The client says which month: "this month" depends on its time zone, not the server's.
                val month = call.request.queryParameters["month"]?.let(::parseMonth) ?: YearMonth.now(call.ctx.zone)
                call.respond(s.overview.month(call.ctx.userId, month, call.ctx.zone))
            }
        }
    }
}

private fun Route.accountRoutes(s: Services) {
    // Everything here is the signed-in person's own (personId), not the family's data owner's.
    get("/me") {
        val c = call.ctx
        call.respond(
            MeResponse(c.personId.toString(), c.auth.email, c.auth.name, c.deviceId.toString(), c.role.wire, s.family.ownerName(c), s.users.seenGuides(c.personId)),
        )
    }
    put("/me/guides/{guide}") {
        s.users.markGuideSeen(call.ctx.personId, call.parameters["guide"]!!)
        call.respond(HttpStatusCode.NoContent)
    }
    // Delete account: ends bank connections at Plaid and deletes everything this person owns. A member deletes only
    // themselves; an owner with members deletes the family's data (members get a fresh account).
    delete("/me") {
        s.accountDeletion.delete(call.ctx.personId, call.ctx.auth)
        call.respond(HttpStatusCode.NoContent)
    }
    get("/devices") { call.respond(s.users.listDevices(call.ctx.personId, call.ctx.deviceId)) }
    delete("/devices/{id}") {
        s.users.revokeDevice(call.ctx.personId, call.idParam())
        call.respond(HttpStatusCode.NoContent)
    }
    // No body, an empty body, {} or {"platform":null}: every other device. A known platform: only those.
    // Malformed JSON is a 400 (never "all"); an unknown or blank platform is a 400 on `platform`.
    post("/devices/sign-out-others") {
        val req = call.receiveText().takeIf { it.isNotBlank() }?.let { text ->
            try {
                apiJson.decodeFromString(SignOutOthersRequest.serializer(), text)
            } catch (e: SerializationException) {
                throw badRequest("The request body isn't valid JSON for this request")
            }
        }
        val platform = req?.platform?.let { raw ->
            ClientPlatform.parse(raw)?.takeIf { it != ClientPlatform.Other }
                ?: throw badRequest("platform must be ios, android or web", field = "platform")
        }
        val n = s.users.revokeOtherDevices(call.ctx.personId, call.ctx.deviceId, platform)
        call.respond(SignOutOthersResponse(n))
    }
    // Push tokens: always the caller's current device (no id in the path, so nobody else's can be named).
    post("/devices/push-token") {
        call.limitPushTokens(s)
        val token = call.receive<PushTokenRequest>().token
        if (token.isBlank() || token.length > NotificationSettingsRules.PUSH_TOKEN_MAX_LENGTH) {
            throw badRequest("token must be 1 to ${NotificationSettingsRules.PUSH_TOKEN_MAX_LENGTH} characters", field = "token")
        }
        val first = s.users.registerPushToken(call.ctx.personId, call.ctx.deviceId, token)
        // After commit. N1b: the first device's baselines (E1, E2, E3), so registering never replays history.
        if (first) {
            runCatching { s.notificationHooks.firstDeviceRegistered(call.ctx.personId) }
                .onFailure { call.application.environment.log.error("First-device notification hook failed", it) }
        }
        call.respond(HttpStatusCode.NoContent)
    }
    delete("/devices/push-token") {
        call.limitPushTokens(s)
        s.users.clearPushToken(call.ctx.deviceId)
        call.respond(HttpStatusCode.NoContent)
    }
}

// Notification settings: the caller's own (personId); ids are checked against the data owner (userId).
private fun Route.notificationRoutes(s: Services) {
    get("/notifications/settings") { call.respond(s.notifications.get(call.ctx)) }
    patch("/notifications/settings") { call.respond(s.notifications.update(call.ctx, call.receive<NotificationSettingsUpdate>())) }
    put("/notifications/off-categories/{categoryId}") {
        s.notifications.setCategoryOff(call.ctx, call.categoryIdParam(), off = true)
        call.respond(HttpStatusCode.NoContent)
    }
    delete("/notifications/off-categories/{categoryId}") {
        s.notifications.setCategoryOff(call.ctx, call.categoryIdParam(), off = false)
        call.respond(HttpStatusCode.NoContent)
    }
    put("/notifications/muted-series/{seriesId}") {
        s.notifications.setSeriesMuted(call.ctx, call.parameters["seriesId"]!!, muted = true)
        call.respond(HttpStatusCode.NoContent)
    }
    delete("/notifications/muted-series/{seriesId}") {
        s.notifications.setSeriesMuted(call.ctx, call.parameters["seriesId"]!!, muted = false)
        call.respond(HttpStatusCode.NoContent)
    }
    put("/notifications/mutes/{categoryId}/{month}") {
        s.notifications.setCategoryMuted(call.ctx, call.categoryIdParam(), parseMonth(call.parameters["month"]!!), muted = true)
        call.respond(HttpStatusCode.NoContent)
    }
    delete("/notifications/mutes/{categoryId}/{month}") {
        s.notifications.setCategoryMuted(call.ctx, call.categoryIdParam(), parseMonth(call.parameters["month"]!!), muted = false)
        call.respond(HttpStatusCode.NoContent)
    }
}

private fun ApplicationCall.categoryIdParam(): UUID = parameters["categoryId"]!!.toUuidOr400("categoryId")

/** Push-token calls' per-person rate ([Services.pushTokenLimiter]): 429 `rate_limited` with Retry-After past it. */
private fun ApplicationCall.limitPushTokens(s: Services) {
    if (!s.pushTokenLimiter.tryAcquire(ctx.personId)) {
        response.header(HttpHeaders.RetryAfter, "1")
        throw ApiException(HttpStatusCode.TooManyRequests, "rate_limited", "Too many tries. Wait a moment and try again.")
    }
}

private fun Route.familyRoutes(s: Services) {
    get("/family") { call.respond(s.family.get(call.ctx)) }
    post("/family/invites") {
        call.ctx.requireOwner()
        call.respond(HttpStatusCode.Created, s.family.invite(call.ctx, call.receive<CreateInviteRequest>().email))
    }
    delete("/family/invites/{id}") {
        call.ctx.requireOwner()
        s.family.cancelInvite(call.ctx, call.idParam())
        call.respond(HttpStatusCode.NoContent)
    }
    delete("/family/members/{personId}") {
        call.ctx.requireOwner()
        s.family.removeMember(call.ctx, call.parameters["personId"]!!.toUuidOr400("personId"))
        call.respond(HttpStatusCode.NoContent)
    }
    post("/family/join") {
        if (!s.joinLimiter.tryAcquire(call.ctx.personId)) {
            call.response.header(HttpHeaders.RetryAfter, "1")
            throw ApiException(HttpStatusCode.TooManyRequests, "rate_limited", "Too many tries. Wait a moment and try again.")
        }
        call.respond(s.family.join(call.ctx, call.receive<JoinFamilyRequest>().code))
    }
    post("/family/leave") {
        s.family.leave(call.ctx)
        call.respond(HttpStatusCode.NoContent)
    }
}

// Owner-only (403 owner_only for members): linking, fixing and removing banks, and account flags.
private fun Route.connectionRoutes(s: Services) {
    get("/connections") { call.respond(s.connections.list(call.ctx.userId)) }
    post("/plaid/link-token") {
        call.ctx.requireOwner()
        // Origin only picks among the server's allow-listed redirect URIs (web); it's never used as one.
        call.respond(s.connections.createLinkToken(call.ctx.userId, call.receive<LinkTokenRequest>(), call.request.headers[HttpHeaders.Origin]))
    }
    post("/plaid/exchange") {
        call.ctx.requireOwner()
        call.respond(HttpStatusCode.Created, s.connections.exchange(call.ctx.userId, call.receive<ExchangeRequest>()))
    }
    patch("/accounts/{id}") {
        call.ctx.requireOwner()
        call.respond(s.connections.updateAccount(call.ctx.userId, call.idParam(), call.receive<AccountUpdate>()))
    }
    post("/connections/{id}/sync") { call.respond(s.connections.syncNow(call.ctx.userId, call.idParam())) }
    post("/connections/{id}/reauth-complete") {
        call.ctx.requireOwner()
        call.respond(s.connections.reauthComplete(call.ctx.userId, call.idParam()))
    }
    delete("/connections/{id}") {
        call.ctx.requireOwner()
        s.connections.remove(call.ctx.userId, call.idParam())
        call.respond(HttpStatusCode.NoContent)
    }
}

private fun Route.transactionRoutes(s: Services) {
    get("/transactions") { call.respond(s.transactions.list(call.ctx.userId, call.transactionFilter())) }
    // Same filters as the list; totals over every match, not one page.
    get("/transactions/summary") { call.respond(s.transactions.summary(call.ctx.userId, call.transactionFilter())) }
    get("/transactions/{id}") { call.respond(s.transactions.get(call.ctx.userId, call.idParam())) }
    patch("/transactions/{id}") {
        call.respond(s.transactions.update(call.ctx.userId, call.idParam(), call.receive<TransactionUpdate>(), actor = call.ctx.personId))
    }
    post("/transactions/bulk") { call.respond(s.transactions.bulkUpdate(call.ctx.userId, call.receive<BulkTransactionUpdate>(), actor = call.ctx.personId)) }
    // Undo for bulk: ownership is checked per row; others' or hidden rows are skipped and counted.
    post("/transactions/restore") { call.respond(s.transactions.restore(call.ctx.userId, call.receive<RestoreTransactionsRequest>(), actor = call.ctx.personId)) }
    // Paid from savings: the purchase is left out of budgets; DELETE undoes it.
    post("/transactions/{id}/paid-from-goal") {
        val goalId = call.receive<PayFromGoalRequest>().goalId.toUuidOr400("goalId")
        call.respond(s.savings.payFromGoal(call.ctx.userId, call.idParam(), goalId, call.ctx.zone))
    }
    delete("/transactions/{id}/paid-from-goal") {
        call.respond(s.savings.unpayFromGoal(call.ctx.userId, call.idParam(), call.ctx.zone))
    }
    put("/transactions/{id}/splits") {
        call.respond(s.transactions.setSplits(call.ctx.userId, call.idParam(), call.receive<SplitsRequest>().splits, actor = call.ctx.personId))
    }
}

private fun ApplicationCall.transactionFilter(): TransactionFilter {
    val q = request.queryParameters
    return TransactionFilter(
        month = q["month"]?.let(::parseMonth),
        from = q["from"]?.let { parseDate(it, "from") },
        to = q["to"]?.let { parseDate(it, "to") },
        categories = q.getAll("category").orEmpty(),
        accountId = q["accountId"]?.toUuidOr400("accountId"),
        labelId = q["labelId"]?.toUuidOr400("labelId"),
        needsReview = q["needsReview"]?.toBooleanStrictOrNull(),
        pending = q["pending"]?.toBooleanStrictOrNull(),
        excluded = q["excluded"]?.let { it.toBooleanStrictOrNull() ?: throw badRequest("excluded must be true or false", field = "excluded") },
        categorySources = q.getAll("categorySource").orEmpty(),
        search = q["search"],
        overviewOnly = q["overview"]?.toBooleanStrictOrNull() ?: false,
        spendingOnly = q["spending"]?.let { it.toBooleanStrictOrNull() ?: throw badRequest("spending must be true or false", field = "spending") } ?: false,
        sort = q["sort"]?.let(TransactionSort::parse) ?: TransactionSort.Date,
        descending = q["order"]?.let {
            when (it) {
                "asc" -> false
                "desc" -> true
                else -> throw badRequest("order must be asc or desc", field = "order")
            }
        },
        limit = q["limit"]?.toIntOrNull() ?: 50,
        cursor = q["cursor"],
    )
}

private fun Route.categoryRoutes(s: Services) {
    get("/categories") {
        val includeArchived = call.request.queryParameters["includeArchived"]?.toBooleanStrictOrNull() ?: false
        call.respond(s.categories.list(call.ctx.userId, includeArchived))
    }
    post("/categories") {
        call.respond(HttpStatusCode.Created, s.categories.create(call.ctx.userId, call.receive<CreateCategoryRequest>()))
    }
    patch("/categories/{id}") {
        call.respond(s.categories.update(call.ctx.userId, call.idParam(), call.receive<UpdateCategoryRequest>()))
    }
    post("/categories/reorder") {
        s.categories.reorder(call.ctx.userId, call.receive<ReorderRequest>().ids)
        call.respond(HttpStatusCode.NoContent)
    }
    post("/categories/{id}/merge") {
        val into = call.receive<MergeCategoryRequest>().intoCategoryId.toUuidOr400("intoCategoryId")
        s.categories.merge(call.ctx.userId, call.idParam(), into)
        call.respond(HttpStatusCode.NoContent)
    }
}

private fun Route.labelRoutes(s: Services) {
    get("/labels") { call.respond(s.labels.list(call.ctx.userId)) }
    post("/labels") { call.respond(HttpStatusCode.Created, s.labels.create(call.ctx.userId, call.receive<CreateLabelRequest>().name)) }
    delete("/labels/{id}") {
        s.labels.delete(call.ctx.userId, call.idParam())
        call.respond(HttpStatusCode.NoContent)
    }
}

private fun Route.ruleRoutes(s: Services) {
    get("/rules") { call.respond(s.rules.list(call.ctx.userId)) }
    post("/rules") {
        val (rule, applied) = s.rules.create(call.ctx.userId, call.receive<RuleRequest>(), actor = call.ctx.personId)
        call.respond(HttpStatusCode.Created, RuleWithResult(rule, applied))
    }
    put("/rules/{id}") {
        val (rule, applied) = s.rules.update(call.ctx.userId, call.idParam(), call.receive<RuleRequest>(), actor = call.ctx.personId)
        call.respond(RuleWithResult(rule, applied))
    }
    delete("/rules/{id}") {
        s.rules.delete(call.ctx.userId, call.idParam())
        call.respond(HttpStatusCode.NoContent)
    }
    post("/rules/reorder") {
        s.rules.reorder(call.ctx.userId, call.receive<ReorderRequest>().ids)
        call.respond(HttpStatusCode.NoContent)
    }
    post("/rules/apply") { call.respond(s.rules.applyAll(call.ctx.userId, actor = call.ctx.personId)) }
    post("/rules/{id}/apply") { call.respond(s.rules.applyToPast(call.ctx.userId, call.idParam(), actor = call.ctx.personId)) }
}

private fun Route.budgetRoutes(s: Services) {
    get("/bills/{month}") { call.respond(s.bills.month(call.ctx.userId, call.monthParam(), call.billsToday(s))) }
    post("/bills/{month}/types") {
        val (created, added) = s.bills.create(call.ctx.userId, call.monthParam(), call.receive<CreateBillTypeRequest>(), call.billsToday(s))
        call.respond(if (added) HttpStatusCode.Created else HttpStatusCode.OK, created)
    }
    get("/bill-types/{id}/history") {
        val month = parseMonth(call.request.queryParameters["month"] ?: throw badRequest("month is required", field = "month"))
        call.respond(s.bills.history(call.ctx.userId, call.idParam(), month))
    }
    get("/bill-types/{id}/chart") {
        val month = parseMonth(call.request.queryParameters["month"] ?: throw badRequest("month is required", field = "month"))
        call.respond(s.bills.chart(call.ctx.userId, call.idParam(), month))
    }
    patch("/bill-types/{id}") {
        call.respond(s.bills.update(call.ctx.userId, call.idParam(), call.receive<BillTypeUpdate>(), call.billsToday(s)))
    }
    post("/bill-types/{id}/remove") {
        call.respond(s.bills.remove(call.ctx.userId, call.idParam(), call.receive<RemoveBillTypeRequest>().month, call.billsToday(s)))
    }
    post("/bill-types/{id}/restore") {
        val req = call.receive<RestoreBillTypeRequest>()
        call.respond(s.bills.restore(call.ctx.userId, call.idParam(), req.month, req.previous, call.billsToday(s)))
    }
    post("/bill-suggestions/dismiss") {
        s.bills.dismissSuggestions(call.ctx.userId, call.receive<BillSuggestionsRequest>())
        call.respond(HttpStatusCode.NoContent)
    }
    post("/bill-suggestions/restore") {
        s.bills.restoreSuggestions(call.ctx.userId, call.receive<BillSuggestionsRequest>())
        call.respond(HttpStatusCode.NoContent)
    }
    put("/bills/{month}/types/{id}") {
        val cents = call.receive<com.qualityspend.shared.api.BillAmountUpdate>().amountCents
        call.respond(s.bills.setAmount(call.ctx.userId, call.monthParam(), call.idParam(), cents, call.billsToday(s)))
    }
    delete("/bills/{month}/types/{id}") {
        call.respond(s.bills.removeAmount(call.ctx.userId, call.monthParam(), call.idParam(), call.billsToday(s)))
    }
    put("/bills/{month}/balance") {
        val cents = call.receive<com.qualityspend.shared.api.BillBalanceUpdate>().balanceBeforeCents
        call.respond(s.bills.setBalanceBefore(call.ctx.userId, call.monthParam(), cents, call.billsToday(s)))
    }
    get("/budgets/{month}") { call.respond(s.budgets.month(call.ctx.userId, parseMonth(call.parameters["month"]!!), call.ctx.zone)) }
    get("/budgets/{month}/{categoryId}/days") {
        val categoryId = call.parameters["categoryId"]!!.toUuidOr400("categoryId")
        call.respond(s.budgets.spendingDays(call.ctx.userId, parseMonth(call.parameters["month"]!!), call.ctx.zone, categoryId))
    }
    get("/spending/years/{year}") { call.respond(s.budgets.spendingYear(call.ctx.userId, parseYear(call.parameters["year"]!!), call.ctx.zone)) }
    put("/budgets/{month}/{categoryId}") {
        val month = parseMonth(call.parameters["month"]!!)
        val categoryId = call.parameters["categoryId"]!!.toUuidOr400("categoryId")
        s.budgets.setMonthBudget(call.ctx.userId, categoryId, month, call.receive<SetBudgetRequest>().amountCents)
        call.respond(s.budgets.month(call.ctx.userId, month, call.ctx.zone))
    }
    delete("/budgets/{month}/{categoryId}") {
        val month = parseMonth(call.parameters["month"]!!)
        s.budgets.clearMonthBudget(call.ctx.userId, call.parameters["categoryId"]!!.toUuidOr400("categoryId"), month)
        call.respond(s.budgets.month(call.ctx.userId, month, call.ctx.zone))
    }
}

private fun Route.goalRoutes(s: Services) {
    get("/goals") { call.respond(s.savings.list(call.ctx.userId, call.ctx.zone)) }
    get("/goals/paycheck-candidates") {
        val accountId = call.request.queryParameters["accountId"].orEmpty().toUuidOr400("accountId")
        call.respond(s.savings.paycheckCandidates(call.ctx.userId, accountId, call.ctx.zone))
    }
    post("/goals") { call.respond(HttpStatusCode.Created, s.savings.create(call.ctx.userId, call.ctx.zone, call.receive<CreateGoalRequest>())) }
    post("/goals/preview") {
        call.limitPreviews(s)
        call.respond(s.savings.preview(call.ctx.userId, call.ctx.zone, call.receive<GoalPreviewRequest>()))
    }
    patch("/goals/{id}") { call.respond(s.savings.update(call.ctx.userId, call.idParam(), call.ctx.zone, call.receive<UpdateGoalRequest>())) }
    delete("/goals/{id}") {
        s.savings.delete(call.ctx.userId, call.idParam())
        call.respond(HttpStatusCode.NoContent)
    }
    get("/goals/{id}/entries") {
        val q = call.request.queryParameters
        call.respond(s.savings.entries(call.ctx.userId, call.idParam(), q["limit"]?.toIntOrNull() ?: ENTRIES_PAGE, q["cursor"]))
    }
    post("/goals/{id}/entries") {
        call.respond(HttpStatusCode.Created, s.savings.addEntry(call.ctx.userId, call.idParam(), call.ctx.zone, call.receive<AddEntryRequest>()))
    }
    delete("/goals/{id}/entries/{entryId}") {
        val entryId = call.parameters["entryId"]!!.toUuidOr400("entryId")
        call.respond(s.savings.removeEntry(call.ctx.userId, call.idParam(), entryId, call.ctx.zone))
    }
    post("/goals/{id}/entries/{entryId}/restore") {
        val entryId = call.parameters["entryId"]!!.toUuidOr400("entryId")
        call.respond(s.savings.restoreEntry(call.ctx.userId, call.idParam(), entryId, call.ctx.zone))
    }
}

private fun Route.retirementRoutes(s: Services) {
    get("/retirement") { call.respond(s.retirement.get(call.ctx.userId, call.ctx.zone)) }
    patch("/retirement/settings") { call.respond(s.retirement.updateSettings(call.ctx.userId, call.receive<UpdateRetirementSettingsRequest>())) }
    post("/retirement/people") {
        call.respond(HttpStatusCode.Created, s.retirement.create(call.ctx.userId, call.ctx.zone, call.receive<CreateRetirementPersonRequest>()))
    }
    patch("/retirement/people/{id}") {
        call.respond(s.retirement.update(call.ctx.userId, call.idParam(), call.ctx.zone, call.receive<UpdateRetirementPersonRequest>()))
    }
    post("/retirement/preview") {
        call.limitPreviews(s)
        call.respond(s.retirement.preview(call.ctx.userId, call.ctx.zone, call.receive<RetirementPreviewRequest>()))
    }
    delete("/retirement/people/{id}") {
        s.retirement.delete(call.ctx.userId, call.idParam())
        call.respond(HttpStatusCode.NoContent)
    }
    // Linking a person's balance to Plaid accounts (design/retirement-balances): owner-only, idempotent, the whole plan back.
    put("/retirement/people/{id}/accounts/{accountId}") {
        call.ctx.requireOwner()
        call.respond(s.retirement.link(call.ctx.userId, call.ctx.zone, call.idParam(), call.accountIdParam()))
    }
    delete("/retirement/people/{id}/accounts/{accountId}") {
        call.ctx.requireOwner()
        call.respond(s.retirement.unlink(call.ctx.userId, call.ctx.zone, call.idParam(), call.accountIdParam()))
    }
}

private fun ApplicationCall.accountIdParam(): UUID = parameters["accountId"]!!.toUuidOr400("accountId")

// Upcoming: the data owner's recurring series. Both roles read, hide and bring back (labels and review are shared).
// `today` is the client's date; one more than 2 days from the server's UTC date (or malformed) falls back to the server's.
private fun Route.upcomingRoutes(s: Services) {
    get("/upcoming") {
        call.respond(s.upcoming.list(call.ctx.userId, s.upcoming.today(call.request.queryParameters["today"])))
    }
    get("/upcoming/{id}/charges") {
        val today = s.upcoming.today(call.request.queryParameters["today"])
        call.respond(s.upcoming.charges(call.ctx.userId, call.parameters["id"]!!, today))
    }
    post("/upcoming/{id}/dismiss") { call.respond(s.upcoming.dismiss(call.ctx.userId, call.ctx.personId, call.parameters["id"]!!)) }
    post("/upcoming/{id}/restore") { call.respond(s.upcoming.restore(call.ctx.userId, call.parameters["id"]!!)) }
}

/** The previews' per-user rate ([Services.previewLimiter]): 429 `rate_limited` with Retry-After past it. */
private fun ApplicationCall.limitPreviews(s: Services) {
    if (!s.previewLimiter.tryAcquire(ctx.personId)) {
        response.header(HttpHeaders.RetryAfter, "1")
        throw ApiException(HttpStatusCode.TooManyRequests, "rate_limited", "Too many previews at once. Try again in a moment.")
    }
}

private fun ApplicationCall.monthParam(): YearMonth = parseMonth(parameters["month"]!!)

/** Bills' "today": the client's `today` when it's plausible, else the date in Chicago ([com.qualityspend.service.BillsService.today]). */
private fun ApplicationCall.billsToday(s: Services): java.time.LocalDate = s.bills.today(request.queryParameters["today"])

private fun ApplicationCall.idParam(): UUID = parameters["id"]!!.toUuidOr400()

private fun parseDate(s: String, name: String): java.time.LocalDate =
    try {
        java.time.LocalDate.parse(s)
    } catch (e: DateTimeParseException) {
        throw badRequest("$name must look like 2026-11-30", field = name)
    }

private fun parseYear(s: String): Int =
    s.takeIf { it.length == 4 }?.toIntOrNull()?.takeIf { it in YEARS } ?: throw badRequest("year must look like 2026", field = "year")

private fun parseMonth(s: String): YearMonth =
    try {
        YearMonth.parse(s)
    } catch (e: DateTimeParseException) {
        throw badRequest("month must look like 2026-11", field = "month")
    }
