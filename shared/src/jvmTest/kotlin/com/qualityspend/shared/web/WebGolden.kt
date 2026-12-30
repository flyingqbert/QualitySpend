package com.qualityspend.shared.web

import com.qualityspend.shared.display.AmountVisibility
import com.qualityspend.shared.display.HiddenAmounts
import com.qualityspend.shared.display.SetAsideBreakdown
import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.BillCardDto
import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillPointDto
import com.qualityspend.shared.api.BudgetLineDto
import com.qualityspend.shared.api.BudgetMonthDto
import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.DeviceDto
import com.qualityspend.shared.api.LabelDto
import com.qualityspend.shared.api.PaidFromGoalDto
import com.qualityspend.shared.api.RuleDto
import com.qualityspend.shared.api.SpendingDaysDto
import com.qualityspend.shared.api.SpendingMonthDto
import com.qualityspend.shared.api.SpendingYearDto
import com.qualityspend.shared.api.SplitDto
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.api.TransactionPage
import com.qualityspend.shared.api.TransactionSummaryDto
import com.qualityspend.shared.api.GoalsSummaryDto
import com.qualityspend.shared.api.OVERVIEW_REVIEW_PREVIEW
import com.qualityspend.shared.api.OverviewDto
import com.qualityspend.shared.api.RetirementDto
import com.qualityspend.shared.api.RetirementPersonDto
import com.qualityspend.shared.api.RetirementSettingsDto
import com.qualityspend.shared.display.BudgetStatus
import com.qualityspend.shared.display.AccountGroup
import com.qualityspend.shared.display.AccountsDisplay
import com.qualityspend.shared.display.BankLogoModel
import com.qualityspend.shared.display.CategoryMonthDisplay
import com.qualityspend.shared.display.YearReviewDisplay
import com.qualityspend.shared.display.amountIn
import com.qualityspend.shared.display.formatWhole
import com.qualityspend.shared.display.nameLookup
import com.qualityspend.shared.display.toCategoryRowModel
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.model.SpendingMonth
import com.qualityspend.shared.model.SpendingYear
import com.qualityspend.shared.model.Split
import com.qualityspend.shared.prefs.BanksExpandedStore
import com.qualityspend.shared.prefs.BanksScreen
import com.qualityspend.shared.display.group
import com.qualityspend.shared.display.balanceDisplay
import com.qualityspend.shared.display.connectionDetail
import com.qualityspend.shared.display.connectionSourceText
import com.qualityspend.shared.display.setAsideBreakdown
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.display.OverviewDisplay
import com.qualityspend.shared.display.SpendingChartDisplay
import com.qualityspend.shared.model.SpendingDays
import com.qualityspend.shared.prefs.SpendingGraph
import com.qualityspend.shared.prefs.SpendingGraphStore
import com.qualityspend.shared.display.connectionSyncDetail
import com.qualityspend.shared.display.connectionTitle
import com.qualityspend.shared.display.display
import com.qualityspend.shared.display.hasBudgets
import com.qualityspend.shared.display.summary
import com.qualityspend.shared.display.totalBudgetModel
import com.qualityspend.shared.display.topCategories
import com.qualityspend.shared.display.totalText
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.projectionDto
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.model.toDto
import com.qualityspend.shared.model.withDerived
import com.qualityspend.shared.model.withFigures
import com.qualityspend.shared.model.withFreeToSpend
import kotlinx.datetime.yearMonth
import com.qualityspend.shared.api.MeResponse
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.DateFilter
import com.qualityspend.shared.display.BulkDisplay
import com.qualityspend.shared.repo.BulkChange
import com.qualityspend.shared.display.ReviewDisplay
import com.qualityspend.shared.display.Formatters
import com.qualityspend.shared.display.accessibilityText
import com.qualityspend.shared.display.amountText
import com.qualityspend.shared.display.groupByDay
import com.qualityspend.shared.display.overBudgetNote
import com.qualityspend.shared.display.TypedBudget
import com.qualityspend.shared.display.categoriesSpentText
import com.qualityspend.shared.display.linesBySpent
import com.qualityspend.shared.display.SpendingBarText
import com.qualityspend.shared.display.spendingSegments
import com.qualityspend.shared.display.typedBudgetTotals
import com.qualityspend.shared.display.uncategorizedCaption
import com.qualityspend.shared.display.text
import com.qualityspend.shared.display.deviceSubtitle
import com.qualityspend.shared.core.DevicePolicy
import com.qualityspend.shared.display.caption
import com.qualityspend.shared.display.formatSigned
import com.qualityspend.shared.display.payeeChanges
import com.qualityspend.shared.display.splitAutoAmount
import com.qualityspend.shared.display.splitBalance
import com.qualityspend.shared.display.stats
import com.qualityspend.shared.display.subtitle
import com.qualityspend.shared.fake.FakeBills
import com.qualityspend.shared.model.BillCard
import com.qualityspend.shared.model.BillMonth
import com.qualityspend.shared.model.BillPoint
import com.qualityspend.shared.model.toHistoryDto
import com.qualityspend.shared.model.withTotals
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
        "web/test/golden/devices.json" to pretty(DevicesGolden.build(data, webDevices())),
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
        "web/test/fixtures/connections.json" to pretty(QualitySpendJson.encodeToJsonElement(connectionsWire())),
        "web/test/fixtures/rules.json" to pretty(QualitySpendJson.encodeToJsonElement(data.rules.map { it.toWire() })),
        "web/test/fixtures/budget-2026-11.json" to pretty(QualitySpendJson.encodeToJsonElement(data.budget.toWire().withFigures(data.today))),
        "web/test/fixtures/overview-2026-11.json" to pretty(QualitySpendJson.encodeToJsonElement(overviewWire())),
        "web/test/fixtures/retirement.json" to pretty(QualitySpendJson.encodeToJsonElement(retirementWire(data.retirement))),
        "web/test/golden/overview.json" to pretty(overviewDisplay()),
        "web/test/golden/accounts.json" to pretty(accountsDisplay()),
        "web/test/golden/budgets.json" to pretty(budgetsDisplay()),
        "web/test/golden/category-month.json" to pretty(categoryMonthDisplay()),
        "web/test/fixtures/category-days-2026-11.json" to pretty(categoryDaysWire()),
        "web/test/golden/year-review.json" to pretty(yearReviewDisplay()),
        "web/test/fixtures/spending-years.json" to pretty(QualitySpendJson.encodeToJsonElement(listOf(2025, 2026).map { spendingYear(it).toWire() })),
        "web/test/fixtures/bills-2026-11.json" to pretty(QualitySpendJson.encodeToJsonElement(FakeBills.november.toWire().withTotals())),
        "web/test/golden/bills.json" to pretty(billsDisplay()),
        "web/test/golden/bills-setup.json" to pretty(BillsSetupGolden.build()),
        "web/test/golden/split.json" to pretty(splitDisplay()),
    ) + RulesGolden.files() + GoalsGolden.files() + RetirementGolden.files() + RetirementLinkedGolden.files() + FamilyGolden.files() + Plan529Golden.files() + UpcomingGolden.files() + WelcomeGolden.files() + BalanceAlertsGolden.files()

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
        inOverview, balanceUpdatedAt = null, setAsideCents = setAside.cents, plan529 = plan529?.toDto(),
        creditAlertLeftCents = creditAlertLeftCents, lowBalanceCents = lowBalanceCents,
    )

    private fun Connection.toWire() = ConnectionDto(id, institutionName, status.wire, lastSyncedAt?.toString(), historyPending, accounts.map { it.toWire() }, logoUrl, brandColor)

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
        put("devicePolicy", buildJsonObject {
            put("idleDays", DevicePolicy.IDLE_DAYS); put("activeNowMinutes", DevicePolicy.ACTIVE_NOW.inWholeMinutes)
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
            put("nothingChanged", BulkDisplay.NOTHING_CHANGED); put("onlySplits", BulkDisplay.ONLY_SPLITS)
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
                    put("categorySubtitleAllMatching", BulkDisplay.categorySubtitleAllMatching(n))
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
        // Every result: filed (reviewed and splits kept, one and many), only splits, nothing; labels say only their count.
        put("results", buildJsonArray {
            val changes = listOf(
                Triple("category", BulkChange.SetCategory("c"), "Groceries"), Triple("addLabel", BulkChange.AddLabel("l"), "Kids"),
                Triple("removeLabel", BulkChange.RemoveLabel("l"), "Kids"),
            )
            val numbers = listOf(
                Triple(3, 0, 0), Triple(2, 1, 0), Triple(2, 2, 0), Triple(2, 1, 1), Triple(1, 0, 2), Triple(1000, 1000, 0),
                Triple(1, 1, 1234), Triple(0, 0, 1), Triple(0, 0, 3), Triple(0, 0, 0),
            )
            changes.forEach { (kind, change, name) ->
                numbers.forEach { (updated, reviewed, splits) ->
                    val m = BulkDisplay.resultMessage(change, name, updated, reviewed, splits)
                    add(buildJsonObject {
                        put("change", kind); put("name", name); put("updated", updated); put("reviewed", reviewed); put("splitsKept", splits)
                        put("text", m.text); put("canUndo", m.canUndo)
                    })
                }
            }
        })
        put("categorySubtitles", buildJsonArray {
            listOf(Triple(3, 0, 0), Triple(3, 1, 0), Triple(3, 1, 1), Triple(3, 0, 2), Triple(1, 0, 1), Triple(1000, 1000, 0)).forEach { (n, review, splits) ->
                add(buildJsonObject {
                    put("selected", n); put("needReview", review); put("splits", splits); put("text", BulkDisplay.categorySubtitle(n, review, splits))
                })
            }
        })
        put("undone", buildJsonArray {
            listOf(3 to 0, 2 to 1, 0 to 2, 1000 to 0, 998 to 2).forEach { (restored, skipped) ->
                add(buildJsonObject { put("restored", restored); put("skipped", skipped); put("text", BulkDisplay.undone(restored, skipped)) })
            }
        })
    }

    // ---------- Overview: the month's cards as GET /v1/overview and GET /v1/retirement send them, and their words ----------

    /** `GET /v1/overview?month=2026-11` for the fake data, built like OverviewService (with the W0.5 derived values). */
    private fun overviewWire(): OverviewDto {
        val accounts = data.connections.flatMap { it.accounts }
        val goals = data.goals.map { g -> g.toDto().withDerived(data.today, accountCanHold = accounts.any { it.id == g.accountId && it.canHoldGoal }) }
        val holding = goals.filter { GoalStatus.parse(it.status).holdsMoney }
        val inMonth = data.transactions.filter { it.date.yearMonth == data.month }
        val review = inMonth.filter { it.needsReview }
        return OverviewDto(
            month = data.month.toString(),
            budget = data.budget.toWire().withFigures(data.today),
            needsReviewCount = review.size,
            uncategorizedCount = inMonth.count { it.isUncategorized && it.countsInSpending },
            reviewPreview = review.take(OVERVIEW_REVIEW_PREVIEW).map { it.toWire() },
            // The same accounts as GET /v1/connections (fixtures/connections.json): one source for set aside and Free to spend.
            connections = connectionsWire(),
            goalsSummary = GoalsSummaryDto(holding, holding.size, holding.sumOf { it.savedCents }, holding.sumOf { it.goalCents }),
            spendingDays = com.qualityspend.shared.fake.sampleSpendingDays(data.budget.totalSpent.cents, data.today.day)
                .let { com.qualityspend.shared.api.SpendingDaysDto(it.totals, it.previousTotals) },
        )
    }

    /** `GET /v1/retirement` for [r] as of the fake data's month (RetirementService: the projection is the server's). */
    private fun retirementWire(r: Retirement) = RetirementDto(
        RetirementSettingsDto(r.settings.roiBeforeBp, r.settings.roiAfterBp, r.settings.taxRateBp),
        r.people.map { p ->
            RetirementPersonDto(
                p.id, p.position, p.name, p.birthMonth.toString(), p.salary.cents, p.contributionBp, p.matchBp, p.matchUpToBp,
                p.pensionBp, p.balance.cents, p.balanceUpdatedAt.toString(), p.stopWorkMonth.toString(), p.withdrawalAge, p.retirementYears,
            )
        },
        RetirementMath.projectionDto(r.people, r.settings, data.month),
    )

    private fun overviewDisplay(): JsonObject = buildJsonObject {
        val today = data.today
        val wire = overviewWire()
        val o = wire.toDomain()
        put("today", today.toString())
        put("now", data.now.toString())
        // The Spent card: this month (days left), a past month, over budget, nothing uncategorized, no budgets at all.
        val nov = data.budget
        val cases = listOf(
            nov to today,
            nov to LocalDate(2026, 12, 1),
            nov.copy(totalBudget = Money(200_000)) to today,
            nov.copy(uncategorized = Money.ZERO) to LocalDate(2026, 11, 30),
            nov.copy(lines = nov.lines.map { it.copy(budget = null, remaining = null, carryIn = Money.ZERO) }, totalBudget = Money.ZERO) to today,
        )
        put("summaries", buildJsonArray {
            cases.forEach { (b, day) ->
                val dto = b.toWire().withFigures(day)
                val m = dto.toDomain()
                val s = m.summary(day)
                add(buildJsonObject {
                    put("budget", QualitySpendJson.encodeToJsonElement(dto)); put("today", day.toString())
                    put("hasBudgets", m.hasBudgets); put("daysLeftText", s.daysLeftText)
                    put("totalSpentText", s.totalSpentText); put("totalCaption", s.totalCaption)
                })
            }
        })
        put("topCategoryIds", buildJsonArray { o.budget.topCategories(4).forEach { add(JsonPrimitive(it.categoryId)) } })
        put("lines", buildJsonArray {
            val first = nov.lines.first()
            val extra = listOf(
                first.copy(categoryId = "cat-none", categoryName = "Gifts", budget = null, remaining = null, carryIn = Money.ZERO),
                first.copy(categoryId = "cat-zero", categoryName = "Pets", budget = Money.ZERO, carryIn = Money.ZERO, spent = Money(1_200), remaining = Money(-1_200)),
            )
            val month = nov.copy(lines = nov.lines + extra).toWire().withFigures(today)
            month.lines.forEach { dto ->
                val d = month.toDomain().lines.first { it.categoryId == dto.categoryId }.display()
                add(buildJsonObject {
                    put("line", QualitySpendJson.encodeToJsonElement(dto))
                    put("name", d.name); put("spentText", d.spentText); put("ofText", d.ofText); put("statusText", d.statusText)
                    put("over", d.status == BudgetStatus.Over); put("percent", d.percent?.let(::JsonPrimitive) ?: JsonNull)
                    put("accessibilityText", d.accessibilityText)
                })
            }
        })
        put("saving", buildJsonObject {
            put("totalText", o.goalsSummary.totalText())
            val accounts = o.connections.flatMap { it.accounts }
            // The fixture's goals, plus Couch with "Pause saving" on (the paused row).
            val pausedCouch = data.couch.copy(savingPaused = true).toDto().withDerived(today, accountCanHold = true)
            put("goals", buildJsonArray {
                (wire.goalsSummary.goals + pausedCouch).forEach { dto ->
                    val d = dto.toDomain().display(today, accounts)
                    add(buildJsonObject {
                        put("goal", QualitySpendJson.encodeToJsonElement(dto))
                        put("savedText", d.savedText); put("ofText", d.ofText); put("statusText", d.statusText); put("percent", d.percent)
                        put("reached", d.reached); put("savingPaused", d.savingPaused)
                        put("accessibilityText", d.accessibilityText); put("barLabel", d.barLabel); put("barState", d.barState)
                    })
                }
            })
        })
        put("retirement", buildJsonArray {
            listOf(data.retirement, data.retirement.copy(people = data.retirement.people.take(1)), Retirement()).forEach { r ->
                val dto = retirementWire(r)
                fun overview(visibility: AmountVisibility) = RetirementDisplay.overview(dto.toDomain(), data.month, visibility)?.let { v ->
                    buildJsonObject { put("title", v.title); put("balance", v.balance); put("monthly", v.monthly); put("rest", v.rest); put("description", v.description) }
                } ?: JsonNull
                add(buildJsonObject {
                    put("retirement", QualitySpendJson.encodeToJsonElement(dto))
                    put("overview", overview(AmountVisibility.Shown))
                    put("overviewHidden", overview(AmountVisibility.Hidden))
                })
            }
        })
        put("dollars", buildJsonArray {
            listOf(0L, 49L, 50L, -49L, -50L, 1_275_149L, 1_275_150L, -1_275_150L, 161_294_000L).forEach { c ->
                add(buildJsonObject { put("cents", c); put("text", RetirementDisplay.dollars(Money(c))) })
            }
        })
        put("spendingChart", buildJsonObject {
            put("settingsA11y", SpendingChartDisplay.SETTINGS_A11Y); put("sheetTitle", SpendingChartDisplay.SHEET_TITLE)
            put("dailyKey", SpendingChartDisplay.DAILY_KEY); put("prefKey", SpendingGraphStore.PREF_KEY); put("default", SpendingGraph.Default.id)
            put("options", buildJsonArray {
                SpendingGraph.entries.forEach { g -> add(buildJsonObject { put("id", g.id); put("title", g.title); put("subtitle", g.subtitle) }) }
            })
            put("cases", buildJsonArray {
                val sample = com.qualityspend.shared.fake.sampleSpendingDays(data.budget.totalSpent.cents, data.today.day)
                val dec = YearMonth(2026, 12)
                data class Case(val case: String, val days: SpendingDays?, val month: YearMonth, val current: Boolean)
                listOf(
                    Case("sample month", sample, data.month, true),
                    Case("past month", sample.copy(totals = List(30) { (it + 1) * 10_000L }), data.month, false),
                    Case("less, with a refund day", SpendingDays(listOf(5_000, 3_000, 9_950), List(30) { (it + 1) * 5_000L }), dec, true),
                    Case("the 31st against Nov 30", SpendingDays(List(31) { (it + 1) * 100L }, List(30) { (it + 1) * 100L }), dec, true),
                    Case("same", SpendingDays(listOf(100, 200), List(30) { (it + 1) * 100L }), dec, true),
                    Case("nothing last month", SpendingDays(listOf(0, 1_250), emptyList()), dec, true),
                    Case("only refunds", SpendingDays(listOf(0, -1_250), emptyList()), dec, true),
                    Case("February against January", SpendingDays(List(28) { (it + 1) * 100L }, List(31) { (it + 1) * 100L }), YearMonth(2027, 2), false),
                    Case("nothing spent", SpendingDays(listOf(0, 0), List(30) { 100L }), dec, true),
                    Case("not started", SpendingDays(emptyList(), emptyList()), dec, false),
                    Case("older server", null, dec, true),
                ).forEach { c ->
                    add(buildJsonObject {
                        put("case", c.case); put("month", c.month.toString()); put("isCurrentMonth", c.current)
                        fun longs(l: List<Long>) = buildJsonArray { l.forEach { add(JsonPrimitive(it)) } }
                        put("days", c.days?.let { d -> buildJsonObject { put("totalsCents", longs(d.totals)); put("previousTotalsCents", longs(d.previousTotals)) } } ?: JsonNull)
                        put("chart", SpendingChartDisplay.chart(c.days, c.month, c.current)?.let { m ->
                            buildJsonObject {
                                put("monthLabel", m.monthLabel); put("previousLabel", m.previousLabel); put("days", m.days)
                                put("dayTicks", buildJsonArray { m.dayTicks.forEach { add(JsonPrimitive(it)) } })
                                put("daily", longs(m.daily)); put("totalHeadline", m.totalHeadline); put("dailyHeadline", m.dailyHeadline)
                                put("totalDescription", m.totalDescription); put("dailyDescription", m.dailyDescription)
                                put("totalAt", buildJsonArray { (1..m.days).forEach { add(JsonPrimitive(m.totalAt(it))) } })
                                put("dailyAt", buildJsonArray { (1..m.days).forEach { add(JsonPrimitive(m.dailyAt(it))) } })
                            }
                        } ?: JsonNull)
                    })
                }
            })
        })
        put("words", buildJsonObject {
            put("recent", OverviewDisplay.RECENT)
            put("syncUpToDate", OverviewDisplay.SYNC_UP_TO_DATE)
            put("counts", buildJsonArray {
                listOf(0, 1, 2, 6).forEach { n ->
                    add(buildJsonObject {
                        put("n", n); put("reviewTitle", OverviewDisplay.reviewTitle(n))
                        put("syncResult", OverviewDisplay.syncResult(n))
                        listOf(true, false).forEach { current ->
                            val link = OverviewDisplay.spentCardLink(n, isCurrentMonth = current)
                            put(if (current) "linkCurrent" else "linkOtherMonth", link?.let {
                                buildJsonObject {
                                    put("label", it.label); put("accessibilityLabel", it.accessibilityLabel)
                                    put("opensReview", it.opensReview); put("reviewCount", it.reviewCount)
                                }
                            } ?: JsonNull)
                        }
                    })
                }
            })
            put("connectionNames", buildJsonArray {
                o.connections.map(::connectionTitle).forEach { n ->
                    add(buildJsonObject {
                        put("name", n); put("reauthTitle", OverviewDisplay.reauthTitle(n)); put("fixA11y", OverviewDisplay.fixA11y(n))
                        put("manageConnection", OverviewDisplay.manageConnection(n))
                    })
                }
            })
            put("syncOutcomes", buildJsonArray {
                val offline = AppError.Offline.readMessage
                data class Case(val case: String, val added: Int, val synced: List<String>, val failed: List<String>, val message: String?, val reauth: List<String>)
                listOf(
                    Case("all ok", 3, listOf("BCU", "Checking ••0000"), emptyList(), null, emptyList()),
                    Case("all ok, one new", 1, listOf("BCU"), emptyList(), null, listOf("Savings ••1234")),
                    Case("one of two failed", 3, listOf("BCU"), listOf("Checking ••0000"), offline, emptyList()),
                    Case("two of three failed", 1, listOf("BCU"), listOf("Checking ••0000", "Amex"), offline, emptyList()),
                    Case("all failed", 0, emptyList(), listOf("BCU", "Checking ••0000"), offline, emptyList()),
                    Case("nothing new", 0, listOf("BCU", "Checking ••0000"), emptyList(), null, emptyList()),
                    Case("nothing new, one failed", 0, listOf("BCU"), listOf("Checking ••0000"), offline, emptyList()),
                    Case("every bank needs re-auth (one)", 0, emptyList(), emptyList(), null, listOf("BCU")),
                    Case("every bank needs re-auth (two)", 0, emptyList(), emptyList(), null, listOf("BCU", "Checking ••0000")),
                    Case("no banks", 0, emptyList(), emptyList(), null, emptyList()),
                ).forEach { c ->
                    add(buildJsonObject {
                        put("case", c.case); put("added", c.added)
                        put("synced", buildJsonArray { c.synced.forEach { add(JsonPrimitive(it)) } })
                        put("failed", buildJsonArray { c.failed.forEach { add(JsonPrimitive(it)) } })
                        put("firstReadMessage", c.message)
                        put("reauth", buildJsonArray { c.reauth.forEach { add(JsonPrimitive(it)) } })
                        put("text", OverviewDisplay.syncOutcome(c.added, c.synced, c.failed, c.message, c.reauth))
                    })
                }
            })
            put("months", buildJsonArray {
                listOf("November", "October").forEach { m ->
                    add(buildJsonObject {
                        put("monthName", m); put("spentIn", OverviewDisplay.spentIn(m))
                    })
                }
            })
            put("loadErrorBodies", buildJsonArray {
                add(buildJsonObject { put("offline", true); put("body", OverviewDisplay.loadErrorBody(AppError.Offline)) })
                errorCases.forEach { c ->
                    add(buildJsonObject {
                        put("status", c.status); put("code", c.code); put("message", c.message)
                        put("body", OverviewDisplay.loadErrorBody(AppError.fromCode(c.status, c.code, c.message, field = c.field)))
                    })
                }
            })
        })
        put("connections", buildJsonArray {
            val bcu = data.bcu
            val cases = data.connections + listOf(
                bcu.copy(id = "item-history", historyPending = true),
                bcu.copy(id = "item-new", lastSyncedAt = null),
                bcu.copy(id = "item-two", accounts = bcu.accounts + data.bcuVisa.copy(id = "acc-two", name = "BCU Checking", mask = "0921")),
                bcu.copy(id = "item-none", institutionName = null, accounts = emptyList()),
                bcu.copy(id = "item-old", lastSyncedAt = data.now - 3.days, status = ConnectionStatus.Connected),
            )
            cases.forEach { c ->
                add(buildJsonObject {
                    put("connection", QualitySpendJson.encodeToJsonElement(c.toWire()))
                    put("title", connectionTitle(c)); put("syncDetail", connectionSyncDetail(c, data.now))
                    put("bankLogo", bankLogoJson(AccountsDisplay.bankLogo(c)))
                })
            }
        })
    }

    // ---------- Budgets: GET /v1/budgets/{month} as the server sends it, and the Spending side's words ----------

    private fun budgetsDisplay(): JsonObject = buildJsonObject {
        val today = data.today
        val nov = data.budget
        val first = nov.lines.first()
        // November as sent; then shapes November lacks: a no-budget category tied on spent with Entertainment (name
        // breaks the tie), a colored sliver ("<1%" of spending; Gas & transit gives up its color to it, joining
        // "Other"), a category with nothing spent; then a month with nothing spent at all (no bar).
        val shapes = nov.copy(
            lines = nov.lines.map { if (it.categoryId == FakeQualitySpendData.CAT_GAS) it.copy(colorSlot = null) else it } + listOf(
                first.copy(categoryId = "cat-gifts", categoryName = "Gifts", budget = null, remaining = null, spent = Money(9_748), rollover = false, colorSlot = null),
                first.copy(categoryId = "cat-pets", categoryName = "pets", budget = Money(5_000), remaining = Money(4_990), spent = Money(10), rollover = false, colorSlot = 5),
                first.copy(categoryId = "cat-travel", categoryName = "Travel", budget = null, remaining = null, spent = Money.ZERO, rollover = false, colorSlot = null),
            ),
        )
        val empty = nov.copy(lines = nov.lines.map { it.copy(spent = Money.ZERO, remaining = it.budget) }, totalSpent = Money.ZERO, uncategorized = Money.ZERO)
        // The Total budget card's cases (design/total-budget/plan.md §7); each total is its lines' budgets added up.
        fun summed(lines: List<BudgetLine>) = nov.copy(lines = lines, totalBudget = Money(lines.sumOf { it.budget?.cents ?: 0L }))
        fun BudgetLine.noBudget() = copy(budget = null, remaining = null, spent = Money.ZERO, rollover = false)
        val over = summed(nov.lines.map { if (it.categoryId == FakeQualitySpendData.CAT_DINING) it.copy(spent = Money(120_000), remaining = Money(-85_000)) else it })
        val groceries = nov.lines.first { it.categoryId == FakeQualitySpendData.CAT_GROCERIES }
        val single = summed(listOf(groceries) + nov.lines.filter { it.categoryId != groceries.categoryId }.map { it.noBudget() })
        val singleSuffix = summed(
            single.lines + first.copy(
                categoryId = "cat-odd", categoryName = "Kids & \"school\" 100%", budget = null, remaining = null, carryIn = Money.ZERO,
                spent = Money(2_500), rollover = false, colorSlot = null,
            ),
        )
        val zeroBudget = summed(
            nov.lines + first.copy(
                categoryId = "cat-coffee", categoryName = "Coffee", budget = Money.ZERO, remaining = Money(-1_200), carryIn = Money.ZERO,
                spent = Money(1_200), rollover = false, colorSlot = null,
            ),
        )
        val allZero = summed(nov.lines.map { it.copy(budget = Money.ZERO, remaining = Money(-it.spent.cents)) })
        val rollover = summed(nov.lines.map {
            when (it.categoryId) {
                FakeQualitySpendData.CAT_GROCERIES -> it.copy(carryIn = Money(12_000), remaining = Money(it.remaining!!.cents + 12_000))
                FakeQualitySpendData.CAT_HOUSEHOLD -> it.copy(carryIn = Money(-4_000), remaining = Money(it.remaining!!.cents - 4_000))
                else -> it
            }
        })
        val noBudgets = summed(nov.lines.map { it.copy(budget = null, remaining = null, rollover = false) })
        // Budgets, but nothing spent in them: the "Only categories with budgets" switch's empty line.
        val budgetedNone = summed(nov.lines.map {
            if (it.categoryId == FakeQualitySpendData.CAT_GROCERIES) it.copy(spent = Money.ZERO, remaining = it.budget, carryIn = Money.ZERO)
            else it.copy(budget = null, remaining = null, rollover = false)
        })
        val pastToday = LocalDate(2026, 12, 1)
        put("months", buildJsonArray {
            listOf(
                Triple("november", nov, today), Triple("shapes", shapes, today), Triple("empty", empty, today),
                Triple("over", over, today), Triple("single", single, today), Triple("singleSuffix", singleSuffix, today),
                Triple("zeroBudget", zeroBudget, today), Triple("allZero", allZero, today), Triple("rollover", rollover, today),
                Triple("noBudgets", noBudgets, today), Triple("budgetedNone", budgetedNone, today), Triple("pastMonth", nov, pastToday),
            ).forEach { (name, b, today) ->
                val dto = b.toWire().withFigures(today)
                val m = dto.toDomain()
                val s = m.summary(today)
                add(buildJsonObject {
                    put("name", name)
                    put("today", today.toString())
                    put("budget", QualitySpendJson.encodeToJsonElement(dto))
                    put("daysLeftText", s.daysLeftText?.let(::JsonPrimitive) ?: JsonNull)
                    put("totalBudget", m.totalBudgetModel(today)?.let { t ->
                        buildJsonObject {
                            put("spentText", t.spentText); put("ofText", t.ofText); put("leftText", t.leftText); put("over", t.over)
                            put("percent", t.percent); put("progress", t.progress.toDouble()); put("caption", t.caption)
                            put("barLabel", t.barLabel); put("barState", t.barState); put("accessibilityText", t.accessibilityText)
                        }
                    } ?: JsonNull)
                    put("spentText", m.categoriesSpentText())
                    put("linesBySpent", buildJsonArray { m.linesBySpent().forEach { add(JsonPrimitive(it.categoryId)) } })
                    put("segments", buildJsonArray {
                        m.spendingSegments().forEach { seg ->
                            add(buildJsonObject {
                                put("key", seg.key); put("colorSlot", seg.colorSlot?.let(::JsonPrimitive) ?: JsonNull)
                                put("share", seg.share.toDouble()); put("text", seg.text)
                            })
                        }
                    })
                    // The "Only categories with budgets" switch: pieces of budgeted spending only (budget above $0).
                    put("budgetedSpentText", m.categoriesSpentText(budgetedOnly = true))
                    put("budgetedSegments", buildJsonArray {
                        m.spendingSegments(budgetedOnly = true).forEach { seg ->
                            add(buildJsonObject {
                                put("key", seg.key); put("colorSlot", seg.colorSlot?.let(::JsonPrimitive) ?: JsonNull)
                                put("share", seg.share.toDouble()); put("text", seg.text)
                            })
                        }
                    })
                    put("lines", buildJsonArray {
                        m.lines.forEach { l ->
                            val d = l.display()
                            add(buildJsonObject {
                                put("categoryId", l.categoryId); put("name", d.name); put("spentText", d.spentText); put("ofText", d.ofText)
                                put("statusText", d.statusText); put("over", d.status == BudgetStatus.Over)
                                put("percent", d.percent?.let(::JsonPrimitive) ?: JsonNull); put("accessibilityText", d.accessibilityText)
                            })
                        }
                    })
                })
            }
        })
        put("spendingBarText", buildJsonObject {
            put("onlyBudgeted", SpendingBarText.ONLY_BUDGETED)
            put("spentInBudgeted", SpendingBarText.SPENT_IN_BUDGETED)
            put("budgetedEmpty", SpendingBarText.BUDGETED_EMPTY)
        })
        put("uncategorizedCaptions", buildJsonArray {
            listOf(0, 1, 2).forEach { n -> add(buildJsonObject { put("count", n); put("text", uncategorizedCaption(n)) }) }
        })
        // Edit budgets' footer while typing: blank, invalid and negative amounts count as no budget.
        val typed = listOf(
            data.categories.filterNot { it.archived }.map { TypedBudget(it.monthlyBudget?.toPlainString().orEmpty(), it.rollover) },
            listOf(TypedBudget("900", true), TypedBudget("350.5", false), TypedBudget("", true), TypedBudget("abc", true)),
            listOf(TypedBudget("-4", true), TypedBudget("$1,200", true), TypedBudget("0", false), TypedBudget("  7.25  ", true)),
            listOf(TypedBudget("", false), TypedBudget(" ", true)),
            emptyList(),
        )
        put("typedTotals", buildJsonArray {
            typed.forEach { rows ->
                val t = typedBudgetTotals(rows)
                add(buildJsonObject {
                    put("rows", buildJsonArray { rows.forEach { r -> add(buildJsonObject { put("amountText", r.amountText); put("rollover", r.rollover) }) } })
                    put("totalCents", t.total.cents); put("totalText", t.totalText); put("budgetedCount", t.budgetedCount); put("rolloverCount", t.rolloverCount)
                })
            }
        })
    }

    // ---------- One category's month (a Budgets row, opened): its card, its rows and the empty words ----------

    /** `GET /v1/budgets/2026-11/{categoryId}/days` per category: each one's last total is its `spentCents`. */
    private fun categoryDaysWire(): JsonObject {
        val budgets = FakeBackend(data).budgets
        return buildJsonObject {
            data.budget.lines.forEach { l ->
                val d = budgets.categoryDays(data.month, l.categoryId).value.value!!
                put(l.categoryId, QualitySpendJson.encodeToJsonElement(SpendingDaysDto(d.totals, d.previousTotals)))
            }
        }
    }

    private fun categoryMonthDisplay(): JsonObject = buildJsonObject {
        val today = data.today
        val nov = data.budget
        val first = nov.lines.first()
        fun one(budget: Long?, carry: Long, spent: Long) = nov.copy(
            lines = listOf(first.copy(categoryId = "cat-pets", categoryName = "Pets", budget = budget?.let(::Money), carryIn = Money(carry),
                spent = Money(spent), remaining = budget?.let { Money(it + carry - spent) }, rollover = carry != 0L)),
        )
        data class Case(val case: String, val budget: BudgetMonth, val categoryId: String, val name: String, val today: LocalDate = data.today)
        val cases = nov.lines.map { Case(it.categoryName, nov, it.categoryId, it.categoryName) } + listOf(
            Case("track only", one(null, 0, 5_500), "cat-pets", "Pets"),
            Case("carried over", one(10_000, 5_000, 5_500), "cat-pets", "Pets"),
            Case("carried overspend", one(10_000, -2_000, 5_500), "cat-pets", "Pets"),
            Case("a $0 budget", one(0, 0, 1_200), "cat-pets", "Pets"),
            Case("a refund", one(10_000, 0, -1_200), "cat-pets", "Pets"),
            Case("the last day", nov, FakeQualitySpendData.CAT_DINING, "Dining out", LocalDate(2026, 11, 30)),
            Case("a past month", nov, FakeQualitySpendData.CAT_DINING, "Dining out", LocalDate(2026, 12, 1)),
            Case("no line (archived, nothing spent)", nov, "cat-gone", "Old"),
        )
        put("trackOnly", CategoryMonthDisplay.TRACK_ONLY)
        put("summaries", buildJsonArray {
            cases.forEach { c ->
                val dto = c.budget.toWire().withFigures(c.today)
                val s = CategoryMonthDisplay.summary(dto.toDomain(), c.categoryId, c.name, c.today)
                add(buildJsonObject {
                    put("case", c.case); put("budget", QualitySpendJson.encodeToJsonElement(dto)); put("categoryId", c.categoryId); put("name", c.name)
                    put("summary", buildJsonObject {
                        put("heading", s.heading); put("daysLeft", s.daysLeft); put("spent", s.spent); put("caption", s.caption)
                        put("hasBudget", s.hasBudget); put("over", s.over); put("percentText", s.percentText); put("status", s.status)
                        put("carryIn", s.carryIn); put("barLabel", s.barLabel); put("barState", s.barState)
                    })
                })
            }
        })
        val target = data.target
        val kids = FakeQualitySpendData.CAT_KIDS
        val household = FakeQualitySpendData.CAT_HOUSEHOLD
        val rows = listOf(
            data.chipotle to FakeQualitySpendData.CAT_DINING,
            target to household,
            target to kids,
            // Two lines in one category are one part; every line in it is the whole purchase; three categories.
            target.copy(id = "txn-twice", splits = listOf(Split(kids, Money(1_000)), Split(household, Money(4_419)), Split(kids, Money(1_000)))) to kids,
            target.copy(id = "txn-all", splits = listOf(Split(kids, Money(6_000)), Split(kids, Money(419)))) to kids,
            target.copy(id = "txn-three", splits = listOf(Split(kids, Money(1_000)), Split(household, Money(4_419)), Split(FakeQualitySpendData.CAT_GAS, Money(1_000)))) to kids,
        )
        put("rows", buildJsonArray {
            rows.forEach { (t, categoryId) ->
                val m = t.toCategoryRowModel(categoryId, data.categories.nameLookup()) { null }
                add(buildJsonObject {
                    put("transaction", QualitySpendJson.encodeToJsonElement(t.toWire())); put("categoryId", categoryId)
                    put("amountInCents", t.amountIn(categoryId).cents); put("amount", m.amount); put("splitCategories", m.splitCategories)
                })
            }
        })
        put("empty", buildJsonArray {
            listOf(YearMonth(2026, 10), YearMonth(2026, 11), YearMonth(2026, 12)).forEach { m ->
                add(buildJsonObject {
                    put("month", m.toString()); put("today", today.toString()); put("name", "Dining out")
                    put("title", CategoryMonthDisplay.emptyTitle(m, today)); put("body", CategoryMonthDisplay.emptyBody("Dining out", m))
                })
            }
        })
    }

    // ---------- Year in review: the year's total, its month cards and the year arrows ----------

    private fun spendingYear(year: Int): SpendingYear = FakeBackend(data).overview.spendingYear(year).value.value!!

    private fun SpendingYear.toWire() = SpendingYearDto(year, months.map { SpendingMonthDto(it.month.toString(), it.total.cents) }, total.cents, firstYear)

    private fun yearReviewDisplay(): JsonObject = buildJsonObject {
        val today = data.today
        put("title", YearReviewDisplay.TITLE); put("backLabel", YearReviewDisplay.BACK_LABEL); put("loadingLabel", YearReviewDisplay.LOADING_LABEL)
        val nothing = SpendingYear(2024, (1..12).map { SpendingMonth(YearMonth(2024, it), Money.ZERO) }, Money.ZERO, firstYear = 2025)
        // December hasn't started but a purchase is dated in it: no amount on its card, and it counts in the server's total.
        val dated = spendingYear(2026).let { y ->
            y.copy(months = y.months.map { if (it.month == YearMonth(2026, 12)) it.copy(total = Money(5_000)) else it }, total = y.total + Money(5_000))
        }
        val refund = nothing.copy(months = nothing.months.mapIndexed { i, m -> if (i == 2) m.copy(total = Money(-1_250)) else m }, total = Money(-1_250))
        put("years", buildJsonArray {
            listOf("this year" to spendingYear(2026), "a past year" to spendingYear(2025), "nothing spent" to nothing, "only a refund" to refund, "a future-dated purchase" to dated).forEach { (name, y) ->
                val m = YearReviewDisplay.model(y, today)
                add(buildJsonObject {
                    put("case", name); put("today", today.toString()); put("year", QualitySpendJson.encodeToJsonElement(y.toWire()))
                    put("heading", m.heading); put("total", m.total); put("emptyText", m.emptyText)
                    put("months", buildJsonArray {
                        // Without `openLabel`: TalkBack's "double tap to …"; on the web a card is a link.
                        m.months.forEach { c ->
                            add(buildJsonObject {
                                put("month", c.month.toString()); put("name", c.name); put("amount", c.amount); put("note", c.note)
                                put("canOpen", c.canOpen); put("accessibilityText", c.accessibilityText)
                            })
                        }
                    })
                })
            }
        })
        put("switchers", buildJsonArray {
            listOf(2026 to 2024, 2025 to 2024, 2024 to 2024, 2023 to 2024, 2025 to null, 2026 to 2026).forEach { (year, firstYear) ->
                val s = YearReviewDisplay.switcher(year, firstYear, today)
                add(buildJsonObject {
                    put("year", year); put("firstYear", firstYear); put("today", today.toString())
                    put("switcher", buildJsonObject {
                        put("title", s.title); put("previousYear", s.previousYear); put("nextYear", s.nextYear)
                        put("previousLabel", s.previousLabel); put("nextLabel", s.nextLabel)
                    })
                })
            }
        })
        put("wholeDollars", buildJsonArray {
            listOf(0L, 49L, 50L, -49L, -50L, -1_250L, 221_949L, 221_950L, 123_456_789L).forEach { c ->
                add(buildJsonObject { put("cents", c); put("text", Money(c).formatWhole()) })
            }
        })
    }

    // ---------- Bills (Budgets › Bills) and the split editor's live balance ----------

    private fun BillCard.toWire() = BillCardDto(
        typeId, name, kind.wire, amount?.cents, payee, paid,
        source = when {
            fromLabel -> "label"
            manual -> "manual"
            carried -> "carried"
            amount != null -> "entry"
            else -> null
        },
        labelId = labelId, labelName = labelName,
    )

    private fun BillMonth.toWire() = BillMonthDto(month.toString(), cards.map { it.toWire() }, balanceBefore?.cents)

    private fun BillPoint.toWire() = BillPointDto(month.toString(), amount?.cents, payee)

    private fun billsDisplay(): JsonObject = buildJsonObject {
        val nov = FakeBills.november
        // November as sent; then shapes November lacks: no amount ("—"), last month's withholding, a bill typed in while
        // paying, a payee that's just the card's name, and more going out than the balance (Left below $0).
        val shapes = nov.copy(
            cards = listOf(
                nov.cards[0],
                nov.cards[1].copy(amount = null, paid = false),
                nov.cards[2].copy(manual = true, paid = false),
                nov.cards[3].copy(payee = "phone"),
                nov.cards[11].copy(carried = true),
            ),
            balanceBefore = Money(10_000),
        )
        val noBalance = nov.copy(balanceBefore = null)
        put("months", buildJsonArray {
            listOf("november" to nov, "shapes" to shapes, "noBalance" to noBalance).forEach { (name, b) ->
                val dto = b.toWire().withTotals()
                val m = dto.toDomain()
                add(buildJsonObject {
                    put("name", name)
                    put("bills", QualitySpendJson.encodeToJsonElement(dto))
                    put("billsTotalText", m.billsTotal.format())
                    put("withholdingTotalText", m.withholdingTotal.format())
                    put("balanceBeforeText", m.balanceBefore?.format())
                    put("leftText", m.left?.formatSigned())
                    put("billIds", buildJsonArray { m.bills.forEach { add(JsonPrimitive(it.typeId)) } })
                    put("withholdingIds", buildJsonArray { m.withholding.forEach { add(JsonPrimitive(it.typeId)) } })
                    put("cards", buildJsonArray {
                        m.cards.forEach { c ->
                            add(buildJsonObject {
                                put("typeId", c.typeId); put("amountText", c.amountText); put("subtitle", c.subtitle)
                                put("accessibilityText", c.accessibilityText)
                            })
                        }
                    })
                })
            }
        })
        // Each November card's chart (GET /v1/bill-types/{id}/chart?month=2026-11), and one without any amount.
        val charts = (nov.cards.map { it.typeId } + "bill-none").map { it to FakeBills.history(it, FakeBills.month) }
        put("charts", buildJsonArray {
            charts.forEach { (typeId, points) ->
                val dto = points.map { it.toWire() }.toHistoryDto()
                val h = dto.toDomain()
                val st = h.stats()
                add(buildJsonObject {
                    put("typeId", typeId)
                    put("chart", QualitySpendJson.encodeToJsonElement(dto))
                    put("average", st.average); put("high", st.high); put("low", st.low)
                    put("captions", buildJsonArray { h.points.forEach { add(JsonPrimitive(it.caption())) } })
                    put("payeeChanges", buildJsonArray {
                        h.points.payeeChanges().toSortedMap().forEach { (i, t) -> add(buildJsonObject { put("index", i); put("text", t) }) }
                    })
                })
            }
        })
    }

    private fun splitDisplay(): JsonObject = buildJsonObject {
        // (transaction total, the lines' amounts) as typed into the split editor.
        val cases = listOf(
            6419L to listOf(3820L, 2599L),
            6419L to listOf(6419L, 0L),
            6419L to listOf(3820L, 2500L),
            6419L to listOf(3820L, 2699L),
            6419L to emptyList(),
            100L to listOf(33L, 33L, 33L),
            0L to listOf(0L),
            -2500L to listOf(-1000L, -1500L),
            -2500L to listOf(-1000L),
            123456789L to listOf(100000000L, 23456789L),
        )
        put("cases", buildJsonArray {
            cases.forEach { (total, lines) ->
                val b = splitBalance(Money(total), lines.map(::Money))
                add(buildJsonObject {
                    put("totalCents", total)
                    put("lineCents", buildJsonArray { lines.forEach { add(JsonPrimitive(it)) } })
                    put("allocatedCents", b.allocated.cents); put("remainingCents", b.remaining.cents)
                    put("fullyAllocated", b.fullyAllocated); put("text", b.text)
                    put("allocatedText", b.allocated.format())
                    put("autoCents", splitAutoAmount(Money(total), lines.map(::Money)).cents)
                })
            }
        })
    }

    // ---------- Accounts: connections as GET /v1/connections sends them, and the Accounts screen's words ----------

    private val goalDtos get() = data.goals.map { it.toDto() }

    /** An account as the server sends it: `setAsideCents` from the goals holding money in it, then Free to spend (gap 6). */
    private fun Account.wire(goals: List<SavingsGoalDto> = goalDtos): AccountDto {
        val held = goals.filter { it.accountId == id && GoalStatus.parse(it.status).holdsMoney }.sumOf { it.savedCents }
        return toWire().copy(setAsideCents = held).withFreeToSpend(goals)
    }

    /** `GET /v1/connections` for the fake data (ConnectionService: set aside and Free to spend per account). */
    private fun connectionsWire(): List<ConnectionDto> = data.connections.map { c -> c.toWire().copy(accounts = c.accounts.map { it.wire() }) }

    private fun breakdownJson(b: SetAsideBreakdown?): JsonElement = b?.let { bd ->
        buildJsonObject {
            put("lines", buildJsonArray {
                bd.lines.forEach { l -> add(buildJsonObject { put("label", l.label); put("amountText", l.amountText); put("kind", l.kind.name.lowercase()) }) }
            })
            put("freeLabel", bd.freeLabel); put("freeText", bd.freeText); put("over", bd.over); put("overText", bd.overText)
            put("accessibilityText", bd.accessibilityText)
        }
    } ?: JsonNull

    private fun accountsDisplay(): JsonObject = buildJsonObject {
        val now = data.now
        put("hiddenAmounts", buildJsonObject {
            put("TEXT", HiddenAmounts.TEXT); put("PER_MONTH", HiddenAmounts.PER_MONTH); put("SPOKEN", HiddenAmounts.SPOKEN)
            put("PEEK_MILLIS", HiddenAmounts.PEEK_MILLIS); put("PREF_KEY", HiddenAmounts.PREF_KEY); put("PREF_DEFAULT", HiddenAmounts.PREF_DEFAULT)
        })
        // HiddenAmounts.visibility's truth table and togglePeek, for the web's amountVisibility / togglePeek.
        put("hiddenVisibility", buildJsonObject {
            put("visibility", buildJsonArray {
                listOf(null, true, false).forEach { pref ->
                    listOf(true, false).forEach { peeking ->
                        add(buildJsonObject { put("pref", pref); put("peeking", peeking); put("visibility", HiddenAmounts.visibility(pref, peeking).name.lowercase()) })
                    }
                }
            })
            put("togglePeek", buildJsonArray {
                listOf<Pair<String?, String>>(null to "a", "a" to "b", "a" to "a").forEach { (peeking, group) ->
                    add(buildJsonObject { put("peeking", peeking); put("group", group); put("next", HiddenAmounts.togglePeek(peeking, group)) })
                }
            })
        })
        put("now", now.toString())
        put("connections", buildJsonArray {
            val bcu = data.bcu
            val checking = Account("acc-two", "BCU Checking", "0921", "depository", "checking", balance = Money(325_019), available = Money(325_019))
            val cases = data.connections + listOf(
                bcu.copy(id = "item-history", historyPending = true),
                bcu.copy(id = "item-new", lastSyncedAt = null),
                bcu.copy(id = "item-two", accounts = bcu.accounts + checking),
                bcu.copy(id = "item-two-nameless", institutionName = null, accounts = bcu.accounts + checking),
                bcu.copy(id = "item-nameless", institutionName = null),
                bcu.copy(id = "item-none", institutionName = null, accounts = emptyList()),
                bcu.copy(id = "item-old", lastSyncedAt = now - 3.days),
            )
            cases.forEach { c ->
                val wire = c.toWire().copy(accounts = c.accounts.map { it.wire() })
                val domain = wire.toDomain()
                val title = connectionTitle(domain)
                add(buildJsonObject {
                    put("connection", QualitySpendJson.encodeToJsonElement(wire))
                    put("title", title); put("sourceText", connectionSourceText(domain)); put("detail", connectionDetail(domain, now))
                    put("syncLabel", AccountsDisplay.syncLabel(title)); put("fixLabel", AccountsDisplay.fixLabel(title))
                    put("bankLogo", bankLogoJson(AccountsDisplay.bankLogo(domain)))
                })
            }
        })
        // AccountsDisplay.bankLogo's tile color (12% brand over white) for edge colors; web's port must match exactly.
        put("bankLogos", buildJsonArray {
            val base = data.bcu.copy(id = "item-logo", logoUrl = "/v1/institutions/ins_123456/logo?v=9f2c41aa07b3e8d1")
            listOf(null, "#000000", "#FFFFFF", "#0B5FA5", "#0b5fa5", "#FBFAF9", "#C1C1C1", "#C0C1C1", "#EA80FF", "#808080", "0B5FA5", "#0B5FA", "#GGGGGG").forEach { color ->
                add(buildJsonObject {
                    put("logoUrl", base.logoUrl); put("brandColor", color)
                    put("bankLogo", bankLogoJson(AccountsDisplay.bankLogo(base.copy(brandColor = color))))
                })
            }
            add(buildJsonObject {
                put("logoUrl", JsonNull); put("brandColor", "#0B5FA5")
                put("bankLogo", bankLogoJson(AccountsDisplay.bankLogo(base.copy(logoUrl = null, brandColor = "#0B5FA5"))))
            })
        })
        // The connected banks summary (2+ connections): every field of AccountsDisplay.banksSummary for each case.
        put("banksSummary", buildJsonObject {
            put("expandedPrefKey", BanksExpandedStore.PREF_KEY)
            put("screens", buildJsonArray { BanksScreen.entries.forEach { add(JsonPrimitive(it.id)) } })
            put("titles", buildJsonArray { listOf(2, 3).forEach { n -> add(buildJsonObject { put("n", n); put("text", AccountsDisplay.banksTitle(n)) }) } })
            put("attention", buildJsonArray {
                listOf(1 to 3, 2 to 3, 3 to 3).forEach { (k, n) -> add(buildJsonObject { put("k", k); put("n", n); put("text", AccountsDisplay.banksAttention(k, n)) }) }
            })
            val bcu = data.bcu
            val sample = data.sampleBank
            val plans = data.plans529
            val fine = sample.copy(status = ConnectionStatus.Connected, lastSyncedAt = now - 5.minutes)
            val reauth = ConnectionStatus.NeedsReauth
            data class BanksCase(val name: String, val connections: List<Connection>, val canManageBanks: Boolean = true, val syncing: Boolean = false)
            val cases = listOf(
                BanksCase("two fine", listOf(bcu, fine)),
                BanksCase("three fine", listOf(bcu, fine, plans)),
                BanksCase("oldest wins", listOf(bcu, fine.copy(lastSyncedAt = now - 3.hours), plans.copy(lastSyncedAt = now - 30.minutes))),
                BanksCase("never synced next to fresh", listOf(bcu, fine.copy(lastSyncedAt = null))),
                BanksCase("not synced yet next to stale", listOf(bcu.copy(lastSyncedAt = now - 3.days), fine.copy(lastSyncedAt = null), plans)),
                BanksCase("history pending", listOf(bcu, fine.copy(lastSyncedAt = null, historyPending = true), plans)),
                BanksCase("1 of 3 re-auth, owner", listOf(bcu, sample, plans)),
                BanksCase("1 of 3 re-auth, member", listOf(bcu, sample, plans), canManageBanks = false),
                BanksCase("2 of 3 re-auth, owner", listOf(bcu, sample, plans.copy(status = reauth))),
                BanksCase("2 of 3 re-auth, member", listOf(bcu, sample, plans.copy(status = reauth)), canManageBanks = false),
                BanksCase("re-auth and syncing", listOf(bcu, sample, plans), syncing = true),
                BanksCase("all re-auth", listOf(bcu.copy(status = reauth), sample, plans.copy(status = reauth))),
                BanksCase("one bank", listOf(bcu)),
            )
            put("cases", buildJsonArray {
                cases.forEach { c ->
                    val wires = c.connections.map { it.toWire().copy(accounts = it.accounts.map { a -> a.wire() }) }
                    val s = AccountsDisplay.banksSummary(wires.map { it.toDomain() }, c.canManageBanks, c.syncing, now)
                    add(buildJsonObject {
                        put("name", c.name)
                        put("connections", QualitySpendJson.encodeToJsonElement(wires))
                        put("canManageBanks", c.canManageBanks); put("syncing", c.syncing)
                        put("summary", s?.let { r ->
                            buildJsonObject {
                                put("title", r.title); put("tone", r.tone.name.lowercase()); put("status", r.status); put("detail", r.detail)
                                put("accessibilityLabel", r.accessibilityLabel)
                                put("pinned", buildJsonArray {
                                    r.pinned.forEach { p -> add(buildJsonObject { put("id", p.id); put("title", p.title); put("fixLabel", p.fixLabel) }) }
                                })
                                put("showFix", r.showFix); put("ownerNoteCount", r.ownerNoteCount)
                            }
                        } ?: JsonNull)
                    })
                }
            })
        })
        // Balance rows and the settings breakdown: the shapes Android words differently (cards, limits, set aside, below $0).
        put("accounts", buildJsonArray {
            val visa = data.bcuVisa
            val sample = data.sampleBank.accounts.single()
            val overGoal = data.couch.copy(id = "goal-big", name = "House", accountId = "acc-tight", saved = Money(400_000))
            val savingsGoal = data.couch.copy(id = "goal-rainy", name = "Rainy day", accountId = "acc-savings", saved = Money(50_000))
            val availOnlyGoal = data.couch.copy(id = "goal-avail", name = "Gifts", accountId = "acc-avail", saved = Money(10_000))
            val pausedGoal = data.couch.copy(id = "goal-paused", name = "Bike", accountId = "acc-nobal", saved = Money(25_000), savingPaused = true)
            val goals = goalDtos + listOf(overGoal, savingsGoal, availOnlyGoal, pausedGoal).map { it.toDto() }
            val cases = listOf(
                visa,
                visa.copy(id = "acc-manual", manualCreditLimit = Money(450_000)),
                visa.copy(id = "acc-over", balance = Money(512_000), available = null),
                visa.copy(id = "acc-bcu-quirk", available = Money(0), creditLimit = null),
                visa.copy(id = "acc-no-limit", available = null, creditLimit = null),
                visa.copy(id = "acc-card-nobal", balance = null),
                visa.copy(id = "acc-hidden-overview", inOverview = false),
                sample,
                sample.copy(id = "acc-plain", available = Money(713_407)),
                sample.copy(id = "acc-same", available = Money(718_407)),
                sample.copy(id = "acc-tight", balance = Money(320_000), available = Money(300_000)),
                Account("acc-savings", "Savings", "1234", "depository", "savings", balance = Money(100_000), available = Money(120_000), inOverview = false),
                Account("acc-avail", "Checking", "5555", "depository", "checking", available = Money(80_000)),
                Account("acc-nobal", "Checking", "7777", "depository", "checking"),
                Account("acc-loc", "Line of credit", "8080", "loan", "line of credit", balance = Money(120_000), creditLimit = Money(1_000_000)),
                Account("acc-student", "Student loan", "9090", "loan", "student", balance = Money(1_250_000), available = Money(0)),
                Account("acc-mortgage", "Home", null, "loan", "mortgage", balance = Money(25_000_000)),
                Account("acc-hsa", "Health savings", "3131", "depository", "hsa", balance = Money(40_000)),
            )
            cases.forEach { a ->
                val wire = a.wire(goals)
                val domain = wire.toDomain()
                val d = domain.balanceDisplay(visibility = AmountVisibility.Shown)
                val b = domain.setAsideBreakdown(null, AmountVisibility.Shown)
                add(buildJsonObject {
                    put("account", QualitySpendJson.encodeToJsonElement(wire))
                    put("title", d.title); put("typeLabel", d.typeLabel); put("balanceText", d.balanceText); put("detailText", d.detailText)
                    put("creditUsed", d.creditUsed?.let { JsonPrimitive(it) } ?: JsonNull); put("overLimit", d.overLimit)
                    put("accessibilityLabel", d.accessibilityLabel); put("notInOverview", d.notInOverview)
                    put("setAsideText", d.setAsideText); put("freeOver", d.freeOver)
                    put("canSetLimit", domain.canSetCreditLimit)
                    put("typeLine", if (d.notInOverview) AccountsDisplay.notInOverview(d.typeLabel) else d.typeLabel)
                    put("showLabel", AccountsDisplay.showLabel(d.title)); put("creditUsedLabel", AccountsDisplay.creditUsedLabel(d.title))
                    put("creditLimitHelp", AccountsDisplay.creditLimitHelp(domain.creditLimit?.format()))
                    put("breakdown", breakdownJson(b))
                    // Hide balances: the same row and breakdown masked (AmountVisibility.Hidden).
                    val dh = domain.balanceDisplay(visibility = AmountVisibility.Hidden)
                    put("hidden", buildJsonObject {
                        put("balanceText", dh.balanceText); put("detailText", dh.detailText)
                        put("creditUsed", dh.creditUsed?.let { JsonPrimitive(it) } ?: JsonNull); put("overLimit", dh.overLimit)
                        put("accessibilityLabel", dh.accessibilityLabel); put("setAsideText", dh.setAsideText); put("freeOver", dh.freeOver)
                        put("breakdown", breakdownJson(domain.setAsideBreakdown(null, AmountVisibility.Hidden)))
                    })
                })
            }
        })
        // "Accounts in QualitySpend" groups: each type's group, and the count beside a heading.
        put("groups", buildJsonObject {
            put("collapsedPrefKey", AccountsDisplay.COLLAPSED_GROUPS_PREF_KEY)
            put("order", buildJsonArray { AccountGroup.entries.forEach { g -> add(buildJsonObject { put("key", g.key); put("title", g.title) }) } })
            put("types", buildJsonArray {
                listOf(
                    "credit" to "credit card", "loan" to "auto", "loan" to "mortgage", "depository" to "checking", "depository" to "Savings",
                    "depository" to "money market", "depository" to "cd", "depository" to "cash management", "depository" to null,
                    "depository" to "hsa", "investment" to "529", "investment" to "brokerage", "investment" to "401k",
                    "investment" to "Roth", "brokerage" to "ira", "investment" to "pension", "investment" to "other", "investment" to null, "other" to null,
                ).forEach { (t, st) ->
                    add(buildJsonObject { put("type", t); put("subtype", st); put("group", Account("x", "x", null, t, st).group.key) })
                }
            })
            put("counts", buildJsonArray { listOf(1, 2, 5).forEach { n -> add(buildJsonObject { put("n", n); put("text", AccountsDisplay.groupCount(n)) }) } })
        })
        put("words", buildJsonObject {
            put("fixed", AccountsDisplay.FIXED); put("syncFix", AccountsDisplay.SYNC_FIX); put("limitInvalid", AccountsDisplay.LIMIT_INVALID)
            put("lastAccountLocked", AccountsDisplay.LAST_ACCOUNT_LOCKED)
            put("linked", buildJsonArray {
                listOf("Baxter Credit Union", null).forEach { n -> add(buildJsonObject { put("institutionName", n); put("text", AccountsDisplay.linked(n)) }) }
            })
            put("active", buildJsonArray {
                listOf(1 to 1, 1 to 2, 2 to 2, 4 to 9).forEach { (a, t) ->
                    add(buildJsonObject { put("active", a); put("total", t); put("summary", AccountsDisplay.activeSummary(a, t)); put("manageLabel", AccountsDisplay.manageLabel(a, t)) })
                }
            })
        })
    }

    // ---------- AppError: the words for each server answer, for loads (readMessage) and saves (message) ----------

    private data class ErrorCase(val status: Int, val code: String?, val message: String?, val field: String? = null)

    private val errorCases = listOf(
        ErrorCase(401, "unauthorized", "Missing or invalid token"),
        ErrorCase(401, "device_signed_out", "This device was signed out"),
        ErrorCase(401, "account_deleted", "Account deleted"),
        ErrorCase(403, "not_invited", "This account isn't invited yet"),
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
        ErrorCase(403, "owner_only", "Only the family's owner can link banks."),
        ErrorCase(403, "owner_only", null),
        ErrorCase(404, "invalid_code", "This code isn't valid for your email, or it has expired."),
        ErrorCase(404, "invalid_code", null),
        ErrorCase(409, "has_banks", "Remove your linked banks before joining a family."),
        ErrorCase(409, "has_banks", null),
        ErrorCase(409, "already_member", "Kelly is already in your family."),
        ErrorCase(409, "already_member", null),
        ErrorCase(409, "has_members", "People have joined your family. Remove them first."),
        ErrorCase(409, "has_members", null),
        ErrorCase(409, "not_member", null),
        ErrorCase(429, "rate_limited", "Too many tries. Wait a moment and try again."),
        ErrorCase(429, "rate_limited", null),
        ErrorCase(409, "balance_linked", "This balance syncs from linked accounts."),
        ErrorCase(409, "balance_linked", null),
        ErrorCase(409, "account_taken", "This account was just linked to Kelly."),
        ErrorCase(409, "account_taken", null),
        ErrorCase(400, "not_retirement", "This account can't count toward retirement."),
        ErrorCase(400, "not_retirement", null),
        ErrorCase(409, "name_until", "Gas is on your bills until January 2027. Add it again from that month on.", "name"),
        ErrorCase(409, "name_until", null),
        ErrorCase(409, "label_in_use", "\"Bill: Phone\" already fills in Phone. Pick another label."),
        ErrorCase(409, "label_in_use", null),
        ErrorCase(409, "card_removed", "This card was removed, so it can't be changed."),
        ErrorCase(409, "card_removed", null),
        ErrorCase(409, "undo_name_taken", "Can't undo. Electricity is on your bills again."),
        ErrorCase(409, "undo_label_taken", "Can't undo. \"Bill: Electricity\" now fills in Power."),
        ErrorCase(409, "undo_changed", "Can't undo. Electricity has changed since."),
        ErrorCase(409, "undo_changed", null),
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

    private fun bankLogoJson(l: BankLogoModel?): JsonElement =
        l?.let { buildJsonObject { put("url", it.url); put("tile", it.tileHex); put("hairline", it.hairline) } } ?: JsonNull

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
