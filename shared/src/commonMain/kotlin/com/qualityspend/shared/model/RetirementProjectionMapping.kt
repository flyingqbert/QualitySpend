package com.qualityspend.shared.model

import com.qualityspend.shared.api.MonthlyIncomeDto
import com.qualityspend.shared.api.RetirementChartDto
import com.qualityspend.shared.api.RetirementPartsDto
import com.qualityspend.shared.api.RetirementPersonProjectionDto
import com.qualityspend.shared.api.RetirementPhaseDto
import com.qualityspend.shared.api.RetirementPointDto
import com.qualityspend.shared.api.RetirementProjectionDto
import kotlinx.datetime.YearMonth

// The server builds RetirementProjectionDto with projectionDto(); the apps read it back with toDomain(). Both sides
// run the same RetirementMath, so the round trip is exact.

/** GET /v1/retirement's projection for [people] at [settings] as of [today] (the user's month); null with nobody. */
fun RetirementMath.projectionDto(people: List<RetirementPerson>, settings: RetirementSettings, today: YearMonth): RetirementProjectionDto? {
    if (people.isEmpty()) return null
    val h = household(people, settings, today)
    val c = chart(people, settings, today)
    return RetirementProjectionDto(
        asOfMonth = today.toString(),
        people = h.people.map { it.toDto() },
        spendDownMonthly = h.spendDown.toDto(),
        keepPrincipalMonthly = h.keepPrincipal.toDto(),
        fullFromMonth = h.fullFrom?.toString(),
        balanceTodayCents = h.balanceToday.cents,
        sumAtStartsCents = h.sumAtStarts.cents,
        parts = h.parts.toDto(),
        chart = RetirementChartDto(
            series = c.series.map { s -> s.map { RetirementPointDto(it.year, it.balance.cents, it.phase.toDto()) } },
            years = c.years,
            valuesCents = c.values.map { v -> v.map { it.cents } },
            totalsCents = c.totals.map { it.cents },
            peakCents = c.peak.cents,
            peakMonth = c.peakMonth.toString(),
            endYear = c.endYear,
            stopYears = c.stopYears,
            withdrawalYears = c.withdrawalYears,
        ),
    )
}

/** The server's projection, tied to the inputs it was computed from ([people] in the response's order). */
internal fun RetirementProjectionDto.toDomain(settings: RetirementSettings, people: List<RetirementPerson>) = RetirementOutlook(
    asOf = YearMonth.parse(asOfMonth),
    settings = settings,
    people = people,
    household = RetirementHousehold(
        people = this.people.map { it.toDomain() },
        spendDown = spendDownMonthly.toDomain(),
        keepPrincipal = keepPrincipalMonthly.toDomain(),
        fullFrom = fullFromMonth?.let(YearMonth::parse),
        balanceToday = Money(balanceTodayCents),
        sumAtStarts = Money(sumAtStartsCents),
        parts = parts.toDomain(),
    ),
    chart = RetirementChart(
        series = chart.series.map { s -> s.map { RetirementPoint(it.year, Money(it.balanceCents), it.phase.toDomain()) } },
        years = chart.years,
        values = chart.valuesCents.map { v -> v.map(::Money) },
        totals = chart.totalsCents.map(::Money),
        peak = Money(chart.peakCents),
        peakMonth = YearMonth.parse(chart.peakMonth),
        endYear = chart.endYear,
        stopYears = chart.stopYears,
        withdrawalYears = chart.withdrawalYears,
    ),
)

private fun RetirementProjection.toDto() = RetirementPersonProjectionDto(
    personId = personId,
    yearsWorking = yearsWorking,
    yearsWaiting = yearsWaiting,
    retirementYears = retirementYears,
    stopMonth = stopMonth.toString(),
    withdrawalMonth = withdrawalMonth.toString(),
    endMonth = endMonth.toString(),
    stopAge = stopAge,
    withdrawalStartAge = withdrawalStartAge,
    endAge = endAge,
    yearlyContributionCents = yearlyContribution.cents,
    atStopWorkCents = atStopWork.cents,
    atWithdrawalCents = atWithdrawal.cents,
    parts = parts.toDto(),
    spendDownYearlyCents = spendDownYearly.cents,
    keepPrincipalYearlyCents = keepPrincipalYearly.cents,
    withdrawalStartYear = withdrawalStartYear,
)

private fun RetirementPersonProjectionDto.toDomain() = RetirementProjection(
    personId = personId,
    yearsWorking = yearsWorking,
    yearsWaiting = yearsWaiting,
    retirementYears = retirementYears,
    stopMonth = YearMonth.parse(stopMonth),
    withdrawalMonth = YearMonth.parse(withdrawalMonth),
    endMonth = YearMonth.parse(endMonth),
    stopAge = stopAge,
    withdrawalStartAge = withdrawalStartAge,
    endAge = endAge,
    yearlyContribution = Money(yearlyContributionCents),
    atStopWork = Money(atStopWorkCents),
    atWithdrawal = Money(atWithdrawalCents),
    parts = parts.toDomain(),
    spendDownYearly = Money(spendDownYearlyCents),
    keepPrincipalYearly = Money(keepPrincipalYearlyCents),
    withdrawalStartYear = withdrawalStartYear,
)

private fun MonthlyIncome.toDto() = MonthlyIncomeDto(beforeTax.cents, afterTax.cents)
private fun MonthlyIncomeDto.toDomain() = MonthlyIncome(Money(beforeTaxCents), Money(afterTaxCents))
private fun RetirementParts.toDto() = RetirementPartsDto(today.cents, added.cents, growth.cents)
private fun RetirementPartsDto.toDomain() = RetirementParts(Money(todayCents), Money(addedCents), Money(growthCents))

private fun RetirementPhase.toDto() = when (this) {
    RetirementPhase.Working -> RetirementPhaseDto.Working
    RetirementPhase.Waiting -> RetirementPhaseDto.Waiting
    RetirementPhase.Drawing -> RetirementPhaseDto.Drawing
}

private fun RetirementPhaseDto.toDomain() = when (this) {
    RetirementPhaseDto.Working -> RetirementPhase.Working
    RetirementPhaseDto.Waiting -> RetirementPhase.Waiting
    RetirementPhaseDto.Drawing -> RetirementPhase.Drawing
}
