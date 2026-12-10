package com.qualityspend.shared.display

import com.qualityspend.shared.model.ContributionKind
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementChart
import com.qualityspend.shared.model.RetirementHousehold
import com.qualityspend.shared.model.RetirementInput
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementParts
import com.qualityspend.shared.model.RetirementPayForm
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementPersonDraft
import com.qualityspend.shared.model.RetirementProjection
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.asPerson
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.yearMonth
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Every string the Retirement screens and the Overview card show, from [RetirementMath]. "Today" is a month: the
 * math only counts months (as the sheet does).
 */
object RetirementDisplay {

    // ---------- Money ----------

    /** Whole dollars, rounded: "$12,751". Under 50¢ either way reads "$0". */
    fun dollars(m: Money): String {
        val d = (abs(m.cents) + 50) / 100
        return if (d == 0L) "$0" else Money.dollars(if (m.cents < 0) -d else d).formatShort()
    }

    /** Compact: "$3.61M", "$416K", "$950". */
    fun compact(m: Money): String {
        val c = abs(m.cents)
        val sign = if (m.cents < 0 && c >= 50) "-" else ""
        return when {
            c >= 100_000_000 -> {
                val hundredths = (c / 1_000_000.0).roundToLong() // hundredths of a million
                "$sign$${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}M"
            }
            c >= 100_000 -> "$sign$${(c / 100_000.0).roundToLong()}K"
            else -> sign + dollars(Money(c))
        }
    }

    /** "28%", "7.5%". */
    fun percent(bp: Int): String = percentText(bp.toLong())

    /** "4 yrs", "1 yr", "10 yrs 7 mo", "0 mo". */
    fun yearsMonths(years: Double): String {
        val m = kotlin.math.floor(years * 12 + 0.5).toLong()
        val a = m / 12
        val b = m % 12
        return listOfNotNull(
            a.takeIf { it > 0 }?.let { if (it == 1L) "1 yr" else "$it yrs" },
            b.takeIf { it > 0 }?.let { "$it mo" },
        ).joinToString(" ").ifEmpty { "0 mo" }
    }

    // ---------- Person ----------

    fun age(p: RetirementPerson, today: YearMonth): Int = RetirementMath.ageAt(p.birthMonth, today)

    /** "45 today" (the wizard's birth step). */
    fun ageTodayText(p: RetirementPerson, today: YearMonth): String = "${age(p, today)} today"

    /** "Works to Sep 2035 · waits 4 yrs · draws 40 yrs": all three phases in order, with the read-only stop date. */
    fun phaseCaption(p: RetirementPerson, r: RetirementProjection, today: YearMonth): String {
        val work = when {
            p.stopWorkMonth < today -> "Stopped ${Formatters.monthShort(p.stopWorkMonth)}"
            p.stopWorkMonth == today -> "Stops now"
            else -> "Works to ${Formatters.monthShort(p.stopWorkMonth)}"
        }
        val wait = if (r.yearsWaiting > 0.04) "waits ${yearsMonths(r.yearsWaiting)}" else "no wait"
        return "$work · $wait · draws ${p.retirementYears} yrs"
    }

    /** TalkBack for the display-only timeline. */
    fun timelineDescription(p: RetirementPerson, r: RetirementProjection, today: YearMonth): String {
        val work = if (p.stopWorkMonth < today) "stopped working" else "works until"
        return "${p.name}: $work ${Formatters.monthTitle(p.stopWorkMonth)}, withdrawals from ${Formatters.monthTitle(r.withdrawalMonth)} " +
            "at ${r.withdrawalStartAge}, money lasts until ${Formatters.monthTitle(r.endMonth)}."
    }

    /** "Stops at 56 in Jul 2037 · withdrawals start Jul 2041 at 60". */
    fun stopSummary(r: RetirementProjection): String =
        "Stops at ${r.stopAge} in ${Formatters.monthShort(r.stopMonth)} · withdrawals start ${Formatters.monthShort(r.withdrawalMonth)} at ${r.withdrawalStartAge}"

    /** "At withdrawals, Sep 2039". */
    fun atWithdrawalLabel(r: RetirementProjection): String = "At withdrawals, ${Formatters.monthShort(r.withdrawalMonth)}"

    /** "Nov 3, 2026": when the balance was last saved. */
    fun balanceUpdatedText(p: RetirementPerson, zone: TimeZone): String {
        val d = p.balanceUpdatedAt.toLocalDateTime(zone).date
        return "${Formatters.shortDate(d)}, ${d.year}"
    }

