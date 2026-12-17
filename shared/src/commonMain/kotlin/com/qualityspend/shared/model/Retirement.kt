package com.qualityspend.shared.model

import kotlin.experimental.ExperimentalObjCName
import kotlin.native.ObjCName
import kotlinx.datetime.YearMonth
import kotlinx.datetime.number
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Instant

// ---------- Domain ----------

/** Household-wide assumptions, in basis points (700 = 7%). */
data class RetirementSettings(
    val roiBeforeBp: Int = RetirementMath.DEFAULT_ROI_BEFORE_BP,
    val roiAfterBp: Int = RetirementMath.DEFAULT_ROI_AFTER_BP,
    val taxRateBp: Int = RetirementMath.DEFAULT_TAX_BP,
)

/**
 * How a contribution is typed (the person's own, and the employer's): a share, or a fixed amount each month. Monthly, not per paycheck:
 * the calculator only knows the yearly salary (no pay schedule), and a month is exact (× 12) without asking how often
 * someone is paid.
 */
enum class ContributionKind(val wire: String) {
    Percent("percent"),
    Amount("amount");

    companion object {
        fun parse(s: String) = entries.firstOrNull { it.wire == s } ?: Percent
    }
}

/** One person (at most [RetirementMath.MAX_PEOPLE]). Everything is typed in by hand. */
data class RetirementPerson(
    val id: String,
    /** 0 or 1: the order on screen and the chart color slot. */
    val position: Int,
    val name: String,
    val birthMonth: YearMonth,
    /** Yearly. */
    val salary: Money,
    /** What the person puts in, of salary (with [ContributionKind.Percent]; kept while [contributionKind] is Amount). */
    val contributionBp: Int,
    /** What the employer adds, of what the person puts in (10000 = dollar for dollar)... */
    val matchBp: Int,
    /** ...on contributions up to this share of salary (with [matchKind] Percent; kept but unused while it's Amount). */
    val matchUpToBp: Int,
    val pensionBp: Int,
    /** All retirement accounts together, today. */
    val balance: Money,
    val balanceUpdatedAt: Instant,
    /** Stops working (may be in the past). */
    val stopWorkMonth: YearMonth,
    /** Withdrawals start the month the person turns this age (never before they stop working). */
    val withdrawalAge: Int,
    /** How many years the money must last. */
    val retirementYears: Int,
    /** Whether the person puts in [contributionBp] of salary or [contributionMonthly] each month. */
    val contributionKind: ContributionKind = ContributionKind.Percent,
    /** What the person puts in each month (with [ContributionKind.Amount]; kept while [contributionKind] is Percent). */
    val contributionMonthly: Money = Money.ZERO,
    /** Whether the employer adds [matchBp] of the contribution (capped at [matchUpToBp] of salary) or [matchMonthly] each month. */
    val matchKind: ContributionKind = ContributionKind.Percent,
    /** What the employer adds each month, whatever the person puts in (with [matchKind] Amount; kept while it's Percent). */
    val matchMonthly: Money = Money.ZERO,
    /** Typed, or synced from [accountIds] (Linked / Paused). [balance] and [balanceUpdatedAt] are the server's overlay. */
    val balanceSource: RetirementBalanceSource = RetirementBalanceSource.Typed,
    /** [balanceUpdatedAt] is Plaid's own as-of time ("Balance as of"), not when it synced. */
    val balanceAsOf: Boolean = false,
    /** Why a linked balance isn't syncing (with [RetirementBalanceSource.Paused]). */
    val paused: RetirementPaused? = null,
    /** The one-time note after a release (the person is Typed again). */
    val released: RetirementReleased? = null,
    /** The accounts that count toward [balance]. */
    val accountIds: List<String> = emptyList(),
    /**
     * When [balance] is synced data (Linked, Paused showing the synced total, or typed again at the last synced total
     * until a typed save): its snapshot time, which the projection grows it from. Null for a typed balance, which
     * counts as entered today (Matt, Dec 17 2026).
     */
    val growsFrom: Instant? = null,
    /**
     * Years from [growsFrom] to when the plan was read ([RetirementMath.growthYears]; 0 for typed or future-dated
     * balances). [RetirementMath] grows [balance] by this at the before-retirement return before projecting.
     */
    val growthYears: Double = 0.0,
) {
    /** The balance syncs, so it can't be typed (the server answers 409 `balance_linked`). */
    val isBalanceLinked: Boolean get() = balanceSource == RetirementBalanceSource.Linked
}

