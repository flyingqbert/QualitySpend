package com.qualityspend.shared.web

import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.BudgetLineDto
import com.qualityspend.shared.api.BudgetMonthDto
import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.DeviceDto
import com.qualityspend.shared.api.LabelDto
import com.qualityspend.shared.api.PaidFromGoalDto
import com.qualityspend.shared.api.RuleDto
import com.qualityspend.shared.api.SplitDto
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionSummaryDto
import com.qualityspend.shared.api.MeResponse
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.DateFilter
import com.qualityspend.shared.display.BulkDisplay
import com.qualityspend.shared.display.ReviewDisplay
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.accessibilityText
import com.qualityspend.shared.display.amountText
import com.qualityspend.shared.display.groupByDay
import com.qualityspend.shared.display.overBudgetNote
import com.qualityspend.shared.display.text
import com.qualityspend.shared.display.deviceSubtitle
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.BudgetLine
import com.qualityspend.shared.model.BudgetMonth
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.model.CategorySource
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.Device
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.PaidFromGoal
import com.qualityspend.shared.model.Rule
import com.qualityspend.shared.model.RuleField
import com.qualityspend.shared.model.RuleOp
import com.qualityspend.shared.model.Transaction
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import java.io.File
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The web client's golden files (web/PLAN.md §8): what `:shared` says for a set of inputs, so the TypeScript ports in
 * `web/src/display/` and `web/src/api/errors.ts` can be tested word for word against it, plus `FakeQualitySpendData`
 * as wire JSON for the web's mocked API.
 *
 * Regenerate: `./gradlew :shared:exportWebGolden` (or `pnpm golden` in web/). `WebGoldenTest` fails `:shared:jvmTest`
 * when the checked-in files differ from what this produces, so Android and web can't drift silently.
 */
object WebGolden {
    private val data = FakeQualitySpendData()

    /** Relative path (under the repo root) → file content. */
    fun files(): Map<String, String> = linkedMapOf(
        "web/test/golden/display.json" to pretty(display()),
        "web/test/golden/errors.json" to pretty(errors()),
        "web/test/fixtures/me.json" to pretty(QualitySpendJson.encodeToJsonElement(webMe())),
        "web/test/fixtures/devices.json" to pretty(QualitySpendJson.encodeToJsonElement(webDevices())),
        "web/test/golden/transactions.json" to pretty(transactionDisplay()),
        "web/test/golden/review.json" to pretty(reviewDisplay()),
        "web/test/golden/bulk.json" to pretty(bulkDisplay()),
        "web/test/fixtures/transactions.json" to pretty(QualitySpendJson.encodeToJsonElement(TransactionPage(data.transactions.map { it.toWire() }, null))),
        "web/test/fixtures/transactions-summary.json" to pretty(QualitySpendJson.encodeToJsonElement(summaryOf(data.transactions))),
        "web/test/fixtures/categories.json" to pretty(QualitySpendJson.encodeToJsonElement(data.categories.map { it.toWire() })),
        "web/test/fixtures/labels.json" to pretty(QualitySpendJson.encodeToJsonElement(data.labels.map { LabelDto(it.id, it.name) })),
        "web/test/fixtures/connections.json" to pretty(QualitySpendJson.encodeToJsonElement(data.connections.map { it.toWire() })),
        "web/test/fixtures/rules.json" to pretty(QualitySpendJson.encodeToJsonElement(data.rules.map { it.toWire() })),
        "web/test/fixtures/budget-2026-11.json" to pretty(QualitySpendJson.encodeToJsonElement(data.budget.toWire())),
    )

    // ---------- Wire forms of the fake data (what the server would send) ----------

    private fun Transaction.toWire() = TransactionDto(
        id, accountId, date.toString(), merchant, amount.cents, pending, categoryId, categorySource.wire, plaidCategory,
        excluded, needsReview, note, labelIds, splits.map { SplitDto(it.categoryId, it.amount.cents) },
        paidFromGoal?.let { PaidFromGoalDto(it.goalId, it.goalName, it.entryId, it.amount.cents) },
        ruleId = filingRule()?.id,
    )

