package com.qualityspend.shared.model

import com.qualityspend.shared.api.AccountDto
import com.qualityspend.shared.api.ApplyRuleResult
import com.qualityspend.shared.api.BudgetLineDto
import com.qualityspend.shared.api.BudgetMonthDto
import com.qualityspend.shared.api.CategoryDto
import com.qualityspend.shared.api.DeviceDto
import com.qualityspend.shared.api.ConnectionDto
import com.qualityspend.shared.api.LabelDto
import com.qualityspend.shared.api.MeResponse
import com.qualityspend.shared.api.OverviewDto
import com.qualityspend.shared.api.Plan529Dto
import com.qualityspend.shared.api.RuleDto
import com.qualityspend.shared.api.RuleRequest
import com.qualityspend.shared.api.RuleWithResult
import com.qualityspend.shared.api.SplitDto
import com.qualityspend.shared.api.SyncResultDto
import com.qualityspend.shared.api.TransactionDto
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlin.time.Instant

// DTO <-> domain. Internal: apps only ever see domain types.

internal fun TransactionDto.toDomain() = Transaction(
    id = id,
    accountId = accountId,
    date = LocalDate.parse(date),
    merchant = merchant,
    amount = Money(amountCents),
    pending = pending,
    categoryId = categoryId,
    categorySource = CategorySource.parse(categorySource),
    plaidCategory = plaidCategory,
    excluded = excluded,
    needsReview = needsReview,
    note = note,
    labelIds = labelIds,
    splits = splits.map { Split(it.categoryId, Money(it.amountCents)) },
    paidFromGoal = paidFromGoal?.let { PaidFromGoal(it.goalId, it.goalName, it.entryId, Money(it.amountCents)) },
    bankOrder = bankOrder,
)

internal fun Split.toDto() = SplitDto(categoryId, amount.cents)

internal fun CategoryDto.toDomain() = Category(id, name, position, monthlyBudgetCents?.let(::Money), rollover, archived)
internal fun LabelDto.toDomain() = Label(id, name)

internal fun RuleDto.toDomain() = Rule(
    id = id,
    field = RuleField.parse(field),
    op = RuleOp.parse(op),
    value = value,
    categoryId = categoryId,
    labelIds = labelIds,
    position = position,
    enabled = enabled,
)

internal fun RuleDraft.toRequest(applyToPast: Boolean) =
    RuleRequest(field.wire, op.wire, value, categoryId, labelIds, enabled, applyToPast)

internal fun ApplyRuleResult.toDomain() = ApplyResult(matched, updated)
internal fun RuleWithResult.toDomain() = RuleSaved(rule.toDomain(), applied?.toDomain())

internal fun AccountDto.toDomain() = Account(
    id, name, mask, type, subtype, shown,
    balance = balanceCents?.let(::Money),
    available = availableCents?.let(::Money),
    creditLimit = creditLimitCents?.let(::Money),
    manualCreditLimit = manualCreditLimitCents?.let(::Money),
    inOverview = inOverview,
    pendingReversed = pendingReversed,
    setAside = Money(setAsideCents),
    plan529 = plan529?.toDomain(),
    creditAlertLeftCents = creditAlertLeftCents,
    lowBalanceCents = lowBalanceCents,
).let { a -> a.copy(freeToSpendFigures = freeToSpendFigures(a)) }

/** Null when the month isn't "YYYY-MM" (the server never sends one; nothing to project from). */
internal fun Plan529Dto.toDomain(): Plan529? =
    Plan529Math.parseMonth(drawStartMonth)?.let { Plan529(growthBp, monthlyContributionCents, it, drawYears) }

internal fun Plan529.toDto() = Plan529Dto(growthBp, monthlyContributionCents, drawStartMonth.toString(), drawYears)
internal fun ConnectionDto.toDomain() = Connection(
    id = id,
    institutionName = institutionName,
    status = ConnectionStatus.parse(status),
    lastSyncedAt = lastSyncedAt?.let { Instant.parse(it) },
    historyPending = historyPending,
    accounts = accounts.map { it.toDomain() },
    logoUrl = logoUrl,
    brandColor = brandColor,
    bankCheckedAt = bankCheckedAt?.let { Instant.parse(it) },
)

internal fun SyncResultDto.toDomain() = SyncResult(added, modified, removed, refreshing)
internal fun MeResponse.toDomain() = Me(userId, email, displayName, deviceId, FamilyRole.from(role), familyOwnerName, seenGuides)
internal fun DeviceDto.toDomain() = Device(id, displayName, platform, Instant.parse(lastActiveAt), current)