/** Every answer about a person, for create and edit (the wizard and person settings). */
data class RetirementPersonDraft(
    val name: String,
    val birthMonth: YearMonth,
    val salary: Money,
    val contributionBp: Int = 0,
    val matchBp: Int = 0,
    val matchUpToBp: Int = 0,
    val pensionBp: Int = 0,
    val balance: Money,
    val stopWorkMonth: YearMonth,
    val withdrawalAge: Int = RetirementMath.DEFAULT_WITHDRAWAL_AGE,
    val retirementYears: Int = RetirementMath.DEFAULT_RETIREMENT_YEARS,
    val contributionKind: ContributionKind = ContributionKind.Percent,
    val contributionMonthly: Money = Money.ZERO,
    val matchKind: ContributionKind = ContributionKind.Percent,
    val matchMonthly: Money = Money.ZERO,
    /**
     * Client-only (the Add person wizard): accounts ticked to sync. Create sends [balance] (their clamped sum), then one
     * link per id ([com.qualityspend.shared.repo.RetirementRepository.link]); never sent on create or edit itself.
     */
    val accountIds: List<String> = emptyList(),
)

fun RetirementPerson.toDraft() = RetirementPersonDraft(
    name, birthMonth, salary, contributionBp, matchBp, matchUpToBp, pensionBp, balance, stopWorkMonth, withdrawalAge, retirementYears,
    contributionKind, contributionMonthly, matchKind, matchMonthly,
)

/** This draft as a person not saved yet (the Add person wizard's projection): no id, balance dated [balanceUpdatedAt]. */
fun RetirementPersonDraft.asPerson(position: Int = 0, balanceUpdatedAt: Instant = Instant.DISTANT_PAST) = RetirementPerson(
    "", position, name.trim(), birthMonth, salary, contributionBp, matchBp, matchUpToBp, pensionBp, balance, balanceUpdatedAt,
    stopWorkMonth, withdrawalAge, retirementYears, contributionKind, contributionMonthly, matchKind, matchMonthly,
)

/** [draft] applied to this person (the repositories' optimistic copy). A new balance is stamped [now]. */
fun RetirementPerson.edited(draft: RetirementPersonDraft, now: Instant) = copy(
    name = draft.name.trim(),
    birthMonth = draft.birthMonth,
    salary = draft.salary,
    contributionBp = draft.contributionBp,
    matchBp = draft.matchBp,
    matchUpToBp = draft.matchUpToBp,
    pensionBp = draft.pensionBp,
    balance = draft.balance,
    balanceUpdatedAt = if (draft.balance != balance) now else balanceUpdatedAt,
    // A typed balance counts as entered today: no catch-up growth.
    growsFrom = if (draft.balance != balance) null else growsFrom,
    growthYears = if (draft.balance != balance) 0.0 else growthYears,
    // A typed balance clears the release note, as the server does.
    released = if (draft.balance != balance) null else released,
    stopWorkMonth = draft.stopWorkMonth,
    withdrawalAge = draft.withdrawalAge,
    retirementYears = draft.retirementYears,
    contributionKind = draft.contributionKind,
    contributionMonthly = draft.contributionMonthly,
    matchKind = draft.matchKind,
    matchMonthly = draft.matchMonthly,
)

data class Retirement(
    val settings: RetirementSettings = RetirementSettings(),
    /** By position. */
    val people: List<RetirementPerson> = emptyList(),
    /** The server's projection (GET /v1/retirement); null with nobody, or from a source that doesn't send one. */
    val outlook: RetirementOutlook? = null,
    /** Shown accounts that can count toward a person's balance (the server's list), retirement ones first. */
    val eligibleAccounts: List<RetirementAccount> = emptyList(),
) {
    val canAddPerson: Boolean get() = people.size < RetirementMath.MAX_PEOPLE
    fun person(id: String): RetirementPerson? = people.firstOrNull { it.id == id }

    /**
     * The household plan at [settings] as of [today]: the server's when it was computed from exactly these answers
     * (so every client shows the same numbers), else [RetirementMath] on the device, for an optimistic edit not yet
     * refreshed or a live preview (the returns sliders). Same math either way.
     */
    fun household(today: YearMonth, settings: RetirementSettings = this.settings): RetirementHousehold =
        outlookFor(settings, today)?.household ?: RetirementMath.household(people, settings, today)

    /** The balance-over-time chart, with the same server-first rule as [household]. */
    fun chart(today: YearMonth, settings: RetirementSettings = this.settings): RetirementChart =
        outlookFor(settings, today)?.chart ?: RetirementMath.chart(people, settings, today)

    private fun outlookFor(settings: RetirementSettings, today: YearMonth) =
        outlook?.takeIf { it.asOf == today && it.settings == settings && it.people == people }
}