    /** The rule that filed a `rule` row: the first (by position) Merchant rule for its category that matches it. */
    private fun Transaction.filingRule(): Rule? = if (categorySource != CategorySource.Rule) null else data.rules
        .sortedBy { it.position }
        .firstOrNull { r ->
            r.categoryId == categoryId && r.field == RuleField.Merchant &&
                if (r.op == RuleOp.Is) merchant.equals(r.value, ignoreCase = true) else merchant.contains(r.value, ignoreCase = true)
        }

    /** `GET /v1/transactions/summary`: every row counted; the total leaves out excluded rows (TransactionService.summary). */
    private fun summaryOf(ts: List<Transaction>) =
        TransactionSummaryDto(ts.size, ts.filterNot { it.excluded }.sumOf { it.amount.cents }, ts.count { it.excluded })

    private fun Category.toWire() = CategoryDto(id, name, position, monthlyBudget?.cents, rollover, archived)

    private fun Account.toWire() = AccountDto(
        id, name, mask, type, subtype, shown, balance?.cents, available?.cents, creditLimit?.cents, manualCreditLimit?.cents,
        inOverview, balanceUpdatedAt = null, setAsideCents = setAside.cents,
    )

    private fun Connection.toWire() = ConnectionDto(id, institutionName, status.wire, lastSyncedAt?.toString(), historyPending, accounts.map { it.toWire() })

    private fun Rule.toWire() = RuleDto(id, field.wire, op.wire, value, categoryId, labelIds, position, enabled)

    private fun BudgetLine.toWire() = BudgetLineDto(categoryId, categoryName, budget?.cents, carryIn.cents, spent.cents, remaining?.cents, rollover, colorSlot)

    private fun BudgetMonth.toWire() = BudgetMonthDto(month.toString(), lines.map { it.toWire() }, totalBudget.cents, totalSpent.cents, uncategorized.cents)

    // ---------- Fixtures: the shared fake data, seen from the web browser ("Chrome on Mac" is this device) ----------

    private fun webMe() = MeResponse(data.me.userId, data.me.email, data.me.displayName, FakeQualitySpendData.DEVICE_CHROME)

    private fun webDevices(): List<DeviceDto> = data.devices
        .map { it.copy(current = it.id == FakeQualitySpendData.DEVICE_CHROME) }
        .sortedWith(compareByDescending<Device> { it.current }.thenByDescending { it.lastActiveAt })
        .map { DeviceDto(it.id, it.displayName, it.platform, it.lastActiveAt.toString(), it.current) }

    // ---------- Display strings ----------

    private val moneyCents = listOf(
        0L, 1L, 5L, 99L, 100L, 2385L, 3499L, 280000L, 221936L, 100000000L, 123456789L, -1L, -1200L, -221936L, -280000L,
    )

    private val moneyTexts = listOf(
        "23.85", "$1,200", "12.5", "-4", "-$4", "$-4", "0", "0.5", ".5", "5.", "1,2,3", "$ 12", "  7.25  ", "1.234",
        "", " ", ".", "-", "abc", "12a", "+5", "--4", "1.2.3", "$", "99999999.99", "0.07",
    )

    private val months = listOf("2026-11", "2026-01", "2025-12", "2027-02")

    private val dates = listOf("2026-11-28", "2026-11-27", "2026-11-03", "2026-01-01", "2025-12-31", "2027-02-28")

    private val dateRanges = listOf(
        "2026-11-03" to "2026-11-18", "2025-12-20" to "2026-01-04", "2026-11-03" to "2026-11-03",
    )

