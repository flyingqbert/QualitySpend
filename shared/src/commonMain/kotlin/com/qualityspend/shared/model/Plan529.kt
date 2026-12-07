package com.qualityspend.shared.model

import kotlinx.datetime.Month
import kotlinx.datetime.YearMonth
import kotlin.math.max
import kotlin.math.roundToLong

/** A 529 account's saved projection inputs (design/529-projection/projection.md §7). Independent of the wire DTO. */
data class Plan529(
    val growthBp: Int,
    val monthlyContributionCents: Long,
    val drawStartMonth: YearMonth,
    val drawYears: Int,
) {
    val monthlyContribution: Money get() = Money(monthlyContributionCents)
}

enum class Plan529Phase { Growing, Drawing, Ended }

/** One chart point: [month] is a [YearMonth] index (year × 12 + month − 1). */
data class Plan529Point(val month: Int, val balance: Money)

/** A table row: one calendar year's contributions, draws and the balance at its end (or after the last draw). */
data class Plan529Year(val year: Int, val added: Money, val drawn: Money, val endBalance: Money)

/**
 * The simulation from today's balance. [points] start at today (the balance before anything this month) and each draw
 * month has two points, before and after its draw, so draws drop straight down, the peak sits on the line at the first
 * draw and the series ends at the last draw month at exactly $0.
 */
data class Plan529Projection(
    val phase: Plan529Phase,
    /** The balance projections start from (a negative balance projects from $0). */
    val balanceToday: Money,
    /** Growing only: the balance at the start of the draw start month, before its draw. */
    val peak: Money?,
    val peakMonth: YearMonth?,
    /** The even draw (every draw but the last); null once Ended. */
    val yearlyDraw: Money?,
    val drawsLeft: Int,
    val firstDrawMonth: YearMonth?,
    val lastDrawMonth: YearMonth,
    /** The last draw: the whole remaining balance, so it can differ from [yearlyDraw] by a few cents. */
    val lastDraw: Money?,
    val points: List<Plan529Point>,
    val years: List<Plan529Year>,
)

/** Why a plan can't be saved: [field] is the request field the server names in its 400. */
data class Plan529Problem(val field: String, val message: String)

/**
 * The single source of the 529 projection math and its limits (§7.1); Android, iOS, the backend's validation and the
 * web port (web/src/display/plan529.ts) all follow it, pinned by web/test/golden/plan529.json.
 *
 * Only +, −, ×, ÷ on Doubles (no `pow`): those are exactly rounded IEEE operations on every platform, so JS and the JVM
 * agree to the cent.
 */
object Plan529Math {
    const val GROWTH_MAX_BP = 1200
    const val GROWTH_STEP_BP = 50
    const val DEFAULT_GROWTH_BP = 600
    const val DRAW_YEARS_MIN = 1
    const val DRAW_YEARS_MAX = 10
    const val DEFAULT_DRAW_YEARS = 4
    /** $100,000 a month. */
    const val CONTRIBUTION_MAX_CENTS = 10_000_000L
    const val RANGE_MONTHS_BEFORE = 120
    const val RANGE_MONTHS_AFTER = 480
    /** The server allows one more month each side, for a device across a month boundary from it. */
    const val SERVER_SLACK_MONTHS = 1
    const val EXAMPLE_YEARS_AHEAD = 10
    val EXAMPLE_MONTH = Month.AUGUST

    const val FIELD_GROWTH = "growthBp"
    const val FIELD_CONTRIBUTION = "monthlyContributionCents"
    const val FIELD_DRAW_YEARS = "drawYears"
    const val FIELD_DRAW_START = "drawStartMonth"

    const val GROWTH_PROBLEM = "Growth must be 0% to 12% in 0.5% steps."
    const val CONTRIBUTION_PROBLEM = "Monthly amount must be \$0 to \$100,000."
    const val DRAW_YEARS_PROBLEM = "Years of draws must be 1 to 10."
    const val DRAW_START_FORMAT_PROBLEM = "Draw start must be a month like 2031-08."
    const val DRAW_START_RANGE_PROBLEM = "Draw start must be within 10 years before and 40 years after this month."