/** The server's projection and the answers it was computed from (to tell when an edit has made it stale). */
data class RetirementOutlook(
    val asOf: YearMonth,
    val settings: RetirementSettings,
    val people: List<RetirementPerson>,
    val household: RetirementHousehold,
    val chart: RetirementChart,
)

enum class RetirementPhase { Working, Waiting, Drawing }

/** Where the money at withdrawals comes from. */
data class RetirementParts(val today: Money, val added: Money, val growth: Money)

data class RetirementContribution(val you: Money, val match: Money, val pension: Money, val total: Money)

/**
 * One person's plan. Phases: working (today → [stopMonth], grows at the return before retirement plus the yearly
 * contribution), waiting ([stopMonth] → [withdrawalMonth], still growing, nothing added), drawing ([retirementYears]
 * from [withdrawalMonth] at the return after retirement).
 */
data class RetirementProjection(
    val personId: String,
    val yearsWorking: Double,
    val yearsWaiting: Double,
    val retirementYears: Int,
    /** The stop month, or today's month when it's already past. */
    val stopMonth: YearMonth,
    val withdrawalMonth: YearMonth,
    /** When the money runs out spending it down ([withdrawalMonth] + [retirementYears]). */
    val endMonth: YearMonth,
    val stopAge: Int,
    /** Age when withdrawals start (above the withdrawal age when the stop month is later). */
    val withdrawalStartAge: Int,
    val endAge: Int,
    val yearlyContribution: Money,
    val atStopWork: Money,
    val atWithdrawal: Money,
    val parts: RetirementParts,
    /** "Spend it down": a level yearly amount that ends at $0 after [retirementYears]. */
    val spendDownYearly: Money,
    /** "Keep the principal": the yearly return only. */
    val keepPrincipalYearly: Money,
    /** Fractional calendar year withdrawals start (chart x position): today's year + working + waiting. */
    val withdrawalStartYear: Double,
) {
    /** Working + waiting + drawing, in years (the person-card timeline's length). */
    val span: Double get() = yearsWorking + yearsWaiting + retirementYears
}

data class MonthlyIncome(val beforeTax: Money, val afterTax: Money)

data class RetirementHousehold(
    val people: List<RetirementProjection>,
    val spendDown: MonthlyIncome,
    val keepPrincipal: MonthlyIncome,
    /** When the full household amount starts (everyone drawing); null with nobody. */
    val fullFrom: YearMonth?,
    /** "Together": everyone's balance today. */
    val balanceToday: Money,
    /** "Sum at each start": each person's amount on their own withdrawal month (a sum across dates, not a balance). */
    val sumAtStarts: Money,
    val parts: RetirementParts,
)

/** One point of a person's balance-over-time line (spend-it-down path). [year] is a fractional calendar year. */
data class RetirementPoint(val year: Double, val balance: Money, val phase: RetirementPhase)

/**
 * The stacked balance-over-time chart: per-person values at each whole calendar year from today's to [endYear],
 * their totals, and the exact peak (at one of the series' own points, e.g. a withdrawal start).
 */
data class RetirementChart(
    val series: List<List<RetirementPoint>>,
    val years: List<Int>,
    /** [values][person][yearIndex]. */
    val values: List<List<Money>>,
    val totals: List<Money>,
    val peak: Money,
    val peakMonth: YearMonth,
    val endYear: Int,
    /** Chart markers: where each person stops (null when already stopped) and starts drawing, as fractional years. */
    val stopYears: List<Double?>,
    val withdrawalYears: List<Double>,
) {
    /** Person [i]'s balance at fractional [year] (straight lines between the series' points; $0 after the last). */
    fun valueAt(i: Int, year: Double): Money = Money(RetirementMath.interp(series[i], year).roundToLong())
    /** The top of person [i]'s band in the stacked chart (everyone up to and including [i]). */
    fun stackedAt(i: Int, year: Double): Money = Money((0..i).sumOf { RetirementMath.interp(series[it], year) }.roundToLong())
}