    /** TalkBack for the balance button: "Matt's balance today $1,007,700.58, updated Nov 3, 2026. Update" (Hidden: "… today hidden, …"). */
    fun balanceDescription(p: RetirementPerson, zone: TimeZone, visibility: AmountVisibility): String =
        "${p.name}'s balance today ${visibility.spoken { p.balance.format() }}, updated ${balanceUpdatedText(p, zone)}. Update"

    /** "Balance today" on the person card and the person settings row: "$1,007,700.58" or the mask. */
    fun balanceText(p: RetirementPerson, visibility: AmountVisibility): String = visibility.text { p.balance.format() }

    /** Today / Added / Growth with compact amounts; parts that are $0 (or less) are left out. */
    /** Hidden: the legend text is masked; [RetirementPartDisplay.amount] stays (it only sizes the bar, which stays). */
    fun parts(parts: RetirementParts, visibility: AmountVisibility): List<RetirementPartDisplay> = listOf(
        part(RetirementPartKind.Today, "Today", parts.today, visibility),
        part(RetirementPartKind.Added, "Added", parts.added, visibility),
        part(RetirementPartKind.Growth, "Growth", parts.growth, visibility),
    ).filter { it.amount.cents >= 50 }

    private fun part(kind: RetirementPartKind, label: String, m: Money, visibility: AmountVisibility) =
        RetirementPartDisplay(kind, label, m, visibility.text { compact(m) }, "$label ${visibility.spoken { compact(m) }}")

    fun personCard(p: RetirementPerson, r: RetirementProjection, today: YearMonth, zone: TimeZone, visibility: AmountVisibility) = RetirementPersonCard(
        name = p.name,
        age = age(p, today).toString(),
        balance = balanceText(p, visibility),
        balanceDescription = balanceDescription(p, zone, visibility),
        phaseCaption = phaseCaption(p, r, today),
        timelineDescription = timelineDescription(p, r, today),
        withdrawalLabel = Formatters.monthShort(r.withdrawalMonth),
        endLabel = Formatters.monthShort(r.endMonth),
        atWithdrawalLabel = atWithdrawalLabel(r),
        atWithdrawal = visibility.text { dollars(r.atWithdrawal) },
        atWithdrawalSpoken = "${atWithdrawalLabel(r)}, ${visibility.spoken { dollars(r.atWithdrawal) }}",
        parts = parts(r.parts, visibility),
    )

    // ---------- Editors (person settings and the Add person wizard) ----------

    /**
     * "$102,948 · 4%, employer 75% up to 4%" (", pension 3%"); "$182,199 · no contributions". Hidden (the settings row
     * only; the wizard's review is an editor and stays Shown): "$•••• · 4%, …".
     */
    fun payText(d: RetirementPersonDraft, visibility: AmountVisibility): String =
        "${visibility.text { dollars(d.salary) }} · ${contributionsText(d) { visibility.text(it) }}"

    /** What screen readers say for [payText]: "$102,948, 4%, employer 75% up to 4%" (Hidden: "hidden, 4%, …"). */
    fun paySpoken(d: RetirementPersonDraft, visibility: AmountVisibility): String =
        "${visibility.spoken { dollars(d.salary) }}, ${contributionsText(d) { visibility.spoken(it) }}"

    /** What screen readers say for [balanceText]: the balance, or "hidden". */
    fun balanceSpoken(p: RetirementPerson, visibility: AmountVisibility): String = visibility.spoken { p.balance.format() }

    /**
     * "4%" / "$500 a month" ([money] masks amounts when hidden), then the employer ("employer 75% up to 4%", only with
     * something put in; "employer $200 a month", which counts either way) and the pension.
     */
    private fun contributionsText(d: RetirementPersonDraft, money: (() -> String) -> String): String {
        fun monthly(m: Money) = m.takeIf { it.cents > 0 }?.let { "${money { it.formatShort() }} a month" }
        val putsIn = when (d.contributionKind) {
            ContributionKind.Percent -> d.contributionBp.takeIf { it > 0 }?.let { percent(it) }
            ContributionKind.Amount -> monthly(d.contributionMonthly)
        }
        val employer = when (d.matchKind) {
            ContributionKind.Percent -> putsIn?.let { "employer ${percent(d.matchBp)} up to ${percent(d.matchUpToBp)}" }
            ContributionKind.Amount -> monthly(d.matchMonthly)?.let { "employer $it" }
        }
        val pension = d.pensionBp.takeIf { it > 0 }?.let { "pension ${percent(it)}" }
        return listOfNotNull(putsIn, employer, pension).joinToString(", ").ifEmpty { "no contributions" }
    }