    private fun display(): JsonObject = buildJsonObject {
        put("money", buildJsonArray {
            moneyCents.forEach { c ->
                val m = Money(c)
                add(buildJsonObject {
                    put("cents", c); put("format", m.format()); put("formatShort", m.formatShort()); put("plain", m.toPlainString())
                })
            }
        })
        put("moneyParse", buildJsonArray {
            moneyTexts.forEach { t ->
                add(buildJsonObject { put("text", t); put("cents", Money.parse(t)?.cents?.let(::JsonPrimitive) ?: JsonNull) })
            }
        })
        put("months", buildJsonArray {
            months.forEach { s ->
                val ym = YearMonth.parse(s)
                add(buildJsonObject { put("month", s); put("title", Formatters.monthTitle(ym)); put("short", Formatters.monthShort(ym)) })
            }
        })
        put("dates", buildJsonArray {
            dates.forEach { s ->
                val d = LocalDate.parse(s)
                add(buildJsonObject { put("date", s); put("shortDate", Formatters.shortDate(d)); put("weekdayDate", Formatters.weekdayDate(d)) })
            }
        })
        put("dateRanges", buildJsonArray {
            dateRanges.forEach { (from, to) ->
                add(buildJsonObject {
                    put("from", from); put("to", to); put("text", Formatters.dateRange(LocalDate.parse(from), LocalDate.parse(to)))
                })
            }
        })
        put("dayHeaders", buildJsonArray {
            val today = data.today
            (dates + "2026-11-26").forEach { s ->
                add(buildJsonObject { put("date", s); put("today", today.toString()); put("text", Formatters.dayHeader(LocalDate.parse(s), today)) })
            }
        })
        put("daysLeft", buildJsonArray {
            listOf(0, 1, 2, 30).forEach { n -> add(buildJsonObject { put("left", n); put("text", Formatters.daysLeftText(n)) }) }
        })
        put("ago", buildJsonArray {
            val now = data.now
            listOf(0.seconds, 59.seconds, 1.minutes, 2.minutes, 59.minutes, 60.minutes, 119.minutes, 2.hours, 23.hours, 24.hours, 47.hours, 48.hours, 5.days)
                .forEach { d ->
                    val then = now - d
                    add(buildJsonObject {
                        put("then", then.toString()); put("now", now.toString()); put("text", Formatters.ago(then, now))
                    })
                }
            // With the date of `then` known, older than two days reads as the date.
            val then = now - 5.days
            add(buildJsonObject {
                put("then", then.toString()); put("now", now.toString()); put("thenDate", "2026-11-23")
                put("text", Formatters.ago(then, now, thenDate = LocalDate.parse("2026-11-23")))
            })
        })
        put("deviceSubtitles", buildJsonArray {
            val now = data.now
            val cases = webDevices() + listOf(
                DeviceDto("d-web-old", "Firefox on Windows", "web", (now - 6.minutes).toString(), false),
                DeviceDto("d-ios-4", "iPad", "ios", (now - 4.minutes).toString(), false),
                DeviceDto("d-other", "Script", "cli", (now - 5.days).toString(), false),
            )
            cases.forEach { dto ->
                val device = Device(dto.id, dto.displayName, dto.platform, Instant.parse(dto.lastActiveAt), dto.current)
                add(buildJsonObject {
                    put("device", QualitySpendJson.encodeToJsonElement(dto)); put("now", now.toString())
                    put("text", deviceSubtitle(device, now))
                })
            }
        })
        put("counts", buildJsonArray {
            listOf(0, 1, 2).forEach { n -> add(buildJsonObject { put("n", n); put("one", "transaction"); put("text", Formatters.count(n, "transaction")) }) }
        })
    }

    // ---------- Transactions list + detail: the shared rules and words the web's port must match ----------

