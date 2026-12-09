package com.qualityspend.shared.display

import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Plan529
import com.qualityspend.shared.model.Plan529Input
import com.qualityspend.shared.model.Plan529Math
import com.qualityspend.shared.model.Plan529Phase
import com.qualityspend.shared.model.Plan529Projection
import com.qualityspend.shared.model.index
import com.qualityspend.shared.model.monthAt
import kotlinx.datetime.YearMonth
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Every string the 529 projection shows (design/529-projection/projection.md §3–§5), from [Plan529Math]. Hidden masks
 * amounts only: dates, years, growth and the chart's shape stay. Ported to web/src/display/plan529.ts.
 */
object Plan529Display {
    const val SECTION = "Projection"
    const val SETUP_BUTTON = "Pick when draws start"
    const val KEY_TODAY = "Today"
    const val KEY_DRAWS_START = "Draws start"
    const val TABLE_SHOW = "Table"
    const val TABLE_HIDE = "Hide table"
    const val TABLE_SHOW_SPOKEN = "Show as table"
    const val TABLE_HIDE_SPOKEN = "Hide table"
    const val NO_BALANCE = "The projection starts once the bank reports a balance."
    const val NOTHING_TO_DRAW = "Nothing to draw yet. Add money each month to see a payout."
    const val ENDED_ACTION = "Pick a new start"
    const val DRAW_START_LABEL = "Draws start"
    const val EDITOR_TITLE = "Draws start"
    const val YEARS_LABEL = "Years of draws"
    const val GROWTH_LABEL = "Growth"
    const val CONTRIBUTION_LABEL = "Added each month"
    const val CONTRIBUTION_SPOKEN = "Added each month, dollars"
    const val CONTRIBUTION_HELPER = "Until draws start. Leave empty if you don't add money."
    const val CONTRIBUTION_PLACEHOLDER = "0"
    const val EMPTY_CELL = "–"
    val TABLE_HEADER = listOf("Year", "Added", "Drawn", "End balance")

    // ---------- Money ----------

    /** Whole dollars: "$21,880". */
    fun dollars(m: Money): String = RetirementDisplay.dollars(m)

    /** Compact to a tenth of a thousand: "$84.2K", "$61.0K", "$950"; "$1.23M" from a million. */
    fun compact(m: Money): String {
        val c = abs(m.cents)
        if (c < 99_950) return RetirementDisplay.compact(m)
        val sign = if (m.cents < 0) "-" else ""
        val hundreds = (c / 10_000.0).roundToLong()
        if (hundreds < 10_000) return "$sign$${hundreds / 10}.${hundreds % 10}K"
        val hundredths = (c / 1_000_000.0).roundToLong() // of a million: "$999.95K" reads "$1.00M", not "$1000K"
        return "$sign$${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}M"
    }

    // ---------- The card ----------

    /**
     * The chart card and summary for [plan] (null: the example before setup). Ended comes first (it needs no balance),
     * then no balance, then the projection.
     */
    fun view(plan: Plan529?, balance: Money?, today: YearMonth, visibility: AmountVisibility): Plan529View {
        val example = plan == null
        val p = plan ?: Plan529Math.example(today)
        if (Plan529Math.phase(p, today) == Plan529Phase.Ended) return Plan529View(
            kind = Plan529ViewKind.Ended,
            example = example,
            message = "The last draw was in ${Formatters.monthShort(Plan529Math.lastDrawMonth(p))}.",
        )
        val r = Plan529Math.project(p, balance, today)
            ?: return Plan529View(Plan529ViewKind.NoBalance, example, message = NO_BALANCE)
        return Plan529View(
            kind = Plan529ViewKind.Projection,
            example = example,
            readout = readout(r, example) { visibility.text { compact(it) } },
            readoutSpoken = readout(r, example, spoken = true) { visibility.spoken { dollars(it) } },
            chart = chart(r, example, visibility),
            summary = summary(p, r, example, visibility),
            table = table(r, visibility),
        )
    }

