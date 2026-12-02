package com.qualityspend.shared.display

import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementChart
import com.qualityspend.shared.model.RetirementHousehold
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementParts
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementProjection
import com.qualityspend.shared.model.RetirementSettings
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.yearMonth
import kotlin.math.abs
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

    /** TalkBack for the balance button: "Matt's balance today $1,007,700.58, updated Nov 3, 2026. Update". */
    fun balanceDescription(p: RetirementPerson, zone: TimeZone): String =
        "${p.name}'s balance today ${p.balance.format()}, updated ${balanceUpdatedText(p, zone)}. Update"

    /** Today / Added / Growth with compact amounts; parts that are $0 (or less) are left out. */
    fun parts(parts: RetirementParts): List<RetirementPartDisplay> = listOf(
        RetirementPartDisplay(RetirementPartKind.Today, "Today", parts.today, compact(parts.today)),
        RetirementPartDisplay(RetirementPartKind.Added, "Added", parts.added, compact(parts.added)),
        RetirementPartDisplay(RetirementPartKind.Growth, "Growth", parts.growth, compact(parts.growth)),
    ).filter { it.amount.cents >= 50 }

    fun personCard(p: RetirementPerson, r: RetirementProjection, today: YearMonth, zone: TimeZone) = RetirementPersonCard(
        name = p.name,
        age = age(p, today).toString(),
        balance = p.balance.format(),
        balanceDescription = balanceDescription(p, zone),
        phaseCaption = phaseCaption(p, r, today),
        timelineDescription = timelineDescription(p, r, today),
        withdrawalLabel = Formatters.monthShort(r.withdrawalMonth),
        endLabel = Formatters.monthShort(r.endMonth),
        atWithdrawalLabel = atWithdrawalLabel(r),
        atWithdrawal = dollars(r.atWithdrawal),
        parts = parts(r.parts),
    )

    // ---------- Household ----------

    /** The read-only "Together" card (2 people only; null otherwise). */
    fun together(people: List<RetirementPerson>, h: RetirementHousehold): RetirementTogether? {
        if (people.size < 2) return null
        return RetirementTogether(
            balanceToday = h.balanceToday.format(),
            sumAtStarts = dollars(h.sumAtStarts),
            starts = people.zip(h.people).joinToString(" + ") { (p, r) -> "${p.name} ${Formatters.monthShort(r.withdrawalMonth)}" },
            parts = parts(h.parts),
        )
    }

    /** The dock: both income views, before and after tax. Null with nobody. */
    fun income(h: RetirementHousehold, settings: RetirementSettings): RetirementIncome? {
        val from = h.fullFrom ?: return null
        val tax = percent(settings.taxRateBp)
        return RetirementIncome(
            fromPrefix = "Per month from ${Formatters.monthShort(from)}, after",
            compactFromPrefix = "From ${Formatters.monthShort(from)}, after",
            taxLink = "$tax tax",
            taxLinkDescription = "$tax tax. Change tax rate",
            spendDownAfterTax = dollars(h.spendDown.afterTax),
            spendDownBeforeTax = "${dollars(h.spendDown.beforeTax)} before tax",
            keepPrincipalAfterTax = dollars(h.keepPrincipal.afterTax),
            keepPrincipalBeforeTax = "${dollars(h.keepPrincipal.beforeTax)} before tax",
            liveDescription = "Spend it down ${dollars(h.spendDown.afterTax)} a month after tax. Keep the principal ${dollars(h.keepPrincipal.afterTax)}.",
        )
    }

    /** "7% · 5%" (the dock's collapsed Returns row at 1.5× font). */
    fun returnsSummary(s: RetirementSettings): String = "${percent(s.roiBeforeBp)} · ${percent(s.roiAfterBp)}"

    // ---------- Overview ----------

    /** The Overview card: today's combined balance, then "$12,751/mo after tax starting in 2041". Null with nobody (set-up variant). */
    fun overview(r: Retirement, today: YearMonth): RetirementOverview? {
        if (r.people.isEmpty()) return null
        val h = RetirementMath.household(r.people, r.settings, today)
        val monthly = "${dollars(h.spendDown.afterTax)}/mo"
        val year = h.fullFrom!!.year
        return RetirementOverview(
            title = "Retirement savings today",
            balance = h.balanceToday.format(),
            monthly = monthly,
            rest = "after tax starting in $year",
            description = "Retirement savings today ${h.balanceToday.format()}. ${dollars(h.spendDown.afterTax)} a month after tax " +
                "starting in $year. Open Retirement",
        )
    }

    fun overview(r: Retirement, today: kotlinx.datetime.LocalDate): RetirementOverview? = overview(r, today.yearMonth)

    // ---------- Chart ----------

    /** "Together, peaks at $3.61M in Jul 2041" (one person: "Peaks at ..."). */
    fun chartReadout(c: RetirementChart, people: List<RetirementPerson>): String =
        "${if (people.size > 1) "Together, peaks" else "Peaks"} at ${compact(c.peak)} in ${Formatters.monthShort(c.peakMonth)}"

    /** While dragging: "2041 · Matt $2.39M · Kelly $1.26M · together $3.65M". */
    fun chartScrubReadout(c: RetirementChart, people: List<RetirementPerson>, year: Int): String {
        val k = c.years.indexOf(year).takeIf { it >= 0 } ?: return year.toString()
        val each = people.mapIndexed { i, p -> "${p.name} ${compact(c.values[i][k])}" }
        val together = if (people.size > 1) listOf("together ${compact(c.totals[k])}") else emptyList()
        return (listOf(year.toString()) + each + together).joinToString(" · ")
    }

    /** The chart's TalkBack summary. */
    fun chartDescription(c: RetirementChart, people: List<RetirementPerson>): String =
        "Stacked balance over time for ${people.joinToString(" and ") { it.name }}. Peaks at ${compact(c.peak)} in " +
            "${Formatters.monthShort(c.peakMonth)}, reaches \$0 by ${c.endYear}."

    /** "Show as table": Year, each person, Together (2 people). Rows: today's year, then every 5th year, then the last. */
    fun chartTable(c: RetirementChart, people: List<RetirementPerson>): RetirementTable {
        val start = c.years.first()
        val rows = mutableListOf<Int>()
        var y = start
        while (y <= c.endYear) {
            rows += y
            y = if (y == start) (y / 5 + 1) * 5 else y + 5
        }
        if (rows.last() != c.endYear) rows += c.endYear
        val two = people.size > 1
        return RetirementTable(
            header = listOf("Year") + people.map { it.name } + if (two) listOf("Together") else emptyList(),
            rows = rows.map { yr ->
                val k = c.years.indexOf(yr)
                listOf(yr.toString()) + people.indices.map { compact(c.values[it][k]) } + if (two) listOf(compact(c.totals[k])) else emptyList()
            },
        )
    }
}

enum class RetirementPartKind { Today, Added, Growth }

data class RetirementPartDisplay(val kind: RetirementPartKind, val label: String, val amount: Money, val text: String)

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
    val parts: List<RetirementPartDisplay>,
)

data class RetirementTogether(
    val balanceToday: String,
    val sumAtStarts: String,
    /** "Matt Sep 2039 + Kelly Jul 2041" */
    val starts: String,
    val parts: List<RetirementPartDisplay>,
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

data class RetirementTable(val header: List<String>, val rows: List<List<String>>)