    private fun transactionDisplay(): JsonObject = buildJsonObject {
        val today = data.today
        put("today", today.toString())
        // A row from another year, so the year shows in its header.
        val lastYear = data.amazon.copy(id = "txn-old", date = LocalDate(2025, 12, 31))
        put("dayGroups", buildJsonArray {
            groupByDay(data.transactions + lastYear, today).forEach { g ->
                add(buildJsonObject {
                    put("date", g.date.toString()); put("header", g.header)
                    put("ids", buildJsonArray { g.items.forEach { add(JsonPrimitive(it.id)) } })
                })
            }
        })
        val excluded = data.costco.copy(id = "txn-payment", merchant = "BCU Visa payment", amount = Money(-125000), categoryId = null, categorySource = CategorySource.None, excluded = true)
        val manualUncategorized = data.amazon.copy(id = "txn-manual-none", categorySource = CategorySource.Manual, needsReview = false)
        put("rows", buildJsonArray {
            (data.transactions + excluded + manualUncategorized).forEach { t ->
                add(buildJsonObject {
                    put("transaction", QualitySpendJson.encodeToJsonElement(t.toWire()))
                    put("suggestedCategoryId", t.suggestedCategoryId)
                    put("uncategorized", t.isUncategorized)
                    put("split", t.isSplit)
                    put("canPayFromSavings", t.canPayFromSavings)
                    put("filedByChipotleRule", t.filedByMerchantRule(" chipotle "))
                })
            }
        })
        put("accountNames", buildJsonArray {
            val noMask = data.bcuVisa.copy(id = "acc-nomask", name = "Joint savings", mask = null)
            val emptyMask = data.bcuVisa.copy(id = "acc-emptymask", name = "Brokerage", mask = "")
            (data.connections.flatMap { it.accounts } + noMask + emptyMask).forEach { a ->
                add(buildJsonObject { put("account", QualitySpendJson.encodeToJsonElement(a.toWire())); put("displayName", a.displayName) })
            }
        })
        put("paidFrom", buildJsonArray {
            listOf(
                PaidFromGoal(FakeQualitySpendData.GOAL_COUCH, "Couch", "entry-1", Money(21263)),
                PaidFromGoal(FakeQualitySpendData.GOAL_TRIP, "Summer trip", "entry-2", Money(10000)),
            ).forEach { p ->
                add(buildJsonObject {
                    put("paidFromGoal", QualitySpendJson.encodeToJsonElement(PaidFromGoalDto(p.goalId, p.goalName, p.entryId, p.amount.cents)))
                    put("text", p.text); put("amountText", p.amountText); put("accessibilityText", p.accessibilityText)
                })
            }
        })
        put("overBudgetNotes", buildJsonArray {
            val lines = data.budget.lines + data.budget.lines.first().copy(categoryId = "cat-none", categoryName = "Gifts", budget = null, remaining = null)
            lines.forEach { l ->
                add(buildJsonObject { put("line", QualitySpendJson.encodeToJsonElement(l.toWire())); put("text", l.overBudgetNote()) })
            }
        })
        put("dateFilters", buildJsonArray {
            listOf(
                DateFilter.InMonth(data.month), DateFilter.InMonth(YearMonth(2025, 12)), DateFilter.InYear(2026),
                DateFilter.range(LocalDate(2026, 11, 18), LocalDate(2026, 11, 3)), DateFilter.range(LocalDate(2025, 12, 20), LocalDate(2026, 1, 4)),
            ).forEach { f ->
                add(buildJsonObject {
                    when (f) {
                        is DateFilter.InMonth -> put("month", f.month.toString())
                        is DateFilter.InYear -> put("year", f.year)
                        is DateFilter.Range -> { put("from", f.from.toString()); put("to", f.to.toString()) }
                    }
                    put("label", f.label)
                })
            }
        })
        put("recentMonths", buildJsonArray { DateFilter.recentMonths(today).forEach { add(JsonPrimitive(it.toString())) } })
        put("recentYears", buildJsonArray { DateFilter.recentYears(today).forEach { add(JsonPrimitive(it)) } })
    }

    // ---------- Review queue: header, position, "Next: …" line and the announcement after each item ----------