    /**
     * Whether the employer match fields take input: not while "Puts in" is 0% or $0 (blank counts as 0), since a match
     * of nothing adds nothing. While the contribution isn't valid yet ("abc") they stay on, and so does an employer's
     * monthly amount (it counts whatever the person puts in). (Web uses it; Android hasn't adopted it yet.)
     */
    fun payMatchApplies(form: RetirementPayForm): Boolean = form.matchKind == ContributionKind.Amount || when (form.contributionKind) {
        ContributionKind.Percent -> RetirementInput.parsePercent(form.contributionText, RetirementMath.PERCENT_MAX_BP) != 0
        ContributionKind.Amount -> RetirementInput.parseMonthly(form.contributionAmountText) != Money.ZERO
    }

    /** The live sum under the pay fields: "$7,206 a year goes in: $4,118 contribution + $3,088 match."; null while a field is wrong. */
    fun paySummary(form: RetirementPayForm): String? {
        val c = form.values()?.contribution ?: return null
        return when {
            c.total.cents < 50 -> "Nothing goes in while working."
            c.pension.cents >= 50 -> "${dollars(c.total)} a year goes in: ${dollars(c.you)} contribution + ${dollars(c.match)} match + ${dollars(c.pension)} pension."
            else -> "${dollars(c.total)} a year goes in: ${dollars(c.you)} contribution + ${dollars(c.match)} match."
        }
    }

    /** "Turns 60 in Jul 2041, before stopping work in Jul 2043. Move the stop date or start withdrawals at 62." */
    fun withdrawalFixText(p: RetirementPerson, fixAge: Int): String =
        "Turns ${p.withdrawalAge} in ${Formatters.monthShort(RetirementMath.turns(p.birthMonth, p.withdrawalAge))}, before stopping work in " +
            "${Formatters.monthShort(p.stopWorkMonth)}. Move the stop date or start withdrawals at $fixAge."

    /** "Start at 62". */
    fun withdrawalFixButton(fixAge: Int): String = "Start at $fixAge"

    /** The one-tap fix when withdrawals would start before a future stop month (birth editor, wizard step 4); null when none is needed. */
    fun withdrawalFix(p: RetirementPerson, today: YearMonth): RetirementWithdrawalFix? =
        RetirementInput.withdrawalFixAge(p, today)?.let { RetirementWithdrawalFix(withdrawalFixText(p, it), withdrawalFixButton(it), it) }

    /** "1 yr", "40 yrs" (the years chips and stepper). */
    fun yearsShort(n: Int): String = if (n == 1) "1 yr" else "$n yrs"

    /**
     * The snackbar after a tap-save editor closes: what changed, newest field first (withdrawal age, stop month, birth
     * month, years). "Kelly stops working Jul 2038".
     */
    fun visitMessage(name: String, before: RetirementPersonDraft, now: RetirementPersonDraft): String = when {
        now.withdrawalAge != before.withdrawalAge -> "$name's withdrawals now start at ${now.withdrawalAge}"
        now.stopWorkMonth != before.stopWorkMonth -> "$name stops working ${Formatters.monthShort(now.stopWorkMonth)}"
        now.birthMonth != before.birthMonth -> "$name's birth date is now ${Formatters.monthShort(now.birthMonth)}"
        else -> "$name's money now lasts ${now.retirementYears} years"
    }

    // ---------- Add person wizard ----------

    /** Step 4: "Stops at 56 in Jul 2037 · withdrawals start Jul 2041 at 60, 4 yrs later" (no "later" part without a wait). */
    fun wizardStopSummary(r: RetirementProjection): String =
        stopSummary(r) + if (r.yearsWaiting > 0.04) ", ${yearsMonths(r.yearsWaiting)} later" else ""

    /** The review: one value per step (the titles are the app's) and the projection at today's returns and tax. */
    fun review(d: RetirementPersonDraft, settings: RetirementSettings, today: YearMonth): RetirementReview {
        val p = d.asPerson()
        val r = RetirementMath.project(p, settings, today)
        return review(d, settings, r, RetirementMath.household(listOf(p), settings, today).spendDown.afterTax, today)
    }