// ---------- Math ----------

/**
 * A port of the reference calc.js, which reproduces Matt's "temp retirement" sheet to the cent. Works in Double
 * cents and returns [Money]. Month math is the sheet's: ((Y2-Y1)*12 + (M2-M1)) / 12, so only months count.
 */
object RetirementMath {
    const val MAX_PEOPLE = 2
    // NAME_MAX is a <limits.h> macro, so the ObjC header needs another name; Swift still sees NAME_MAX.
    @OptIn(ExperimentalObjCName::class)
    @ObjCName(name = "nameMaxLength", swiftName = "NAME_MAX")
    const val NAME_MAX = 40
    const val DEFAULT_ROI_BEFORE_BP = 700
    const val DEFAULT_ROI_AFTER_BP = 500
    const val DEFAULT_TAX_BP = 2800
    const val ROI_BEFORE_MAX_BP = 1500
    const val ROI_AFTER_MAX_BP = 1200
    const val TAX_MAX_BP = 9900
    /** Slider step: 0.5%. */
    const val ROI_STEP_BP = 50
    const val DEFAULT_WITHDRAWAL_AGE = 60
    const val DEFAULT_RETIREMENT_YEARS = 30
    const val WITHDRAWAL_AGE_MIN = 1
    const val WITHDRAWAL_AGE_MAX = 120
    const val RETIREMENT_YEARS_MAX = 80
    const val PERCENT_MAX_BP = 10_000
    const val MATCH_MAX_BP = 20_000
    /** $1B: salary and balance. */
    const val MAX_CENTS = 100_000_000_000L
    /** $10M a month: a fixed contribution. */
    const val MAX_MONTHLY_CENTS = 1_000_000_000L
    val MIN_BIRTH_MONTH = YearMonth(1900, 1)

    /**
     * Synced balances only: the years from [from] (their snapshot) to [now], on the exact elapsed time (days / 365); 0
     * when there's no date (typed) or it's in the future. A typed balance counts as entered today.
     *
     * A fixed 365-day year on purpose, leap years included: the rest of the projection works in calendar months and
     * whole or fractional years, and the catch-up spans days to weeks. A leap day changes the result by under 0.3% of
     * the catch-up growth itself (even a year-old snapshot at 7% is off by about 0.02% of the balance). Not worth a
     * calendar walk that every client would have to mirror.
     */
    fun growthYears(from: Instant?, now: Instant): Double {
        if (from == null || from >= now) return 0.0
        return (now - from).inWholeMilliseconds / (MILLIS_PER_DAY * DAYS_PER_YEAR)
    }

    /** [p]'s balance grown to now at the before-retirement return: balance × (1 + r)^[RetirementPerson.growthYears]. */
    fun startBalance(p: RetirementPerson, s: RetirementSettings): Double {
        val balance = p.balance.cents.toDouble()
        return if (p.growthYears <= 0.0) balance else balance * (1 + s.roiBeforeBp.rate).pow(p.growthYears)
    }

    private const val MILLIS_PER_DAY = 86_400_000.0
    private const val DAYS_PER_YEAR = 365.0

    /** Excel FV(rate, nper, -pmt, -pv): end of period, fractional years allowed (as in the sheet). */
    fun fv(rate: Double, years: Double, payment: Double, present: Double): Double {
        val g = (1 + rate).pow(years)
        return present * g + if (rate == 0.0) payment * years else payment * (g - 1) / rate
    }

    /** Excel PMT(rate, nper, -pv): the level yearly withdrawal that ends at $0. */
    fun pmt(rate: Double, years: Double, present: Double): Double = when {
        years <= 0 -> 0.0
        rate == 0.0 -> present / years
        else -> present * rate / (1 - (1 + rate).pow(-years))
    }

    /** The sheet's month math, in years (negative when [to] is before [from]). */
    fun yearsBetween(from: YearMonth, to: YearMonth): Double = (to.index - from.index) / 12.0

    /** Whole years old in [month]. */
    fun ageAt(birth: YearMonth, month: YearMonth): Int = (month.index - birth.index).floorDiv(12)

    /** The month the person turns [age]. */
    fun turns(birth: YearMonth, age: Int): YearMonth = YearMonth(birth.year + age, birth.month.number)