    private fun nothingToDraw(r: Plan529Projection) = (r.yearlyDraw?.cents ?: 0) < 50

    private inline fun readout(r: Plan529Projection, example: Boolean, spoken: Boolean = false, amount: (Money) -> String): String {
        val month = { m: YearMonth -> if (spoken) Formatters.monthTitle(m) else Formatters.monthShort(m) }
        return if (r.peak != null) "${if (example) "Example: peaks" else "Peaks"} at ${amount(r.peak)} in ${month(r.peakMonth!!)}"
        else "${amount(r.balanceToday)} today"
    }

    private fun chart(r: Plan529Projection, example: Boolean, v: AmountVisibility): Plan529Chart {
        val pts = r.points
        val t = pts.first().month
        val l = pts.last().month
        val span = (l - t).coerceAtLeast(1)
        fun tick(x: Int) = Plan529Tick(x, x.floorDiv(12).toString())
        val ends = listOfNotNull(tick(t), if (l != t) tick(l) else null).distinctBy { it.label }
        // The draw start's year sits between the ends unless it would crowd one (15% of the width) or repeat its label.
        val middle = r.peakMonth?.index?.let { x ->
            tick(x).takeIf { x - t >= span * 0.15 && l - x >= span * 0.15 && ends.none { e -> e.label == it.label } }
        }
        val drawText = r.yearlyDraw?.let { dollars(it) }
        val start = if (example) "Example projection." else "Projected balance."
        val today = v.spoken { dollars(r.balanceToday) }
        // Hidden says no "$0" (as Retirement's "runs out by"), so a masked description never reads like an amount.
        val reach = "${if (v.isHidden) "running out" else "reaching \$0"} in ${Formatters.monthTitle(r.lastDrawMonth)}."
        val description = when {
            nothingToDraw(r) && r.peak != null -> "$start $today today, ${v.spoken { dollars(r.peak) }} by ${Formatters.monthTitle(r.peakMonth!!)}. Nothing to draw yet."
            nothingToDraw(r) -> "$start $today today. Nothing to draw yet."
            r.peak != null -> "$start $today today, grows to ${v.spoken { dollars(r.peak) }} by ${Formatters.monthTitle(r.peakMonth!!)}, " +
                "then pays ${v.spoken { drawText!! }} a year for ${years(r.drawsLeft)}, $reach"
            r.drawsLeft == 1 -> "$start $today today, pays ${v.spoken { dollars(r.lastDraw!!) }} in its last draw, $reach"
            else -> "$start $today today, pays ${v.spoken { drawText!! }} a year for the ${r.drawsLeft} draws left, $reach"
        }
        return Plan529Chart(
            x = pts.map { it.month },
            values = pts.map { it.balance },
            axis = RetirementDisplay.valueAxis(pts.maxOf { it.balance }, v),
            xTicks = listOfNotNull(ends.first(), middle) + ends.drop(1),
            xTicksLarge = ends,
            markers = listOfNotNull(
                Plan529Marker(t, r.balanceToday, filled = false),
                r.peak?.let { Plan529Marker(r.peakMonth!!.index, it, filled = true) },
            ),
            keys = listOfNotNull(KEY_TODAY, if (r.peak != null) KEY_DRAWS_START else null),
            scrubReadouts = pts.map { "${Formatters.monthShort(monthAt(it.month))} · ${v.text { compact(it.balance) }}" },
            scrubSpoken = pts.map { "${Formatters.monthTitle(monthAt(it.month))}, ${v.spoken { dollars(it.balance) }}" },
            description = description,
        )
    }

    private fun years(n: Int) = if (n == 1) "1 year" else "$n years"