internal fun com.qualityspend.shared.api.BillCardDto.toDomain() = BillCard(
    typeId = typeId, name = name, kind = BillKind.parse(kind), amount = amountCents?.let(::Money), payee = payee,
    paid = paid, fromLabel = source == "label", labelId = labelId, labelName = labelName, carried = source == "carried",
    manual = source == "manual", endMonth = endMonth?.let(YearMonth::parse), labelFrom = labelFrom?.let(YearMonth::parse),
)

internal fun com.qualityspend.shared.api.BillMonthDto.toDomain(): BillMonth {
    val cards = cards.map { it.toDomain() }
    val before = balanceBeforeCents?.let(::Money)
    val figures = if (billsTotalCents != null && withholdingTotalCents != null) {
        BillMonthFigures(cards, before, Money(billsTotalCents), Money(withholdingTotalCents), leftCents?.let(::Money))
    } else null
    return BillMonth(
        YearMonth.parse(month), cards, before, figures,
        suggestions = suggestions.map { BillSuggestion(it.key, it.name) },
        canRestoreSuggestions = canRestoreSuggestions,
        labelUse = labelUse.map { BillLabelUse(it.labelId, it.typeId, it.cardName, it.inUse) },
    )
}

internal fun com.qualityspend.shared.api.BillHistoryDto.toDomain() = BillHistory(
    points = points.map { it.toDomain() },
    summary = if (averageCents != null && highCents != null && lowCents != null) BillStatsAmounts(Money(averageCents), Money(highCents), Money(lowCents)) else null,
    continuesOn = continuesOn?.let { BillContinuesOn(it.cardName, YearMonth.parse(it.month)) },
)

internal fun com.qualityspend.shared.api.BillPointDto.toDomain() = BillPoint(YearMonth.parse(month), amountCents?.let(::Money), payee, cardName)

internal fun com.qualityspend.shared.api.CreatedBillTypeDto.toDomain() = AddedBillCard(typeId, BillAddResult.parse(result), month.toDomain())

internal fun BudgetLineDto.toDomain() = BudgetLine(
    categoryId = categoryId,
    categoryName = categoryName,
    budget = budgetCents?.let(::Money),
    carryIn = Money(carryInCents),
    spent = Money(spentCents),
    remaining = remainingCents?.let(::Money),
    rollover = rollover,
    colorSlot = colorSlot,
).let { l ->
    val st = status?.let { budgetStatusFromWire(it) } ?: return@let l
    l.copy(figures = BudgetLineFigures(l.budget, l.carryIn, l.spent, l.remaining, st, percent))
}

internal fun BudgetMonthDto.toDomain(): BudgetMonth {
    val m = BudgetMonth(
        month = YearMonth.parse(month),
        lines = lines.map { it.toDomain() },
        totalBudget = Money(totalBudgetCents),
        totalSpent = Money(totalSpentCents),
        uncategorized = Money(uncategorizedCents),
    )
    if (spentInBudgetedCents == null || leftCents == null || percent == null) return m
    val asOf = asOf?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    return m.copy(figures = BudgetMonthFigures(m.lines, m.totalBudget, Money(spentInBudgetedCents), Money(leftCents), percent, asOf, daysLeft))
}

internal fun OverviewDto.toDomain() = Overview(
    month = YearMonth.parse(month),
    budget = budget.toDomain(),
    needsReviewCount = needsReviewCount,
    needsReviewElsewhereCount = needsReviewElsewhereCount,
    uncategorizedCount = uncategorizedCount,
    reviewPreview = reviewPreview.map { it.toDomain() },
    connections = connections.map { it.toDomain() },
    goalsSummary = GoalsSummary(
        goals = goalsSummary.goals.map { it.toDomain() },
        count = goalsSummary.count,
        totalSaved = Money(goalsSummary.totalSavedCents),
        totalGoal = Money(goalsSummary.totalGoalCents),
    ),
    spendingDays = spendingDays?.toDomain(),
)

internal fun com.qualityspend.shared.api.SpendingDaysDto.toDomain() = SpendingDays(totalsCents, previousTotalsCents)

internal fun com.qualityspend.shared.api.SpendingYearDto.toDomain() =
    SpendingYear(year, months.map { SpendingMonth(YearMonth.parse(it.month), Money(it.totalSpentCents)) }, Money(totalSpentCents), firstYear)

/** The rule with this exact condition (value compared trimmed, ignoring case), as the server's duplicate check does. */
fun List<Rule>.sameCondition(field: RuleField, op: RuleOp, value: String, exceptId: String? = null): Rule? =
    firstOrNull { it.id != exceptId && it.field == field && it.op == op && it.value.trim().equals(value.trim(), ignoreCase = true) }

internal fun com.qualityspend.shared.api.SavingsGoalDto.toDomain(): SavingsGoal {
    val goal = toDomainWithoutFigures()
    return derived?.toFigures(goal)?.let { goal.copy(figures = it) } ?: goal
}