    /**
     * The youngest withdrawal age that doesn't start before [stop] (the "Start at 62" fix when withdrawals would land
     * before the stop month): the age the person turns in or after [stop].
     */
    fun earliestWithdrawalAge(birth: YearMonth, stop: YearMonth): Int = ceilDiv(stop.index - birth.index, 12)

    private fun ceilDiv(a: Int, b: Int): Int = -(-a).floorDiv(b)

    /**
     * Employer match is capped at what the person puts in: salary × min(contribution, matchUpTo) × match. A monthly
     * amount puts in 12 × that a year, and the match covers it up to matchUpTo of salary. An employer's monthly amount
     * adds 12 × that a year, whatever the person puts in (no cap).
     */
    fun yearlyContribution(p: RetirementPerson): RetirementContribution = yearlyContribution(p.toDraft())

    /** The same for typed answers not saved yet (the pay editor's and the wizard's live sum). */
    fun yearlyContribution(d: RetirementPersonDraft): RetirementContribution {
        val r = rawContribution(d)
        return RetirementContribution(r[0].money, r[1].money, r[2].money, (r[0] + r[1] + r[2]).money)
    }

    private fun rawContribution(d: RetirementPersonDraft): DoubleArray {
        val s = d.salary.cents.toDouble()
        val percentYou = d.contributionKind == ContributionKind.Percent
        // Percents exactly as the sheet computes them (to the cent).
        val you = if (percentYou) s * d.contributionBp.rate else d.contributionMonthly.cents * 12.0
        val match = when {
            d.matchKind == ContributionKind.Amount -> d.matchMonthly.cents * 12.0
            percentYou -> s * min(d.contributionBp, d.matchUpToBp).rate * d.matchBp.rate
            else -> min(you, s * d.matchUpToBp.rate) * d.matchBp.rate
        }
        return doubleArrayOf(you, match, s * d.pensionBp.rate)
    }

    fun project(p: RetirementPerson, settings: RetirementSettings, today: YearMonth): RetirementProjection =
        raw(p, settings, today).toProjection()

    fun household(people: List<RetirementPerson>, settings: RetirementSettings, today: YearMonth): RetirementHousehold {
        val rs = people.map { raw(it, settings, today) }
        val tax = settings.taxRateBp.rate
        fun monthly(yearly: Double) = MonthlyIncome((yearly / 12).money, (yearly * (1 - tax) / 12).money)
        return RetirementHousehold(
            people = rs.map { it.toProjection() },
            spendDown = monthly(rs.sumOf { it.spendDown }),
            keepPrincipal = monthly(rs.sumOf { it.keepPrincipal }),
            fullFrom = rs.maxOfOrNull { it.withdrawalMonth },
            balanceToday = Money(people.sumOf { it.balance.cents }),
            sumAtStarts = rs.sumOf { it.atWithdrawal }.money,
            parts = RetirementParts(
                Money(people.sumOf { it.balance.cents }),
                rs.sumOf { it.contributed }.money,
                rs.sumOf { it.growth }.money,
            ),
        )
    }

    /** Year-by-year balance for the chart (spend-it-down path); the last point is $0. */
    fun series(p: RetirementPerson, settings: RetirementSettings, today: YearMonth): List<RetirementPoint> =
        rawSeries(raw(p, settings, today), p, settings, today).map { (y, b, ph) -> RetirementPoint(y, b.money, ph) }

    fun chart(people: List<RetirementPerson>, settings: RetirementSettings, today: YearMonth): RetirementChart {
        val raws = people.map { raw(it, settings, today) }
        val series = people.mapIndexed { i, p -> rawSeries(raws[i], p, settings, today).map { (y, b, ph) -> RetirementPoint(y, b.money, ph) } }
        val start = today.year
        val end = ceil(series.maxOfOrNull { it.last().year } ?: start.toDouble()).toInt()
        val years = (start..end).toList()
        val values = series.map { s -> years.map { y -> Money(interp(s, y.toDouble()).roundToLong()) } }
        val totals = years.indices.map { k -> Money(values.sumOf { it[k].cents }) }
        // The stacked total is piecewise linear, so it peaks at one of the series' own points.
        var peak = 0.0
        var peakMonth = today
        series.forEachIndexed { i, s ->
            s.forEachIndexed { k, point ->
                val v = series.sumOf { interp(it, point.year) }
                if (v > peak) { peak = v; peakMonth = pointMonth(raws[i], s, k, today) }
            }
        }
        return RetirementChart(
            series = series,
            years = years,
            values = values,
            totals = totals,
            peak = peak.money,
            peakMonth = peakMonth,
            endYear = end,
            stopYears = raws.map { r -> if (r.yearsWorking > 0) start + r.yearsWorking else null },
            withdrawalYears = raws.map { it.withdrawalStartYear },
        )
    }