    private fun summary(p: Plan529, r: Plan529Projection, example: Boolean, v: AmountVisibility): Plan529Summary {
        val basis = if (example) "Example with ${RetirementDisplay.percent(p.growthBp)} growth"
        else "Based on today's balance of ${v.text { dollars(r.balanceToday) }}"
        val basisSpoken = if (example) basis.replaceFirstChar { it.lowercase() }
        else "based on today's balance of ${v.spoken { dollars(r.balanceToday) }}"
        if (nothingToDraw(r)) return Plan529Summary(NOTHING_TO_DRAW, null, basis, "$NOTHING_TO_DRAW ${basisSpoken.replaceFirstChar { it.uppercase() }}.")
        val draw = r.yearlyDraw!!
        val first = r.firstDrawMonth!!
        val (detail, detailSpoken) = when {
            r.phase == Plan529Phase.Growing -> {
                val end = monthAt(first.index + 12 * r.drawsLeft - 1)
                "for ${years(r.drawsLeft)}, ${Formatters.monthShort(first)} – ${Formatters.monthShort(end)}" to
                    "for ${years(r.drawsLeft)}, ${Formatters.monthTitle(first)} to ${Formatters.monthTitle(end)}"
            }
            r.drawsLeft == 1 -> "for the last draw, in ${Formatters.monthShort(r.lastDrawMonth)}" to
                "for the last draw, in ${Formatters.monthTitle(r.lastDrawMonth)}"
            else -> "for the ${r.drawsLeft} draws left, last in ${Formatters.monthShort(r.lastDrawMonth)}" to
                "for the ${r.drawsLeft} draws left, last in ${Formatters.monthTitle(r.lastDrawMonth)}"
        }
        return Plan529Summary(
            headline = "${v.text { dollars(draw) }} a year",
            detail = detail,
            basis = basis,
            spoken = "${v.spoken { dollars(draw) }} a year $detailSpoken, $basisSpoken",
        )
    }

    private fun table(r: Plan529Projection, v: AmountVisibility): Plan529Table = Plan529Table(
        header = TABLE_HEADER,
        rows = r.years.map { y ->
            fun cell(m: Money, f: (Money) -> String) = if (m.isZero) EMPTY_CELL else v.text { f(m) }
            fun spoken(m: Money) = if (m.isZero) "none" else v.spoken { m.format() }
            Plan529TableRow(
                year = y.year.toString(),
                added = cell(y.added) { it.format() },
                drawn = cell(y.drawn) { it.format() },
                endBalance = v.text { y.endBalance.format() },
                addedCompact = cell(y.added, ::compact),
                drawnCompact = cell(y.drawn, ::compact),
                endBalanceCompact = v.text { compact(y.endBalance) },
                spoken = "${y.year}, added ${spoken(y.added)}, drawn ${spoken(y.drawn)}, end balance ${v.spoken { y.endBalance.format() }}",
            )
        },
    )

    // ---------- Inputs ----------

    /** The owner's controls' values and what screen readers say for them. */
    fun inputs(p: Plan529): Plan529Inputs = Plan529Inputs(
        drawStart = Formatters.monthShort(p.drawStartMonth),
        drawStartSpoken = "$DRAW_START_LABEL, ${Formatters.monthTitle(p.drawStartMonth)}",
        years = p.drawYears.toString(),
        yearsSpoken = years(p.drawYears),
        growth = RetirementDisplay.percent(p.growthBp),
        growthSpoken = "${RetirementDisplay.percent(p.growthBp)} a year growth",
        growthMin = RetirementDisplay.percent(0),
        growthMax = RetirementDisplay.percent(Plan529Math.GROWTH_MAX_BP),
        growthNote = "of ${RetirementDisplay.percent(Plan529Math.GROWTH_MAX_BP)}",
        contribution = Plan529Input.contributionText(p.monthlyContributionCents),
    )