private fun com.qualityspend.shared.api.SavingsGoalDto.toDomainWithoutFigures() = SavingsGoal(
    id = id,
    name = name,
    position = position,
    goal = Money(goalCents),
    accountId = accountId,
    contribution = Money(contributionCents),
    scheduleDay = scheduleDay,
    status = GoalStatus.parse(status),
    saved = Money(savedCents),
    scheduleStart = LocalDate.parse(scheduleStart),
    scheduledThrough = scheduledThrough?.let { LocalDate.parse(it) },
    paycheck = paycheck?.takeIf { schedule == GoalSchedule.Paycheck.wire }?.let {
        PaycheckSchedule(it.payer, it.payerName, it.every, it.counted, it.lastOn?.let(LocalDate::parse), it.cadenceDays)
    },
    increase = autoIncrease?.let { a ->
        val kind = IncreaseKind.parse(a.kind) ?: return@let null
        val next = a.nextOn?.let(LocalDate::parse) ?: return@let null
        AutoIncrease(IncreasePlan(kind, a.value, a.everyMonths), next, a.anchorOn?.let(LocalDate::parse) ?: next)
    },
    kept = kept,
    autoSave = autoSave,
    savingPaused = paused,
)

internal fun com.qualityspend.shared.api.PaycheckCandidateDto.toDomain() = PaycheckCandidate(
    payer = payer,
    name = name,
    cadenceDays = cadenceDays,
    recent = recent.map { PaycheckCandidate.Deposit(LocalDate.parse(it.date), Money(it.amountCents)) },
)

/** The wire form of a goal (without derived values): the server's goal preview. */
internal fun SavingsGoal.toDto() = com.qualityspend.shared.api.SavingsGoalDto(
    id = id,
    name = name,
    position = position,
    goalCents = goal.cents,
    accountId = accountId,
    contributionCents = contribution.cents,
    schedule = schedule.wire,
    scheduleDay = scheduleDay,
    status = status.wire,
    savedCents = saved.cents,
    scheduleStart = scheduleStart.toString(),
    scheduledThrough = scheduledThrough?.toString(),
    paycheck = paycheck?.let {
        com.qualityspend.shared.api.PaycheckScheduleDto(it.payer, it.payerName, it.every, it.counted, it.lastOn?.toString(), it.cadenceDays)
    },
    autoIncrease = increase?.let {
        com.qualityspend.shared.api.AutoIncreaseDto(it.plan.kind.wire, it.plan.value, it.plan.everyMonths, it.nextOn.toString(), it.anchor.toString())
    },
    kept = kept,
    autoSave = autoSave,
    paused = savingPaused,
)

/** The request form of an increase plan ([nextOn] is the server's to set). */
fun IncreasePlan.toDto() = com.qualityspend.shared.api.AutoIncreaseDto(kind.wire, value, everyMonths)

internal fun com.qualityspend.shared.api.SavingsEntryDto.toDomain() = SavingsEntry(
    id = id,
    goalId = goalId,
    kind = EntryKind.parse(kind),
    amount = Money(amountCents),
    onDate = LocalDate.parse(onDate),
    transactionId = transactionId,
    note = note,
    createdAt = Instant.parse(createdAt),
    fromPaycheck = fromPaycheck,
)

// ---------- Retirement ----------

internal fun com.qualityspend.shared.api.RetirementSettingsDto.toDomain() = RetirementSettings(roiBeforeBp, roiAfterBp, taxRateBp)

/** [now]: when the plan was read, for synced balances' catch-up growth ([RetirementMath.growthYears]); null: none. */
internal fun com.qualityspend.shared.api.RetirementPersonDto.toDomain(now: kotlin.time.Instant? = null) = RetirementPerson(
    id = id,
    position = position,
    name = name,
    birthMonth = kotlinx.datetime.YearMonth.parse(birthMonth),
    salary = Money(salaryCents),
    contributionBp = contributionBp,
    matchBp = matchBp,
    matchUpToBp = matchUpToBp,
    pensionBp = pensionBp,
    balance = Money(balanceCents),
    balanceUpdatedAt = kotlin.time.Instant.parse(balanceUpdatedAt),
    stopWorkMonth = kotlinx.datetime.YearMonth.parse(stopWorkMonth),
    withdrawalAge = withdrawalAge,
    retirementYears = retirementYears,
    contributionKind = ContributionKind.parse(contributionKind),
    contributionMonthly = Money(contributionMonthlyCents),
    matchKind = ContributionKind.parse(matchKind),
    matchMonthly = Money(matchMonthlyCents),
    balanceSource = RetirementBalanceSource.parse(balanceSource),
    balanceAsOf = balanceAsOf,
    paused = paused?.toDomain(),
    released = released?.toDomain(),
    accountIds = accountIds,
    growsFrom = growsFrom?.let { kotlin.time.Instant.parse(it) },
    growthYears = if (now == null) 0.0 else RetirementMath.growthYears(growsFrom?.let { kotlin.time.Instant.parse(it) }, now),
)