    /**
     * The review worded from a projection worked out elsewhere: [r] is the draft's own and [monthly] its "spend it down"
     * income after tax on its own (the web gets both from `POST /v1/retirement/preview`).
     */
    fun review(d: RetirementPersonDraft, settings: RetirementSettings, r: RetirementProjection, monthly: Money, today: YearMonth): RetirementReview {
        val p = d.asPerson()
        val atWithdrawal = dollars(r.atWithdrawal)
        val perMonth = "${dollars(monthly)}/mo"
        return RetirementReview(
            nameAndBirth = "${p.name}, ${Formatters.monthShort(p.birthMonth)} (${age(p, today)})",
            pay = payText(d, AmountVisibility.Shown),
            balance = d.balance.format(),
            stop = "${Formatters.monthShort(d.stopWorkMonth)} · withdrawals ${Formatters.monthShort(r.withdrawalMonth)} at ${r.withdrawalStartAge}",
            years = if (d.retirementYears == 1) "1 year" else "${d.retirementYears} years",
            projection = "At ${percent(settings.roiBeforeBp)} / ${percent(settings.roiAfterBp)}: $atWithdrawal in " +
                "${Formatters.monthShort(r.withdrawalMonth)}, $perMonth after tax if spent down.",
            projectionEmphasis = listOf(atWithdrawal, perMonth),
        )
    }

    // ---------- Household ----------

    /** The read-only "Together" card (2 people only; null otherwise). */
    fun together(people: List<RetirementPerson>, h: RetirementHousehold, visibility: AmountVisibility): RetirementTogether? {
        if (people.size < 2) return null
        return RetirementTogether(
            balanceToday = visibility.text { h.balanceToday.format() },
            sumAtStarts = visibility.text { dollars(h.sumAtStarts) },
            balanceTodaySpoken = "Balance today, ${visibility.spoken { h.balanceToday.format() }}",
            sumAtStartsSpoken = "Sum at each start, ${people.zip(h.people).joinToString(" + ") { (p, r) -> "${p.name} ${Formatters.monthShort(r.withdrawalMonth)}" }}, " +
                visibility.spoken { dollars(h.sumAtStarts) },
            starts = people.zip(h.people).joinToString(" + ") { (p, r) -> "${p.name} ${Formatters.monthShort(r.withdrawalMonth)}" },
            parts = parts(h.parts, visibility),
        )
    }

    /**
     * The dock: both income views, before and after tax. Null with nobody. Hidden: the four amounts are masked and
     * [RetirementIncome.liveDescription] is "" (nothing to announce when a slider moves; the slider says its own value).
     */
    fun income(h: RetirementHousehold, settings: RetirementSettings, visibility: AmountVisibility): RetirementIncome? {
        val from = h.fullFrom ?: return null
        val tax = percent(settings.taxRateBp)
        return RetirementIncome(
            fromPrefix = "Per month from ${Formatters.monthShort(from)}, after",
            compactFromPrefix = "From ${Formatters.monthShort(from)}, after",
            taxLink = "$tax tax",
            taxLinkDescription = "$tax tax. Change tax rate",
            spendDownAfterTax = visibility.text { dollars(h.spendDown.afterTax) },
            spendDownBeforeTax = "${visibility.text { dollars(h.spendDown.beforeTax) }} before tax",
            keepPrincipalAfterTax = visibility.text { dollars(h.keepPrincipal.afterTax) },
            keepPrincipalBeforeTax = "${visibility.text { dollars(h.keepPrincipal.beforeTax) }} before tax",
            amountsDescription = "Spend it down ${visibility.spoken { dollars(h.spendDown.afterTax) }} a month after tax, " +
                "${visibility.spoken { dollars(h.spendDown.beforeTax) }} before tax. Keep the principal " +
                "${visibility.spoken { dollars(h.keepPrincipal.afterTax) }} a month after tax, ${visibility.spoken { dollars(h.keepPrincipal.beforeTax) }} before tax.",
            liveDescription = if (visibility.isHidden) "" else
                "Spend it down ${dollars(h.spendDown.afterTax)} a month after tax. Keep the principal ${dollars(h.keepPrincipal.afterTax)}.",
        )
    }

    /** "7% · 5%" (the dock's collapsed Returns row at 1.5× font). */
    fun returnsSummary(s: RetirementSettings): String = "${percent(s.roiBeforeBp)} · ${percent(s.roiAfterBp)}"