    // ---------- Validation (the server checks the same) ----------

    /** Why [d] can't be saved, as a sentence; null when it can. [today] bounds the birth month. */
    fun problem(d: RetirementPersonDraft, today: YearMonth): String? = when {
        RetirementInput.nameProblem(d.name) != null -> RetirementInput.nameProblem(d.name)
        d.birthMonth < MIN_BIRTH_MONTH || d.birthMonth > today -> "Check the birth date."
        d.salary.cents !in 0..MAX_CENTS -> "Check the salary."
        d.balance.cents !in 0..MAX_CENTS -> "Check the balance."
        d.contributionBp !in 0..PERCENT_MAX_BP || d.matchUpToBp !in 0..PERCENT_MAX_BP || d.pensionBp !in 0..PERCENT_MAX_BP ||
            d.matchBp !in 0..MATCH_MAX_BP -> "Check the contribution percentages."
        d.contributionMonthly.cents !in 0..MAX_MONTHLY_CENTS -> "Check the monthly contribution."
        d.matchMonthly.cents !in 0..MAX_MONTHLY_CENTS -> "Check the employer's monthly amount."
        d.stopWorkMonth < d.birthMonth || d.stopWorkMonth > turns(d.birthMonth, WITHDRAWAL_AGE_MAX) -> "Check the stop date."
        d.withdrawalAge !in WITHDRAWAL_AGE_MIN..WITHDRAWAL_AGE_MAX -> "Withdrawals can start at ages $WITHDRAWAL_AGE_MIN to $WITHDRAWAL_AGE_MAX."
        d.retirementYears !in 1..RETIREMENT_YEARS_MAX -> "The money can last 1 to $RETIREMENT_YEARS_MAX years."
        else -> null
    }

    fun problem(s: RetirementSettings): String? = when {
        s.roiBeforeBp !in 0..ROI_BEFORE_MAX_BP -> "Returns before retirement can be 0% to ${ROI_BEFORE_MAX_BP / 100}%."
        s.roiAfterBp !in 0..ROI_AFTER_MAX_BP -> "Returns after retirement can be 0% to ${ROI_AFTER_MAX_BP / 100}%."
        s.taxRateBp !in 0..TAX_MAX_BP -> "Tax can be 0% to ${TAX_MAX_BP / 100}%."
        else -> null
    }

    // ---------- internals ----------

    internal class Raw(
        val personId: String,
        val retirementYears: Int,
        val yearsWorking: Double,
        val yearsWaiting: Double,
        val stopMonth: YearMonth,
        val withdrawalMonth: YearMonth,
        val birth: YearMonth,
        val yearlyContribution: Double,
        val atStopWork: Double,
        val atWithdrawal: Double,
        val balance: Double,
        /** [balance] grown to now (synced balances; the same as [balance] for typed ones): what the math starts from. */
        val start: Double,
        val contributed: Double,
        val spendDown: Double,
        val keepPrincipal: Double,
        val withdrawalStartYear: Double,
    ) {
        val growth: Double get() = atWithdrawal - balance - contributed

        fun toProjection(): RetirementProjection {
            val end = monthAt(withdrawalMonth.index + retirementYears * 12)
            return RetirementProjection(
                personId = personId,
                yearsWorking = yearsWorking,
                yearsWaiting = yearsWaiting,
                retirementYears = retirementYears,
                stopMonth = stopMonth,
                withdrawalMonth = withdrawalMonth,
                endMonth = end,
                stopAge = ageAt(birth, stopMonth),
                withdrawalStartAge = ageAt(birth, withdrawalMonth),
                endAge = ageAt(birth, end),
                yearlyContribution = yearlyContribution.money,
                atStopWork = atStopWork.money,
                atWithdrawal = atWithdrawal.money,
                parts = RetirementParts(balance.money, contributed.money, growth.money),
                spendDownYearly = spendDown.money,
                keepPrincipalYearly = keepPrincipal.money,
                withdrawalStartYear = withdrawalStartYear,
            )
        }
    }