    /** The member's read-only rows (label, value, spoken); the monthly amount is masked while Hidden. */
    fun memberValues(p: Plan529, visibility: AmountVisibility): List<Plan529ValueRow> {
        val added = p.monthlyContribution
        return listOf(
            Plan529ValueRow(DRAW_START_LABEL, Formatters.monthShort(p.drawStartMonth), "$DRAW_START_LABEL, ${Formatters.monthTitle(p.drawStartMonth)}"),
            Plan529ValueRow(YEARS_LABEL, p.drawYears.toString(), "$YEARS_LABEL, ${years(p.drawYears)}"),
            Plan529ValueRow(GROWTH_LABEL, "${RetirementDisplay.percent(p.growthBp)} a year", "$GROWTH_LABEL, ${RetirementDisplay.percent(p.growthBp)} a year"),
            Plan529ValueRow(CONTRIBUTION_LABEL, visibility.text { added.formatShort() }, "$CONTRIBUTION_LABEL, ${visibility.spoken { added.formatShort() }}"),
        )
    }

    // ---------- The section ----------

    /**
     * Which parts of an account's Projection section show, and the controls' values (projection.md §2–§3). Null unless
     * [isPlan529] (`Account.group == AccountGroup.Plans529`; a plan left on another kind of account is ignored).
     * [plan]: the saved one; [editable]: the family owner; [edits]: what's being changed on screen and not saved yet.
     * The chart and member rows come from [view] / [memberValues] with [Plan529Section.chartPlan] and the app's
     * Hide balances visibility.
     */
    fun section(isPlan529: Boolean, plan: Plan529?, editable: Boolean, ownerName: String?, today: YearMonth, edits: Plan529Edits = Plan529Edits()): Plan529Section? {
        if (!isPlan529) return null
        if (!editable && plan == null) {
            return Plan529Section(editable = false, saved = false, showView = false, chartPlan = null, notSavedText = notSavedMember(ownerName))
        }
        val chartPlan = plan?.let { p ->
            p.copy(
                growthBp = edits.growthDragBp ?: p.growthBp,
                // While an error shows, the chart shows the saved amount.
                monthlyContributionCents = edits.contributionText?.takeIf { edits.contributionError == null }
                    ?.let { Plan529Input.parseContribution(it).cents } ?: p.monthlyContributionCents,
            )
        }
        val inputs = if (editable) chartPlan?.let { inputs(it) } else null
        val example = Plan529Math.exampleDrawStart(today)
        val range = Plan529Math.drawStartRange(today)
        return Plan529Section(
            editable = editable,
            saved = plan != null,
            showView = true,
            chartPlan = chartPlan,
            showSetupButton = editable && plan == null,
            showMemberValues = !editable,
            memberNote = if (!editable) memberNote(ownerName) else null,
            inputs = inputs,
            growthBp = chartPlan?.growthBp ?: Plan529Math.DEFAULT_GROWTH_BP,
            canFewerYears = chartPlan != null && chartPlan.drawYears > Plan529Math.DRAW_YEARS_MIN,
            canMoreYears = chartPlan != null && chartPlan.drawYears < Plan529Math.DRAW_YEARS_MAX,
            contributionText = edits.contributionText ?: inputs?.contribution.orEmpty(),
            contributionError = edits.contributionError,
            editor = if (editable && edits.drawStartOpen) Plan529Editor(
                selected = plan?.drawStartMonth,
                initialYear = (plan?.drawStartMonth ?: example).year,
                hint = if (plan == null) example else null,
                rangeStart = range.start,
                rangeEnd = range.endInclusive,
            ) else null,
        )
    }

    /** "No projection yet. Matt can set one up on this account." */
    fun notSavedMember(ownerName: String?): String = "No projection yet. ${ownerName ?: "The family owner"} can set one up on this account."

    /** "Only Matt can change this plan." */
    fun memberNote(ownerName: String?): String = "Only ${ownerName ?: "the family owner"} can change this plan."
}

enum class Plan529ViewKind { Projection, NoBalance, Ended }

/**
 * The card: [Plan529ViewKind.Projection] fills [readout] through [table]; NoBalance and Ended fill [message] (Ended's
 * owner action is [Plan529Display.ENDED_ACTION]). [example]: no plan saved yet.
 */
