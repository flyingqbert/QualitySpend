package com.qualityspend.shared

import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.api.Plan529Dto
import com.qualityspend.shared.api.AutoIncreaseDto
import com.qualityspend.shared.api.BudgetLineDto
import com.qualityspend.shared.api.BudgetMonthDto
import com.qualityspend.shared.api.BillCardDto
import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillPointDto
import com.qualityspend.shared.api.BulkTransactionUpdate
import com.qualityspend.shared.api.BulkUpdateResponse
import com.qualityspend.shared.api.LinkTokenRequest
import com.qualityspend.shared.api.RestoreTransactionsRequest
import com.qualityspend.shared.api.RestoreTransactionsResponse
import com.qualityspend.shared.api.TransactionFilterDto
import com.qualityspend.shared.api.TransactionSnapshotDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.GoalPreviewRequest
import com.qualityspend.shared.api.GoalsSummaryDto
import com.qualityspend.shared.api.RetirementPreviewPersonDto
import com.qualityspend.shared.api.RetirementPreviewRequest
import com.qualityspend.shared.api.UpdateRetirementSettingsRequest
import com.qualityspend.shared.api.OverviewDto
import com.qualityspend.shared.api.PaidFromGoalDto
import com.qualityspend.shared.api.PaycheckScheduleDto
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.api.RetirementDto
import com.qualityspend.shared.api.RetirementPersonDto
import com.qualityspend.shared.api.RetirementSettingsDto
import com.qualityspend.shared.api.SavingsEntryDto
import com.qualityspend.shared.api.SavingsEntryPage
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.api.SplitDto
import com.qualityspend.shared.api.TransactionDto
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.model.toDto
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.projectionDto
import com.qualityspend.shared.model.toHistoryDto
import com.qualityspend.shared.model.withFigures
import com.qualityspend.shared.model.withDerived
import com.qualityspend.shared.model.withFreeToSpend
import com.qualityspend.shared.model.withTotals
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import java.io.File
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * Golden wire format: fixture DTOs serialized with the app's JSON settings must match the checked-in files in
 * `src/jvmTest/resources/golden/`, so renaming or removing a field fails loudly (iOS and web read these names).
 * The files also decode back to the same fixtures. An intended change: rerun with `UPDATE_GOLDEN=1` and review the diff
 * (`UPDATE_GOLDEN=1 ./gradlew :shared:jvmTest --tests '*DtoGoldenJsonTest*'`).
 */
class DtoGoldenJsonTest {

    @Test fun transaction() = golden("transaction", transaction)
    /** `GET /v1/me` with every guide the server knows (Bills, Getting started on the phones and on the web). */
    @Test fun me() = golden(
        "me",
        com.qualityspend.shared.api.MeResponse(
            "user-matt", "matt@example.com", "Matt", "device-pixel", "owner", null,
            seenGuides = listOf("bills", "welcome", "welcome_web"),
        ),
    )