    /** Months the draw start editor offers: 10 years back (a plan already paying out) to 40 ahead. */
    fun drawStartRange(today: YearMonth, slackMonths: Int = 0): ClosedRange<YearMonth> =
        monthAt(today.index - RANGE_MONTHS_BEFORE - slackMonths)..monthAt(today.index + RANGE_MONTHS_AFTER + slackMonths)

    /** Before setup: August, 10 years after this month's year. */
    fun exampleDrawStart(today: YearMonth): YearMonth = YearMonth(today.year + EXAMPLE_YEARS_AHEAD, EXAMPLE_MONTH)

    /** What first setup saves: the defaults with the picked month. */
    fun defaultPlan(drawStart: YearMonth) = Plan529(DEFAULT_GROWTH_BP, 0, drawStart, DEFAULT_DRAW_YEARS)

    /** The example shown before setup. */
    fun example(today: YearMonth) = defaultPlan(exampleDrawStart(today))

    /** "2031-08" → August 2031; null unless exactly YYYY-MM with a real month. */
    fun parseMonth(text: String): YearMonth? {
        val m = Regex("""^(\d{4})-(0[1-9]|1[0-2])$""").matchEntire(text) ?: return null
        return YearMonth(m.groupValues[1].toInt(), m.groupValues[2].toInt())
    }

    /** The apps' check before saving; delegates to the raw overload, so both always agree. */
    fun problem(plan: Plan529, today: YearMonth, slackMonths: Int = 0): Plan529Problem? =
        problem(plan.growthBp, plan.monthlyContributionCents, plan.drawStartMonth.toString(), plan.drawYears, today, slackMonths)

    /**
     * **Stable entry point: the backend validates `PATCH /v1/accounts/{id}`'s `plan529` with this overload** (raw request
     * fields, so a malformed month is a problem rather than a parse failure; it passes [SERVER_SLACK_MONTHS]). Keep the
     * signature; the first problem wins, in the order growth, monthly amount, years, draw start format, draw start range.
     */
    fun problem(growthBp: Int, monthlyContributionCents: Long, drawStartMonth: String, drawYears: Int, today: YearMonth, slackMonths: Int = 0): Plan529Problem? {
        if (growthBp !in 0..GROWTH_MAX_BP || growthBp % GROWTH_STEP_BP != 0) return Plan529Problem(FIELD_GROWTH, GROWTH_PROBLEM)
        if (monthlyContributionCents !in 0..CONTRIBUTION_MAX_CENTS) return Plan529Problem(FIELD_CONTRIBUTION, CONTRIBUTION_PROBLEM)
        if (drawYears !in DRAW_YEARS_MIN..DRAW_YEARS_MAX) return Plan529Problem(FIELD_DRAW_YEARS, DRAW_YEARS_PROBLEM)
        val start = parseMonth(drawStartMonth) ?: return Plan529Problem(FIELD_DRAW_START, DRAW_START_FORMAT_PROBLEM)
        if (start !in drawStartRange(today, slackMonths)) return Plan529Problem(FIELD_DRAW_START, DRAW_START_RANGE_PROBLEM)
        return null
    }

    fun lastDrawMonth(plan: Plan529): YearMonth = monthAt(plan.drawStartMonth.index + 12 * (plan.drawYears - 1))

    fun phase(plan: Plan529, today: YearMonth): Plan529Phase = when {
        today > lastDrawMonth(plan) -> Plan529Phase.Ended
        today >= plan.drawStartMonth -> Plan529Phase.Drawing
        else -> Plan529Phase.Growing
    }

    /** (1 + g)^(1/12) by Newton's method in plain arithmetic, so every platform gets the same bits. */
    internal fun monthlyFactor(growthBp: Int): Double {
        if (growthBp == 0) return 1.0
        val a = 1 + growthBp / 10_000.0
        var q = 1 + (a - 1) / 12
        repeat(8) {
            var q11 = 1.0
            repeat(11) { q11 *= q }
            q -= (q11 * q - a) / (12 * q11)
        }
        return q
    }