data class Plan529View(
    val kind: Plan529ViewKind,
    val example: Boolean,
    val message: String? = null,
    val readout: String? = null,
    val readoutSpoken: String? = null,
    val chart: Plan529Chart? = null,
    val summary: Plan529Summary? = null,
    val table: Plan529Table? = null,
)

/** An x-axis label at month index [x]. */
data class Plan529Tick(val x: Int, val label: String)

/** "Today" (hollow) or "Draws start" ([filled]) at month index [x]. */
data class Plan529Marker(val x: Int, val value: Money, val filled: Boolean)

/** [x] are month indexes (a draw month appears twice: before and after its draw); readouts are by point index. */
data class Plan529Chart(
    val x: List<Int>,
    val values: List<Money>,
    val axis: RetirementAxis,
    val xTicks: List<Plan529Tick>,
    /** At 1.5× font: today's year and the last draw's only. */
    val xTicksLarge: List<Plan529Tick>,
    val markers: List<Plan529Marker>,
    val keys: List<String>,
    val scrubReadouts: List<String>,
    val scrubSpoken: List<String>,
    val description: String,
) {
    /** [values] in cents: Swift sees a list of `Money` (a value class) as opaque objects. */
    val valueCents: List<Long> get() = values.map { it.cents }
}

/** "$21,880 a year" / "for 4 years, Aug 2031 – Jul 2035" / "Based on today's balance of $32,410"; [spoken] is one stop. */
data class Plan529Summary(val headline: String, val detail: String?, val basis: String, val spoken: String)

data class Plan529Table(val header: List<String>, val rows: List<Plan529TableRow>)

/** Cells in cents ("–" for nothing); the compact ones for 1.5× font on narrow phones. */
data class Plan529TableRow(
    val year: String,
    val added: String,
    val drawn: String,
    val endBalance: String,
    val addedCompact: String,
    val drawnCompact: String,
    val endBalanceCompact: String,
    val spoken: String,
)

data class Plan529Inputs(
    val drawStart: String,
    val drawStartSpoken: String,
    val years: String,
    val yearsSpoken: String,
    val growth: String,
    val growthSpoken: String,
    val growthMin: String,
    val growthMax: String,
    val growthNote: String,
    /** The contribution field's text for the saved amount ("" for $0). */
    val contribution: String,
)

data class Plan529ValueRow(val label: String, val value: String, val spoken: String)

/** The section's unsaved, on-screen state: the slider being dragged, the amount as typed (null = the saved one), its error, the month grid open. */
data class Plan529Edits(
    val growthDragBp: Int? = null,
    val contributionText: String? = null,
    val contributionError: String? = null,
    val drawStartOpen: Boolean = false,
)

/**
 * [Plan529Display.section]. [showView]: the chart card (or its no-balance / ended message) and summary, drawn from
 * [chartPlan] (null = the example before setup); false for a member before setup, who reads [notSavedText].
 */
data class Plan529Section(
    val editable: Boolean,
    val saved: Boolean,
    val showView: Boolean,
    val chartPlan: Plan529?,
    val notSavedText: String? = null,
    val showSetupButton: Boolean = false,
    val showMemberValues: Boolean = false,
    val memberNote: String? = null,
    /** The owner's controls (saved plans only), with the slider's live value and a valid typed amount applied. */
    val inputs: Plan529Inputs? = null,
    val growthBp: Int = Plan529Math.DEFAULT_GROWTH_BP,
    val canFewerYears: Boolean = false,
    val canMoreYears: Boolean = false,
    /** The contribution field: what's typed, else the saved amount ("" for $0). */
    val contributionText: String = "",
    val contributionError: String? = null,
    /** The draw start month grid, while it's open. */
    val editor: Plan529Editor? = null,
)

/** The draw start grid: [selected] the saved month; before setup [hint] outlines the example month (not selected). */
data class Plan529Editor(val selected: YearMonth?, val initialYear: Int, val hint: YearMonth?, val rangeStart: YearMonth, val rangeEnd: YearMonth)