    internal fun raw(p: RetirementPerson, s: RetirementSettings, today: YearMonth): Raw {
        val before = s.roiBeforeBp.rate
        val after = s.roiAfterBp.rate
        val yearsWorking = max(0.0, yearsBetween(today, p.stopWorkMonth))
        // Withdrawals start the month they turn the withdrawal age, never before they stop working (or today).
        val stopped = maxOf(p.stopWorkMonth, today)
        val turns = turns(p.birthMonth, p.withdrawalAge)
        val withdrawal = maxOf(turns, stopped)
        val yearsWaiting = max(0.0, yearsBetween(stopped, turns))
        val c = rawContribution(p.toDraft()).sum()
        val balance = p.balance.cents.toDouble()
        val start = startBalance(p, s)
        val atStop = fv(before, yearsWorking, 0.0, start) + fv(before, yearsWorking, c, 0.0)
        val atWithdrawal = fv(before, yearsWaiting, 0.0, atStop)
        return Raw(
            personId = p.id,
            retirementYears = p.retirementYears,
            yearsWorking = yearsWorking,
            yearsWaiting = yearsWaiting,
            stopMonth = stopped,
            withdrawalMonth = withdrawal,
            birth = p.birthMonth,
            yearlyContribution = c,
            atStopWork = atStop,
            atWithdrawal = atWithdrawal,
            balance = balance,
            start = start,
            contributed = c * yearsWorking,
            spendDown = pmt(after, p.retirementYears.toDouble(), atWithdrawal),
            keepPrincipal = atWithdrawal * after,
            withdrawalStartYear = today.year + yearsWorking + yearsWaiting,
        )
    }

    private fun rawSeries(r: Raw, p: RetirementPerson, s: RetirementSettings, today: YearMonth): List<Triple<Double, Double, RetirementPhase>> {
        val before = s.roiBeforeBp.rate
        val after = s.roiAfterBp.rate
        val out = ArrayList<Triple<Double, Double, RetirementPhase>>()
        var y = today.year.toDouble()
        val w = r.yearsWorking
        val g = r.yearsWaiting
        out += Triple(y, r.start, RetirementPhase.Working)
        var t = 1
        while (t < w + g) {
            val working = t <= w
            val b = if (working) fv(before, t.toDouble(), r.yearlyContribution, r.start) else fv(before, t - w, 0.0, r.atStopWork)
            y += 1
            out += Triple(y, b, if (working) RetirementPhase.Working else RetirementPhase.Waiting)
            t++
        }
        out += Triple(round1(r.withdrawalStartYear), r.atWithdrawal, RetirementPhase.Waiting)
        var bal = r.atWithdrawal
        var yy = r.withdrawalStartYear
        repeat(p.retirementYears) {
            bal = max(0.0, bal * (1 + after) - r.spendDown)
            yy += 1
            out += Triple(round1(yy), bal, RetirementPhase.Drawing)
        }
        return out
    }

    /**
     * The exact month of series point [k]: yearly points sit on today's month, the withdrawal point and the drawing
     * points after it on the withdrawal month (point years are rounded to 0.1, so they can't be mapped back).
     */
    private fun pointMonth(r: Raw, s: List<RetirementPoint>, k: Int, today: YearMonth): YearMonth {
        val drawFrom = s.size - 1 - (s.count { it.phase == RetirementPhase.Drawing }) // the withdrawal point
        return if (k < drawFrom) monthAt(today.index + 12 * k) else monthAt(r.withdrawalMonth.index + 12 * (k - drawFrom))
    }

    internal fun interp(series: List<RetirementPoint>, year: Double): Double {
        if (series.isEmpty()) return 0.0
        if (year <= series[0].year) return series[0].balance.cents.toDouble()
        for (i in 1 until series.size) {
            val a = series[i - 1]
            val b = series[i]
            if (year <= b.year) {
                val ac = a.balance.cents.toDouble()
                return ac + (b.balance.cents - ac) * (year - a.year) / (b.year - a.year)
            }
        }
        return 0.0
    }

    /** JS Math.round(x * 10) / 10. */
    private fun round1(x: Double) = floor(x * 10 + 0.5) / 10

    private val Int.rate: Double get() = this / 10_000.0
    private val Double.money: Money get() = Money(roundToLong())
}

/** Months since year 0: the sheet's month math. */
internal val YearMonth.index: Int get() = year * 12 + month.number - 1

internal fun monthAt(index: Int): YearMonth = YearMonth(index.floorDiv(12), index.mod(12) + 1)