    /** An older server (or fixture) without the bank-logo fields still parses: both default to null (generic icon). */
    @Test fun connectionWithoutLogoFields() {
        val json = """{"id":"item-1","institutionName":"BCU","status":"connected","lastSyncedAt":null,"historyPending":false,"accounts":[]}"""
        val c = QualitySpendJson.decodeFromString(ConnectionDto.serializer(), json).toDomain()
        kotlin.test.assertNull(c.logoUrl)
        kotlin.test.assertNull(c.brandColor)
        kotlin.test.assertNull(com.qualityspend.shared.display.AccountsDisplay.bankLogo(c))
    }
    @Test fun goal() = golden("goal", goal)
    @Test fun goalEntriesPage() = golden("goal-entries-page", entriesPage)
    @Test fun goalPreviewRequest() = golden("goal-preview-request", goalPreview)
    @Test fun retirementPreviewRequest() = golden("retirement-preview-request", retirementPreview)
    @Test fun overview() = golden("overview", overview)
    @Test fun retirement() = golden("retirement", retirement)
    /** Retirement balances from Plaid: Linked (as of), Paused (re-auth) and Released people, and the accounts offered. */
    @Test fun retirementLinked() = golden("retirement-linked", retirementLinked)
    @Test fun retirementLinkResult() = golden("retirement-link-result", retirementLinkResult)
    @Test fun billMonth() = golden("bill-month", billMonth)
    @Test fun billChart() = golden("bill-chart", billChart)
    @Test fun bulkRequest() = golden("bulk-request", bulkRequest)
    @Test fun bulkResponse() = golden("bulk-response", BulkUpdateResponse(updated = 1, previous = listOf(snapshot), splitsKept = 2, reviewed = 1))
    @Test fun restoreRequest() = golden("restore-request", RestoreTransactionsRequest(listOf(snapshot)))
    @Test fun restoreResponse() = golden("restore-response", RestoreTransactionsResponse(restored = 1, skipped = 2, items = listOf(transaction)))
    @Test fun linkTokenRequest() = golden("link-token-request", LinkTokenRequest(platform = "web"))
    @Test fun upcoming() = golden("upcoming", com.qualityspend.shared.fake.FakeQualitySpendData().upcoming.toDto())
    @Test fun upcomingDismissResult() = golden("upcoming-dismiss-result", com.qualityspend.shared.api.UpcomingDismissResult("s_sampleXcel00000", dismissed = true))
    @Test fun notificationSettings() = golden(
        "notification-settings",
        com.qualityspend.shared.api.NotificationSettingsDto(
            overBudgetEnabled = true, warnPercent = 80, reauthEnabled = null, upcomingEnabled = true, upcomingDaysBefore = 2,
            upcomingMinCents = 2500, upcomingIncludeWeekly = false, upcomingTime = "09:00", reviewDigestEnabled = false,
            reviewDigestTime = "19:00", quietHoursEnabled = true, quietStart = "22:00", quietEnd = "07:00",
            offCategoryIds = listOf("cat-dining"), mutesMonth = "2026-12", mutedCategoryIds = listOf("cat-groceries"),
            mutedSeries = listOf(com.qualityspend.shared.api.MutedSeriesDto("s_sampleXcel00000", "Xcel Energy")),
        ),
    )
    @Test fun notificationSettingsUpdate() = golden(
        "notification-settings-update",
        com.qualityspend.shared.api.NotificationSettingsUpdate(warnPercent = 85, quietStart = "23:00"),
    )
    @Test fun pushTokenRequest() = golden("push-token-request", com.qualityspend.shared.api.PushTokenRequest("fcm-token-sample"))
    @Test fun error() = golden("error", ErrorResponse("bad_request", "Goal must be more than $0", field = "goalCents"))
    @Test fun account529() = golden(
        "account-529",
        AccountDto("acc-529", "Kids 529", "5521", "investment", "529", balanceCents = 3_241_000, plan529 = Plan529Dto(600, 25_000, "2031-08", 4)),
    )
    @Test fun accountUpdatePlan529() = golden("account-update-plan529", AccountUpdate(plan529 = Plan529Dto(600, 0, "2036-08", 4)))

    private inline fun <reified T> golden(name: String, value: T) = golden(name, value, serializer<T>())

    private fun <T> golden(name: String, value: T, serializer: KSerializer<T>) {
        val file = File(GOLDEN_DIR, "$name.json")
        val actual = pretty.encodeToString(serializer, value) + "\n"
        if (System.getenv("UPDATE_GOLDEN") != null) {
            file.parentFile.mkdirs()
            file.writeText(actual)
        }
        if (!file.exists()) fail("${file.path} is missing: run with UPDATE_GOLDEN=1 to create it")
        val expected = file.readText()
        assertEquals(
            expected, actual,
            "$name.json no longer matches the DTO's wire format. Renamed or removed fields break iOS/web clients; " +
                "if the change is intended, rerun with UPDATE_GOLDEN=1, update api/openapi.yaml (./gradlew :backend:openApi) and shared/CONTRACT.md",
        )
        assertEquals(value, QualitySpendJson.decodeFromString(serializer, expected), "$name.json doesn't decode back to the fixture")
    }