    // ---------- Overview ----------

    /** The Overview card: today's combined balance, then "$12,751/mo after tax starting in 2041". Null with nobody (set-up variant). */
    fun overview(r: Retirement, today: YearMonth, visibility: AmountVisibility): RetirementOverview? {
        if (r.people.isEmpty()) return null
        val h = r.household(today)
        val year = h.fullFrom!!.year
        if (visibility.isHidden) return RetirementOverview(
            title = "Retirement savings today",
            balance = HiddenAmounts.TEXT,
            monthly = HiddenAmounts.PER_MONTH,
            rest = "after tax starting in $year",
            description = "Retirement savings today ${HiddenAmounts.SPOKEN}, income ${HiddenAmounts.SPOKEN} a month after tax, " +
                "starting in $year. Open Retirement",
        )
        val monthly = "${dollars(h.spendDown.afterTax)}/mo"
        return RetirementOverview(
            title = "Retirement savings today",
            balance = h.balanceToday.format(),
            monthly = monthly,
            rest = "after tax starting in $year",
            description = "Retirement savings today ${h.balanceToday.format()}. ${dollars(h.spendDown.afterTax)} a month after tax " +
                "starting in $year. Open Retirement",
        )
    }

    fun overview(r: Retirement, today: kotlinx.datetime.LocalDate, visibility: AmountVisibility): RetirementOverview? =
        overview(r, today.yearMonth, visibility)

    // ---------- Chart ----------

    /** "Together, peaks at $3.61M in Jul 2041" (one person: "Peaks at ..."). */
    fun chartReadout(c: RetirementChart, people: List<RetirementPerson>, visibility: AmountVisibility): String =
        "${if (people.size > 1) "Together, peaks" else "Peaks"} at ${visibility.text { compact(c.peak) }} in ${Formatters.monthShort(c.peakMonth)}"

    /** What screen readers say for [chartReadout] (Hidden: "Together, peaks at hidden in Jul 2041"). */
    fun chartReadoutSpoken(c: RetirementChart, people: List<RetirementPerson>, visibility: AmountVisibility): String =
        "${if (people.size > 1) "Together, peaks" else "Peaks"} at ${visibility.spoken { compact(c.peak) }} in ${Formatters.monthShort(c.peakMonth)}"

    /** While dragging: "2041 · Matt $2.39M · Kelly $1.26M · together $3.65M". */
    fun chartScrubReadout(c: RetirementChart, people: List<RetirementPerson>, year: Int, visibility: AmountVisibility): String =
        scrub(c, people, year, " · ") { visibility.text(it) }

    /** What screen readers say for [chartScrubReadout]: "2041, Matt $2.39M, …" (Hidden: "2041, Matt hidden, …"). */
    fun chartScrubSpoken(c: RetirementChart, people: List<RetirementPerson>, year: Int, visibility: AmountVisibility): String =
        scrub(c, people, year, ", ") { visibility.spoken(it) }

    private inline fun scrub(c: RetirementChart, people: List<RetirementPerson>, year: Int, sep: String, amount: (() -> String) -> String): String {
        val k = c.years.indexOf(year).takeIf { it >= 0 } ?: return year.toString()
        val each = people.mapIndexed { i, p -> "${p.name} ${amount { compact(c.values[i][k]) }}" }
        val together = if (people.size > 1) listOf("together ${amount { compact(c.totals[k]) }}") else emptyList()
        return (listOf(year.toString()) + each + together).joinToString(sep)
    }

    /** The chart's TalkBack summary. Hidden: "Peaks at hidden in Jul 2041, runs out by 2080." */
    fun chartDescription(c: RetirementChart, people: List<RetirementPerson>, visibility: AmountVisibility): String =
        if (visibility.isHidden) "Stacked balance over time for ${people.joinToString(" and ") { it.name }}. Peaks at " +
            "${HiddenAmounts.SPOKEN} in ${Formatters.monthShort(c.peakMonth)}, runs out by ${c.endYear}."
        else "Stacked balance over time for ${people.joinToString(" and ") { it.name }}. Peaks at ${compact(c.peak)} in " +
            "${Formatters.monthShort(c.peakMonth)}, reaches \$0 by ${c.endYear}."