internal fun com.qualityspend.shared.api.RetirementPausedDto.toDomain() =
    RetirementPaused(RetirementPauseReason.parse(reason), accountId, itemId, institutionName, accountLabel)

internal fun com.qualityspend.shared.api.RetirementReleasedDto.toDomain() =
    RetirementReleased(kotlin.time.Instant.parse(at), RetirementReleaseKind.parse(kind), name)

internal fun com.qualityspend.shared.api.RetirementAccountDto.toDomain() = RetirementAccount(
    accountId = accountId,
    label = label,
    mask = mask,
    institutionName = institutionName,
    unmarked = unmarked,
    balance = balanceCents?.let(::Money),
    balanceDate = balanceDate?.let { kotlin.time.Instant.parse(it) },
    balanceAsOf = balanceAsOf,
    personId = personId,
    itemStatus = ConnectionStatus.parse(itemStatus),
)

internal fun com.qualityspend.shared.api.RetirementDto.toDomain(now: kotlin.time.Instant? = null): Retirement {
    val settings = settings.toDomain()
    val people = people.map { it.toDomain(now) }
    // The projection lists people in the response's order; keep that pairing, then sort by position.
    val outlook = projection?.toDomain(settings, people)
    val sorted = people.sortedBy { it.position }
    return Retirement(settings, sorted, outlook?.let { o -> if (sorted == people) o else null }, eligibleAccounts.map { it.toDomain() })
}

internal fun com.qualityspend.shared.api.RetirementLinkResultDto.toDomain(now: kotlin.time.Instant? = null) = RetirementLinkResult(
    com.qualityspend.shared.api.RetirementDto(settings, people, projection, eligibleAccounts).toDomain(now),
    RetirementLinkChange(change.movedFrom, change.releasedPersonId),
)

internal fun RetirementPersonDraft.toCreateRequest() = com.qualityspend.shared.api.CreateRetirementPersonRequest(
    name = name.trim(),
    birthMonth = birthMonth.toString(),
    salaryCents = salary.cents,
    contributionBp = contributionBp,
    matchBp = matchBp,
    matchUpToBp = matchUpToBp,
    pensionBp = pensionBp,
    balanceCents = balance.cents,
    stopWorkMonth = stopWorkMonth.toString(),
    withdrawalAge = withdrawalAge,
    retirementYears = retirementYears,
    contributionKind = contributionKind.wire,
    contributionMonthlyCents = contributionMonthly.cents,
    matchKind = matchKind.wire,
    matchMonthlyCents = matchMonthly.cents,
)

/** Only the fields of this draft that differ from [before]. */
internal fun RetirementPersonDraft.changesFrom(before: RetirementPerson) = com.qualityspend.shared.api.UpdateRetirementPersonRequest(
    name = name.trim().takeIf { it != before.name },
    birthMonth = birthMonth.takeIf { it != before.birthMonth }?.toString(),
    salaryCents = salary.cents.takeIf { it != before.salary.cents },
    contributionBp = contributionBp.takeIf { it != before.contributionBp },
    matchBp = matchBp.takeIf { it != before.matchBp },
    matchUpToBp = matchUpToBp.takeIf { it != before.matchUpToBp },
    pensionBp = pensionBp.takeIf { it != before.pensionBp },
    balanceCents = balance.cents.takeIf { it != before.balance.cents },
    stopWorkMonth = stopWorkMonth.takeIf { it != before.stopWorkMonth }?.toString(),
    withdrawalAge = withdrawalAge.takeIf { it != before.withdrawalAge },
    retirementYears = retirementYears.takeIf { it != before.retirementYears },
    contributionKind = contributionKind.takeIf { it != before.contributionKind }?.wire,
    contributionMonthlyCents = contributionMonthly.cents.takeIf { it != before.contributionMonthly.cents },
    matchKind = matchKind.takeIf { it != before.matchKind }?.wire,
    matchMonthlyCents = matchMonthly.cents.takeIf { it != before.matchMonthly.cents },
)

/** Every field (when nothing is cached to compare with). */
internal fun RetirementPersonDraft.toUpdateRequest() = toCreateRequest().let {
    com.qualityspend.shared.api.UpdateRetirementPersonRequest(
        it.name, it.birthMonth, it.salaryCents, it.contributionBp, it.matchBp, it.matchUpToBp, it.pensionBp,
        it.balanceCents, it.stopWorkMonth, it.withdrawalAge, it.retirementYears, it.contributionKind, it.contributionMonthlyCents,
        it.matchKind, it.matchMonthlyCents,
    )
}