    private companion object {
        const val GOLDEN_DIR = "src/jvmTest/resources/golden"
        val pretty = Json(from = QualitySpendJson) {
            prettyPrint = true
            prettyPrintIndent = "  "
        }

        val transaction = TransactionDto(
            id = "txn-1", accountId = "acc-1", date = "2026-11-20", merchant = "Hy-Vee", amountCents = 4_217, pending = false,
            categoryId = "cat-groceries", categorySource = "manual", plaidCategory = "FOOD_AND_DRINK_GROCERIES", excluded = false,
            needsReview = true, note = "Thanksgiving", labelIds = listOf("lbl-kids"),
            splits = listOf(SplitDto("cat-groceries", 3_000), SplitDto("cat-household", 1_217)),
            paidFromGoal = PaidFromGoalDto(goalId = "goal-1", goalName = "Vacation", entryId = "entry-9", amountCents = -4_217),
        )

        /** "Select all matching": the list's filters as a body, with every new bulk change. */
        val bulkRequest = BulkTransactionUpdate(
            filter = TransactionFilterDto(
                month = "2026-11", category = listOf("cat-dining", "uncategorized"), needsReview = true, excluded = false,
                categorySource = listOf("plaid", "rule"), search = "coffee",
            ),
            categoryId = "cat-dining", addLabelIds = listOf("lbl-kids"), removeLabelIds = listOf("lbl-trip"), reviewed = false, excluded = false,
            expectedCount = 214,
        )

        val snapshot = TransactionSnapshotDto(
            id = "txn-1", categoryId = "cat-groceries", categorySource = "rule", ruleId = "rule-1", excluded = false, needsReview = true,
            labelIds = listOf("lbl-kids"),
        )

        val goal = SavingsGoalDto(
            id = "goal-1", name = "Vacation", position = 0, goalCents = 300_000, accountId = "acc-sav", contributionCents = 25_000,
            schedule = "paycheck", scheduleDay = 1, status = "active", savedCents = 125_000, scheduleStart = "2026-06-01",
            scheduledThrough = "2026-11-15",
            paycheck = PaycheckScheduleDto(payer = "acme", payerName = "ACME Corp", every = 2, counted = 7, lastOn = "2026-11-14", cadenceDays = 14),
            autoIncrease = AutoIncreaseDto(kind = "percent", value = 500, everyMonths = 12, nextOn = "2027-06-01", anchorOn = "2027-06-01"),
            kept = false, autoSave = true, paused = false,
        ).withDerived(LocalDate(2026, 11, 28), accountCanHold = true)

        val goalPreview = GoalPreviewRequest(
            goalId = "goal-1", goalCents = 300_000, contributionCents = 25_000, schedule = "paycheck", paycheckPayer = "acme", paycheckEvery = 2,
            autoIncrease = AutoIncreaseDto(kind = "percent", value = 500, everyMonths = 12),
        )

        val retirementPreview = RetirementPreviewRequest(
            settings = UpdateRetirementSettingsRequest(roiBeforeBp = 800),
            people = listOf(
                RetirementPreviewPersonDto(id = "person-1", stopWorkMonth = "2028-03"),
                RetirementPreviewPersonDto(
                    name = "Sam", birthMonth = "1962-07", salaryCents = 6_000_000, balanceCents = 10_000_000, stopWorkMonth = "2029-06",
                    withdrawalAge = 67, retirementYears = 25,
                ),
            ),
        )

        val entriesPage = SavingsEntryPage(
            items = listOf(
                SavingsEntryDto("entry-2", "goal-1", "scheduled", 25_000, "2026-11-14", createdAt = "2026-11-14T15:00:00Z", fromPaycheck = true),
                SavingsEntryDto("entry-1", "goal-1", "one_time", 100_000, "2026-06-01", note = "Birthday money", createdAt = "2026-06-01T12:00:00Z"),
            ),
            nextCursor = "2026-06-01T12:00:00Z|entry-1",
        )

        /** One person, three years of withdrawals, so the chart stays short. */
        val retirement = RetirementPersonDto(
            id = "person-1", position = 0, name = "Pat", birthMonth = "1960-03", salaryCents = 9_000_000, contributionBp = 600,
            matchBp = 5_000, matchUpToBp = 600, pensionBp = 0, balanceCents = 50_000_000, balanceUpdatedAt = "2026-11-03T16:00:00Z",
            stopWorkMonth = "2027-03", withdrawalAge = 67, retirementYears = 3,
        ).let { dto ->
            val person = RetirementPerson(
                dto.id, dto.position, dto.name, YearMonth(1960, 3), Money(dto.salaryCents), dto.contributionBp, dto.matchBp,
                dto.matchUpToBp, dto.pensionBp, Money(dto.balanceCents), Instant.parse(dto.balanceUpdatedAt), YearMonth(2027, 3),
                dto.withdrawalAge, dto.retirementYears,
            )
            val settings = RetirementSettingsDto(700, 500, 2800)
            RetirementDto(settings, listOf(dto), RetirementMath.projectionDto(listOf(person), RetirementSettings(), YearMonth(2026, 11)))
        }

        val retirementLinked: RetirementDto = run {
            val base = retirement.people.single()
            val accounts = listOf(
                com.qualityspend.shared.api.RetirementAccountDto(
                    "acc-401k", "401(k)", "3318", "Fidelity", false, 61_240_012, "2026-11-27T15:00:00Z", true, "person-1", "connected",
                ),
                com.qualityspend.shared.api.RetirementAccountDto(
                    "acc-ira", "IRA", "5521", "Vanguard", false, 41_667_281, "2026-11-20T15:00:00Z", false, "person-2", "needs_reauth",
                ),
                com.qualityspend.shared.api.RetirementAccountDto("acc-other", "Investment", "4402", "Empower", true, -12_000, "2026-11-28T18:00:00Z", false, null, "connected"),
            )
            RetirementDto(
                retirement.settings,
                listOf(
                    base.copy(balanceCents = 61_240_012, balanceUpdatedAt = "2026-11-27T15:00:00Z", balanceSource = "linked", balanceAsOf = true, accountIds = listOf("acc-401k"),
                        growsFrom = "2026-11-27T15:00:00Z"),
                    base.copy(
                        id = "person-2", position = 1, name = "Kelly", balanceCents = 41_667_281, balanceUpdatedAt = "2026-11-20T15:00:00Z", balanceSource = "paused",
                        paused = com.qualityspend.shared.api.RetirementPausedDto("reauth", "acc-ira", "item-2", "Vanguard", "IRA ••5521"),
                        accountIds = listOf("acc-ira"), growsFrom = "2026-11-20T15:00:00Z",
                    ),
                ),
                projection = null,
                eligibleAccounts = accounts,
            )
        }

        val retirementLinkResult = com.qualityspend.shared.api.RetirementLinkResultDto(
            retirementLinked.settings,
            listOf(
                retirementLinked.people[0].copy(accountIds = listOf("acc-401k", "acc-ira"), balanceSource = "paused",
                    paused = com.qualityspend.shared.api.RetirementPausedDto("reauth", "acc-ira", "item-2", "Vanguard", "IRA ••5521")),
                retirementLinked.people[1].copy(
                    balanceSource = "typed", paused = null, accountIds = emptyList(),
                    released = com.qualityspend.shared.api.RetirementReleasedDto("2026-11-28T18:00:00Z", "moved", "IRA ••5521"),
                ),
            ),
            projection = null,
            eligibleAccounts = retirementLinked.eligibleAccounts.map { if (it.accountId == "acc-ira") it.copy(personId = "person-1") else it },
            change = com.qualityspend.shared.api.RetirementLinkChangeDto(movedFrom = "person-2", releasedPersonId = "person-2"),
        )

        val billMonth = BillMonthDto(
            month = "2026-11",
            cards = listOf(
                BillCardDto("bill-electric", "Electric", "bill", 20_001, payee = "City Power", paid = true, source = "label", labelId = "lbl-electric", labelName = "Bill: Electric"),
                BillCardDto("bill-phone", "Phone", "bill", 16_255, payee = "AT&T", source = "manual"),
                BillCardDto("bill-water", "Water", "bill"),
                BillCardDto("hold-mortgage", "Mortgage holdout", "withholding", 85_000, source = "carried"),
            ),
            balanceBeforeCents = 480_000,
        ).withTotals()

        val billChart = listOf(
            BillPointDto("2026-09", 0), BillPointDto("2026-10", 15_000, "City Power"), BillPointDto("2026-11", 20_001, "City Power"),
        ).toHistoryDto()

        val overview = OverviewDto(
            month = "2026-11",
            budget = BudgetMonthDto(
                month = "2026-11",
                lines = listOf(
                    BudgetLineDto("cat-groceries", "Groceries", budgetCents = 60_000, carryInCents = 2_500, spentCents = 41_217, remainingCents = 21_283, rollover = true, colorSlot = 0),
                    BudgetLineDto("cat-fun", "Fun", budgetCents = null, carryInCents = 0, spentCents = 1_999, remainingCents = null, rollover = false),
                ),
                totalBudgetCents = 60_000, totalSpentCents = 43_216, uncategorizedCents = 812,
            ).withFigures(LocalDate(2026, 11, 28)),
            needsReviewCount = 3,
            uncategorizedCount = 1,
            reviewPreview = listOf(transaction),
            connections = listOf(
                ConnectionDto(
                    id = "item-1", institutionName = "BCU", status = "needs_reauth", lastSyncedAt = "2026-11-28T21:00:00Z", historyPending = false,
                    accounts = listOf(
                        AccountDto(
                            id = "acc-1", name = "BCU Visa Signature", mask = "4417", type = "credit", subtype = "credit card",
                            balanceCents = 123_456, availableCents = 876_544, creditLimitCents = 1_000_000, inOverview = true,
                            balanceUpdatedAt = "2026-11-28T21:00:00Z",
                        ).withFreeToSpend(listOf(goal)),
                        AccountDto(
                            id = "acc-sav", name = "Savings", mask = "0001", type = "depository", subtype = "savings", shown = true,
                            balanceCents = 250_000, availableCents = 245_000, setAsideCents = 125_000,
                        ).withFreeToSpend(listOf(goal)),
                    ),
                    logoUrl = "/v1/institutions/ins_123456/logo?v=9f2c41aa07b3e8d1", brandColor = "#0B5FA5",
                ),
            ),
            goalsSummary = GoalsSummaryDto(goals = listOf(goal), count = 1, totalSavedCents = 125_000, totalGoalCents = 300_000),
        )
    }
}