    private fun reviewDisplay(): JsonObject = buildJsonObject {
        // The fixture queue (needsReview, newest first), walked front to back as Mark reviewed would.
        val queue = data.transactions.filter { it.needsReview }
        val nameOf = { id: String? -> id?.let { cid -> data.categories.first { it.id == cid }.name } }
        put("caughtUpTitle", ReviewDisplay.CAUGHT_UP_TITLE)
        put("caughtUpBody", ReviewDisplay.CAUGHT_UP_BODY)
        put("lastOne", ReviewDisplay.LAST_ONE)
        put("queueIds", buildJsonArray { queue.forEach { add(JsonPrimitive(it.id)) } })
        put("queueCounts", buildJsonArray {
            listOf(0, 1, queue.size).forEach { n -> add(buildJsonObject { put("count", n); put("text", ReviewDisplay.queueCount(n)) }) }
        })
        put("steps", buildJsonArray {
            queue.forEachIndexed { i, t ->
                val next = queue.getOrNull(i + 1)
                val remainingAfter = queue.size - 1 - i
                add(buildJsonObject {
                    put("id", t.id)
                    put("merchant", t.merchant)
                    put("categoryName", nameOf(t.categoryId))
                    put("position", ReviewDisplay.position(i, queue.size))
                    put("nextMerchant", next?.merchant)
                    put("nextAmountCents", next?.amount?.cents?.let(::JsonPrimitive) ?: JsonNull)
                    put("remainingAfter", remainingAfter)
                    put("nextLine", ReviewDisplay.nextLine(next?.merchant, next?.amount, remainingAfter))
                    put("leftAfterNext", remainingAfter - 1)
                    put("announcement", ReviewDisplay.reviewedAnnouncement(t.merchant, nameOf(t.categoryId), next?.merchant, next?.amount, remainingAfter - 1))
                })
            }
        })
        put("suggestions", buildJsonArray {
            data.categories.forEach { c ->
                add(buildJsonObject { put("categoryName", c.name); put("suggestion", ReviewDisplay.suggestion(c.name)); put("confirm", ReviewDisplay.confirmLabel(c.name)) })
            }
        })
    }

    // ---------- Bulk bar: checkbox labels, the bar, "Select all N matching", the toast and Undo ----------

    private fun bulkDisplay(): JsonObject = buildJsonObject {
        val nameOf = { id: String? -> id?.let { cid -> data.categories.first { it.id == cid }.name } }
        put("max", BulkDisplay.MAX)
        put("words", buildJsonObject {
            put("setCategory", BulkDisplay.SET_CATEGORY); put("labels", BulkDisplay.LABELS); put("markReviewed", BulkDisplay.MARK_REVIEWED)
            put("more", BulkDisplay.MORE); put("clear", BulkDisplay.CLEAR); put("needsReview", BulkDisplay.NEEDS_REVIEW)
            put("exclude", BulkDisplay.EXCLUDE); put("include", BulkDisplay.INCLUDE); put("addLabel", BulkDisplay.ADD_LABEL)
            put("removeLabel", BulkDisplay.REMOVE_LABEL); put("toolbarLabel", BulkDisplay.TOOLBAR_LABEL)
            put("nothingChanged", BulkDisplay.NOTHING_CHANGED)
        })
        put("selectLabels", buildJsonArray {
            data.transactions.forEach { t ->
                add(buildJsonObject { put("id", t.id); put("text", BulkDisplay.selectLabel(t.merchant, t.amount)) })
            }
        })
        val counts = listOf(0, 1, 3, 12, 214, 999, 1000, 1001, 1214, 12345)
        put("counts", buildJsonArray {
            counts.forEach { n ->
                add(buildJsonObject {
                    put("n", n)
                    put("selectShown", BulkDisplay.selectShownLabel(n)); put("selected", BulkDisplay.selectedCount(n))
                    put("selectAllMatching", BulkDisplay.selectAllMatching(n)); put("allMatchingSelected", BulkDisplay.allMatchingSelected(n))
                    put("tooManyMatching", BulkDisplay.tooManyMatching(n))
                    put("filed", BulkDisplay.filed(n, nameOf(FakeQualitySpendData.CAT_GROCERIES)!!))
                    put("labelAdded", BulkDisplay.labelAdded(n, "Kids")); put("labelRemoved", BulkDisplay.labelRemoved(n, "Kids"))
                    put("markedReviewed", BulkDisplay.markedReviewed(n)); put("movedToNeedsReview", BulkDisplay.movedToNeedsReview(n))
                    put("excluded", BulkDisplay.excluded(n)); put("included", BulkDisplay.included(n))
                })
            }
        })
        put("amounts", buildJsonArray {
            listOf(emptyList(), listOf(8642L), listOf(8642L, 21263L, 4107L), listOf(8642L, 21263L, 4107L, 2385L), listOf(-125000L)).forEach { cs ->
                add(buildJsonObject {
                    put("cents", buildJsonArray { cs.forEach { add(JsonPrimitive(it)) } })
                    put("text", BulkDisplay.selectedAmounts(cs.map(::Money)))
                })
            }
        })
        put("undone", buildJsonArray {
            listOf(3 to 0, 2 to 1, 0 to 2, 1000 to 0, 998 to 2).forEach { (restored, skipped) ->
                add(buildJsonObject { put("restored", restored); put("skipped", skipped); put("text", BulkDisplay.undone(restored, skipped)) })
            }
        })
    }