    /** The annuity-due draw that takes [balance] to $0 over [n] yearly draws, the first one now, half-up cents. */
    internal fun evenDraw(balance: Double, growthBp: Int, n: Int): Long {
        val rate = growthBp / 10_000.0
        if (rate == 0.0) return (balance / n).roundToLong()
        var grown = 1.0
        repeat(n) { grown *= 1 + rate }
        return (balance * rate / ((1 - 1 / grown) * (1 + rate))).roundToLong()
    }

    /** Null without a balance (nothing to project from). */
    fun project(plan: Plan529, balance: Money?, today: YearMonth): Plan529Projection? {
        if (balance == null) return null
        val t = today.index
        val s = plan.drawStartMonth.index
        val l = lastDrawMonth(plan).index
        val start = max(0L, balance.cents)
        val phase = phase(plan, today)
        if (phase == Plan529Phase.Ended) return Plan529Projection(
            phase, Money(start), null, null, null, 0, null, monthAt(l), null, emptyList(), emptyList(),
        )
        val q = monthlyFactor(plan.growthBp)
        val c = plan.monthlyContributionCents.toDouble()
        // The next draw: the start month, or (already drawing) this month if it's a draw month, else the next one.
        val first = if (t <= s) s else s + 12 * ((t - s + 11) / 12)
        val n = (l - first) / 12 + 1

        var b = start.toDouble()
        var draw = 0L
        var peak: Double? = null
        var lastDraw = 0L
        val points = ArrayList<Plan529Point>()
        val years = ArrayList<Plan529Year>()
        var yearAdded = 0L
        var yearDrawn = 0L
        for (m in t..l) {
            points += Plan529Point(m, Money(b.roundToLong()))
            if (m == first) {
                if (phase == Plan529Phase.Growing) peak = b
                draw = evenDraw(b, plan.growthBp, n)
            }
            if (m >= first && (m - first) % 12 == 0) {
                val d = if (m == l) b.roundToLong() else draw
                if (m == l) { b = 0.0; lastDraw = d } else b -= d
                yearDrawn += d
                points += Plan529Point(m, Money(b.roundToLong()))
            }
            b *= q
            if (m < s) { b += c; yearAdded += plan.monthlyContributionCents }
            if (m == l || m.mod(12) == 11) {
                years += Plan529Year(m.floorDiv(12), Money(yearAdded), Money(yearDrawn), Money(if (m == l) 0 else b.roundToLong()))
                yearAdded = 0
                yearDrawn = 0
            }
        }
        return Plan529Projection(
            phase = phase,
            balanceToday = Money(start),
            peak = peak?.let { Money(it.roundToLong()) },
            peakMonth = if (peak != null) plan.drawStartMonth else null,
            yearlyDraw = Money(if (n == 1) lastDraw else draw),
            drawsLeft = n,
            firstDrawMonth = monthAt(first),
            lastDrawMonth = monthAt(l),
            lastDraw = Money(lastDraw),
            points = points,
            years = years,
        )
    }
}

/** The contribution field's parse: [cents] when it can save, else [error] (§2.2 copy). */
data class Plan529Parsed(val cents: Long?, val error: String?)

object Plan529Input {
    const val FORMAT_PROBLEM = "Enter an amount like 250 or 250.00."
    const val MAX_PROBLEM = "Enter an amount up to \$100,000."

    /** "1,250.50" → 125050; blank is $0; negative, letters or 3 decimals are the format error; over $100,000 the max one. */
    fun parseContribution(text: String): Plan529Parsed {
        if (text.isBlank()) return Plan529Parsed(0, null)
        val m = RetirementInput.parseAmount(text)
            ?: return if (Money.parse(text)?.let { it.cents > 0 } == true) Plan529Parsed(null, MAX_PROBLEM) else Plan529Parsed(null, FORMAT_PROBLEM)
        return if (m.cents > Plan529Math.CONTRIBUTION_MAX_CENTS) Plan529Parsed(null, MAX_PROBLEM) else Plan529Parsed(m.cents, null)
    }

    /** The field's text for a saved amount: "" for $0 (the placeholder says 0), "250", "1,250.50". */
    fun contributionText(cents: Long): String = if (cents == 0L) "" else RetirementInput.amountText(Money(cents))
}