    /**
     * What the stacked chart draws: each person's band top at every whole year (everyone up to and including them), a
     * marker where each stops working (hollow; none when already stopped) and where withdrawals start (filled), on top of
     * their band, and the drag readout for each year.
     */
    fun chartSeries(c: RetirementChart, people: List<RetirementPerson>, visibility: AmountVisibility): RetirementChartSeries = RetirementChartSeries(
        tops = people.indices.map { i -> c.years.indices.map { k -> Money((0..i).sumOf { c.values[it][k].cents }) } },
        markers = people.indices.flatMap { i ->
            listOfNotNull(
                c.stopYears[i]?.let { y -> RetirementChartMarker(y, c.stackedAt(i, y), people[i].position, stop = true) },
                c.withdrawalYears[i].let { y -> RetirementChartMarker(y, c.stackedAt(i, y), people[i].position, stop = false) },
            )
        },
        scrubReadouts = c.years.map { chartScrubReadout(c, people, it, visibility) },
        scrubSpoken = c.years.map { chartScrubSpoken(c, people, it, visibility) },
    )

    /**
     * The chart's value axis: a round step that fits the peak in about 3 gridlines, the top a step above the peak (+5%),
     * labeled "$0", "$2M", "$0.5M", "$250K". Hidden: the same ticks (gridlines don't move) with "" labels.
     */
    fun chartValueAxis(c: RetirementChart, visibility: AmountVisibility): RetirementAxis = valueAxis(c.peak, visibility)

    /** [chartValueAxis] for any peak (the 529 projection chart uses the same axis). */
    internal fun valueAxis(peak: Money, visibility: AmountVisibility): RetirementAxis {
        val peakDollars = peak.cents / 100.0
        val step = AXIS_STEPS.firstOrNull { peakDollars / it <= 3.2 } ?: (ceil(peakDollars / 3.2 / 10_000_000) * 10_000_000).toLong()
        val top = max(step, ceil(peakDollars * 1.05 / step).toLong() * step)
        val ticks = (0..top / step).map { k -> Money.dollars(k * step).let { RetirementTick(it, if (visibility.isHidden) "" else axisLabel(k * step)) } }
        return RetirementAxis(Money.dollars(top), ticks)
    }

    /**
     * The year axis: today's year, then every 20th year (2040, 2060, …) up to the chart's end, skipping any closer than
     * [minGapYears] to today's (a wider gap at large text, so labels don't collide).
     */
    fun chartYearTicks(c: RetirementChart, minGapYears: Int = 10): List<Int> {
        val start = c.years.first()
        return listOf(start) + (((start / 20) + 1) * 20..c.endYear step 20).filter { it - start >= minGapYears }
    }

    private val AXIS_STEPS = listOf(10_000L, 25_000L, 50_000L, 100_000L, 250_000L, 500_000L, 1_000_000L, 2_000_000L, 5_000_000L)

    private fun axisLabel(dollars: Long): String = when {
        dollars == 0L -> "$0"
        dollars >= 250_000 -> "$" + percentText(dollars / 10_000).removeSuffix("%") + "M" // hundredths of a million read like basis points
        else -> "$${dollars / 1000}K"
    }

    /** "Show as table": Year, each person, Together (2 people); Hidden masks every cell but the year. Rows: today's year, then every 5th year, then the last. */
    fun chartTable(c: RetirementChart, people: List<RetirementPerson>, visibility: AmountVisibility): RetirementTable {
        val start = c.years.first()
        val rows = mutableListOf<Int>()
        var y = start
        while (y <= c.endYear) {
            rows += y
            y = if (y == start) (y / 5 + 1) * 5 else y + 5
        }
        if (rows.last() != c.endYear) rows += c.endYear
        val two = people.size > 1
        val header = listOf("Year") + people.map { it.name } + if (two) listOf("Together") else emptyList()
        fun cells(yr: Int, amount: (() -> String) -> String): List<String> {
            val k = c.years.indexOf(yr)
            return listOf(yr.toString()) + people.indices.map { i -> amount { compact(c.values[i][k]) } } +
                if (two) listOf(amount { compact(c.totals[k]) }) else emptyList()
        }
        return RetirementTable(
            header = header,
            rows = rows.map { yr -> cells(yr) { visibility.text(it) } },
            // "2041, Matt $2.39M, Kelly $1.26M, Together $3.65M" (Hidden: "… Matt hidden, …").
            spokenRows = rows.map { yr ->
                val spoken = cells(yr) { visibility.spoken(it) }
                (listOf(spoken.first()) + spoken.drop(1).mapIndexed { i, v -> "${header[i + 1]} $v" }).joinToString(", ")
            },
        )
    }
}