    // ---------- AppError: the words for each server answer, for loads (readMessage) and saves (message) ----------

    private data class ErrorCase(val status: Int, val code: String?, val message: String?, val field: String? = null)

    private val errorCases = listOf(
        ErrorCase(401, "unauthorized", "Missing or invalid token"),
        ErrorCase(401, "device_signed_out", "This device was signed out"),
        ErrorCase(401, "account_deleted", "Account deleted"),
        ErrorCase(401, null, null),
        ErrorCase(409, "needs_reauth", "Item needs re-auth"),
        ErrorCase(409, "duplicate_name", "A category named Groceries already exists"),
        ErrorCase(409, "duplicate_name", null),
        ErrorCase(409, "duplicate_rule", null),
        ErrorCase(400, "split_mismatch", "Split lines must add up to $23.85"),
        ErrorCase(400, "split_mismatch", null),
        ErrorCase(409, "already_linked", null),
        ErrorCase(404, "not_found", null),
        ErrorCase(404, "not_found", "Goal not found"),
        ErrorCase(404, null, null),
        ErrorCase(400, "bad_request", "Goal must be more than $0", "goalCents"),
        ErrorCase(400, "bad_request", null),
        ErrorCase(400, "missing_device", "X-Device-Id header is required"),
        ErrorCase(409, "goal_closed", null),
        ErrorCase(409, "already_paid", null),
        ErrorCase(426, "upgrade_required", "This version of QualitySpend is no longer supported. Update the app to keep going."),
        ErrorCase(426, null, null),
        ErrorCase(502, "plaid_error", "ITEM_LOGIN_REQUIRED"),
        ErrorCase(500, "internal", "Something went wrong"),
        ErrorCase(409, "paid_from_savings", "Paid from savings"),
        ErrorCase(409, "count_changed", "The list changed: 213 transactions match now, not 214. Check it and try again."),
        ErrorCase(409, "count_changed", null),
        ErrorCase(503, null, null),
    )

    private fun errors(): JsonObject = buildJsonObject {
        put("offline", describe(AppError.Offline))
        put("cases", buildJsonArray {
            errorCases.forEach { c ->
                val e = AppError.fromCode(c.status, c.code, c.message, field = c.field)
                add(buildJsonObject {
                    put("status", c.status); put("code", c.code); put("message", c.message); put("field", c.field)
                    put("expected", describe(e))
                })
            }
        })
    }

    private fun describe(e: AppError): JsonObject = buildJsonObject {
        put("kind", kind(e))
        put("readMessage", e.readMessage)
        put("message", e.message)
        if (e is AppError.Validation) put("field", e.field)
        if (e is AppError.Server) put("code", e.code)
    }

    /** `DeviceSignedOut` → `device_signed_out` (the web's AppError kinds, PLAN §7). */
    private fun kind(e: AppError): String =
        e::class.simpleName!!.replace(Regex("([a-z])([A-Z])"), "$1_$2").lowercase()

    @OptIn(ExperimentalSerializationApi::class)
    private val prettyJson = Json { prettyPrint = true; prettyPrintIndent = "  " }

    private fun pretty(e: JsonElement): String = prettyJson.encodeToString(JsonElement.serializer(), e) + "\n"
}

/** `./gradlew :shared:exportWebGolden`: writes [WebGolden.files] under the repo root given as the first argument. */
fun main(args: Array<String>) {
    val root = File(args.firstOrNull() ?: error("usage: WebGoldenKt <repo root>"))
    WebGolden.files().forEach { (path, content) ->
        val f = File(root, path)
        f.parentFile.mkdirs()
        f.writeText(content)
        println("wrote $path")
    }
}