enum class RetirementPartKind { Today, Added, Growth }

/** [spoken]: what screen readers say for the legend item ("Growth $1.2M", Hidden: "Growth hidden"). */
data class RetirementPartDisplay(val kind: RetirementPartKind, val label: String, val amount: Money, val text: String, val spoken: String)

data class RetirementPersonCard(
    val name: String,
    /** "47" */
    val age: String,
    /** "$1,007,700.58" under "Balance today". */
    val balance: String,
    val balanceDescription: String,
    val phaseCaption: String,
    val timelineDescription: String,
    /** Timeline labels: "Sep 2039" (when it fits) and the end month. */
    val withdrawalLabel: String,
    val endLabel: String,
    val atWithdrawalLabel: String,
    val atWithdrawal: String,
    /** "At withdrawals, Sep 2039, $2,387,672" (Hidden: "…, hidden"). */
    val atWithdrawalSpoken: String,
    val parts: List<RetirementPartDisplay>,
)

/** Withdrawals would start before the stop month: the reason, "Start at 62" and the age it sets. */
data class RetirementWithdrawalFix(val text: String, val button: String, val age: Int)

/** The Add person wizard's review: a value per step, then the projection ([projectionEmphasis] are the bold parts). */
data class RetirementReview(
    /** "Kelly, Jul 1981 (45)" */
    val nameAndBirth: String,
    /** "$102,948 · 4%, employer 75% up to 4%" */
    val pay: String,
    /** "$416,672.81" */
    val balance: String,
    /** "Jul 2037 · withdrawals Jul 2041 at 60" */
    val stop: String,
    /** "40 years" */
    val years: String,
    /** "At 7% / 5%: $1,635,190 in Jul 2041, $5,066/mo after tax if spent down." */
    val projection: String,
    val projectionEmphasis: List<String>,
)

data class RetirementTogether(
    val balanceToday: String,
    val sumAtStarts: String,
    /** "Matt Sep 2039 + Kelly Jul 2041" */
    val starts: String,
    val parts: List<RetirementPartDisplay>,
    /** What screen readers say for each row ("Balance today, hidden"). */
    val balanceTodaySpoken: String,
    val sumAtStartsSpoken: String,
)

data class RetirementIncome(
    /** "Per month from Jul 2041, after" + [taxLink]. */
    val fromPrefix: String,
    /** The 1.5× font dock: "From Jul 2041, after" + [taxLink]. */
    val compactFromPrefix: String,
    val taxLink: String,
    val taxLinkDescription: String,
    val spendDownAfterTax: String,
    val spendDownBeforeTax: String,
    val keepPrincipalAfterTax: String,
    val keepPrincipalBeforeTax: String,
    /** Polite live region after a slider moves. */
    val liveDescription: String,
    /** The four amounts as screen readers say them on focus (Hidden: "Spend it down hidden a month after tax, …"). */
    val amountsDescription: String,
)

data class RetirementOverview(
    val title: String,
    val balance: String,
    /** Bold "$12,751/mo", then [rest]. */
    val monthly: String,
    val rest: String,
    val description: String,
) {
    val line: String get() = "$monthly $rest"
}

/** [tops]: [person][yearIndex]; [scrubReadouts]: by year index. */
data class RetirementChartSeries(
    val tops: List<List<Money>>,
    val markers: List<RetirementChartMarker>,
    val scrubReadouts: List<String>,
    /** [scrubReadouts] as screen readers say them. */
    val scrubSpoken: List<String>,
) {
    /** [tops] in cents, for Swift (a list of Money has no element type there). */
    val topCents: List<List<Long>> get() = tops.map { band -> band.map { it.cents } }
}

/** A phase marker on a person's band ([position] = their color slot): [stop] = stops working, else withdrawals start. */
data class RetirementChartMarker(val year: Double, val value: Money, val position: Int, val stop: Boolean)

/** A value-axis gridline: where it sits and its label ("$2M"). */
data class RetirementTick(val value: Money, val label: String)

/** The chart's value axis: [max] is the top of the plot. */
data class RetirementAxis(val max: Money, val ticks: List<RetirementTick>)

/** [spokenRows]: each row as screen readers say it. */
data class RetirementTable(val header: List<String>, val rows: List<List<String>>, val spokenRows: List<String>)
