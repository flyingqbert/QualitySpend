package com.qualityspend.shared.web

import com.qualityspend.shared.display.AmountVisibility
import com.qualityspend.shared.display.Plan529Chart
import com.qualityspend.shared.display.Plan529Display
import com.qualityspend.shared.display.Plan529Edits
import com.qualityspend.shared.display.Plan529Section
import com.qualityspend.shared.display.Plan529View
import com.qualityspend.shared.display.RetirementAxis
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Plan529
import com.qualityspend.shared.model.Plan529Input
import com.qualityspend.shared.model.Plan529Math
import com.qualityspend.shared.model.Plan529Projection
import kotlinx.datetime.YearMonth
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `web/test/golden/plan529.json`: the 529 projection's golden vectors (design/529-projection/projection.md §7.1,
 * G1–G16) with `Plan529Math`'s projection to the cent and `Plan529Display`'s words, Shown and Hidden, plus the
 * validation messages, the contribution field's parse and the compact amounts. web/src/display/plan529.ts must match.
 */
object Plan529Golden {
    fun files(): Map<String, String> = linkedMapOf("web/test/golden/plan529.json" to pretty(golden()))

    private class Vector(val id: String, val balance: Long?, val growthBp: Int, val contribution: Long, val today: YearMonth, val start: YearMonth?, val years: Int)

    private val dec26 = YearMonth(2026, 12)
    private val vectors = listOf(
        Vector("G1", 3_241_000, 600, 25_000, dec26, YearMonth(2031, 8), 4),
        Vector("G2", 1_000_000, 0, 0, dec26, YearMonth(2027, 9), 4),
        Vector("G3", 1_000_000, 0, 0, dec26, YearMonth(2027, 9), 3),
        Vector("G4", 2_500_000, 700, 0, dec26, YearMonth(2027, 8), 1),
        Vector("G5", 2_500_000, 600, 0, dec26, dec26, 4),
        Vector("G6", 3_000_000, 600, 25_000, dec26, YearMonth(2025, 9), 4),
        Vector("G7", 3_000_000, 600, 0, YearMonth(2026, 9), YearMonth(2025, 9), 4),
        Vector("G8", 800_000, 600, 0, YearMonth(2028, 9), YearMonth(2025, 9), 4),
        Vector("G9", 120_000, 600, 0, dec26, YearMonth(2020, 9), 4),
        Vector("G10", 0, 600, 0, dec26, YearMonth(2031, 8), 4),
        Vector("G11", 0, 600, 25_000, dec26, YearMonth(2031, 8), 4),
        Vector("G12", 100_000_000, 1200, 10_000_000, dec26, YearMonth(2066, 12), 10),
        Vector("G13", 3_241_000, 600, 25_000, YearMonth(2027, 1), YearMonth(2031, 8), 4),
        Vector("G14", null, 600, 0, dec26, YearMonth(2031, 8), 4),
        Vector("G15", 3_241_000, 600, 0, dec26, null, 4), // the example before setup
        // Extra edges: one draw already running, a negative balance, and G1 a day before draws start.
        Vector("E1", 2_000_000, 600, 0, YearMonth(2027, 3), YearMonth(2026, 9), 2),
        Vector("E2", -5_000, 600, 25_000, dec26, YearMonth(2028, 8), 2),
        Vector("E3", 3_241_000, 600, 25_000, YearMonth(2031, 7), YearMonth(2031, 8), 4),
    )

    private fun golden(): JsonElement = buildJsonObject {
        put("limits", buildJsonObject {
            put("GROWTH_MAX_BP", Plan529Math.GROWTH_MAX_BP)
            put("GROWTH_STEP_BP", Plan529Math.GROWTH_STEP_BP)
            put("DEFAULT_GROWTH_BP", Plan529Math.DEFAULT_GROWTH_BP)
            put("DRAW_YEARS_MIN", Plan529Math.DRAW_YEARS_MIN)
            put("DRAW_YEARS_MAX", Plan529Math.DRAW_YEARS_MAX)
            put("DEFAULT_DRAW_YEARS", Plan529Math.DEFAULT_DRAW_YEARS)
            put("CONTRIBUTION_MAX_CENTS", Plan529Math.CONTRIBUTION_MAX_CENTS)
            put("RANGE_MONTHS_BEFORE", Plan529Math.RANGE_MONTHS_BEFORE)
            put("RANGE_MONTHS_AFTER", Plan529Math.RANGE_MONTHS_AFTER)
            put("SERVER_SLACK_MONTHS", Plan529Math.SERVER_SLACK_MONTHS)
        })
        put("vectors", buildJsonArray {
            vectors.forEach { v ->
                val plan = v.start?.let { Plan529(v.growthBp, v.contribution, it, v.years) }
                val balance = v.balance?.let(::Money)
                val projected = plan ?: Plan529Math.example(v.today)
                add(buildJsonObject {
                    put("id", v.id)
                    put("today", v.today.toString())
                    put("balanceCents", v.balance)
                    put("plan", plan?.let(::planJson) ?: JsonNull)
                    put("phase", Plan529Math.phase(projected, v.today).name)
                    put("projection", Plan529Math.project(projected, balance, v.today)?.let(::projectionJson) ?: JsonNull)
                    put("shown", view(Plan529Display.view(plan, balance, v.today, AmountVisibility.Shown)))
                    put("hidden", masked(Plan529Display.view(plan, balance, v.today, AmountVisibility.Hidden)))
                    put("inputs", objectJson(Plan529Display.inputs(projected)))
                    put("memberShown", rows(projected, AmountVisibility.Shown))
                    put("memberHidden", rows(projected, AmountVisibility.Hidden))
                })
            }
        })
        put("problems", buildJsonArray {
            val ok = Plan529Math.defaultPlan(YearMonth(2031, 8))
            fun case(growth: Int = ok.growthBp, c: Long = ok.monthlyContributionCents, start: String = "2031-08", years: Int = ok.drawYears, slack: Int = 0) =
                add(buildJsonObject {
                    put("growthBp", growth); put("monthlyContributionCents", c); put("drawStartMonth", start); put("drawYears", years)
                    put("today", dec26.toString()); put("slackMonths", slack)
                    val p = Plan529Math.problem(growth, c, start, years, dec26, slack)
                    put("problem", p?.let { buildJsonObject { put("field", it.field); put("message", it.message) } } ?: JsonNull)
                })
            case()
            listOf(-50, 0, 650, 1200, 1250).forEach { case(growth = it) }
            listOf(-100L, 0L, 10_000_000L, 10_000_001L).forEach { case(c = it) }
            listOf(0, 1, 10, 11).forEach { case(years = it) }
            listOf("2016-11", "2016-12", "2066-12", "2067-01", "2066-13", "2031-8", "2031-00", "").forEach { case(start = it) }
            listOf("2016-10", "2016-11", "2067-01", "2067-02").forEach { case(start = it, slack = Plan529Math.SERVER_SLACK_MONTHS) }
            case(growth = 1250, c = -1, years = 11, start = "x") // the first problem wins
        })
        put("ranges", buildJsonArray {
            listOf(dec26, YearMonth(2027, 1), YearMonth(2030, 8)).forEach { t ->
                add(buildJsonObject {
                    put("today", t.toString())
                    val r = Plan529Math.drawStartRange(t)
                    put("start", r.start.toString()); put("end", r.endInclusive.toString())
                    val s = Plan529Math.drawStartRange(t, Plan529Math.SERVER_SLACK_MONTHS)
                    put("serverStart", s.start.toString()); put("serverEnd", s.endInclusive.toString())
                    put("example", Plan529Math.exampleDrawStart(t).toString())
                })
            }
        })
        put("contributions", buildJsonArray {
            listOf("", "   ", "0", "250", "250.00", "1,250.50", "$1,250.5", ".5", "250.005", "-1", "-0", "abc", "12a",
                "100000", "100,000.00", "100000.01", "5000000000", "99999999999999999999").forEach { text ->
                val p = Plan529Input.parseContribution(text)
                add(buildJsonObject { put("text", text); put("cents", p.cents); put("error", p.error) })
            }
        })
        put("contributionTexts", buildJsonArray {
            listOf(0L, 25_000L, 125_050L, 10_000_000L).forEach { c ->
                add(buildJsonObject { put("cents", c); put("text", Plan529Input.contributionText(c)) })
            }
        })
        put("compact", buildJsonArray {
            listOf(0L, 49L, 95_000L, 99_949L, 99_950L, 100_000L, 4_510_000L, 8_421_049L, 99_994_999L, 99_995_000L, 123_456_789L, -4_510_000L).forEach { c ->
                add(buildJsonObject { put("cents", c); put("text", Plan529Display.compact(Money(c))) })
            }
        })
        put("sections", buildJsonArray {
            val saved = Plan529(600, 25_000, YearMonth(2031, 8), 4)
            fun case(id: String, plan: Plan529?, editable: Boolean, owner: String? = "Matt", is529: Boolean = true, edits: Plan529Edits = Plan529Edits()) =
                add(buildJsonObject {
                    put("id", id)
                    put("isPlan529", is529)
                    put("plan", plan?.let(::planJson) ?: JsonNull)
                    put("editable", editable)
                    put("ownerName", owner)
                    put("today", dec26.toString())
                    put("edits", buildJsonObject {
                        put("growthDragBp", edits.growthDragBp); put("contributionText", edits.contributionText)
                        put("contributionError", edits.contributionError); put("drawStartOpen", edits.drawStartOpen)
                    })
                    put("section", Plan529Display.section(is529, plan, editable, owner, dec26, edits)?.let(::sectionJson) ?: JsonNull)
                })
            case("owner saved", saved, editable = true)
            case("owner not saved", null, editable = true)
            case("member saved", saved, editable = false)
            case("member not saved", null, editable = false)
            case("member not saved, owner unknown", null, editable = false, owner = null)
            case("not a 529", saved, editable = true, is529 = false)
            case("1 year", saved.copy(drawYears = 1), editable = true)
            case("10 years", saved.copy(drawYears = 10), editable = true)
            case("dragging and typing", saved, editable = true, edits = Plan529Edits(growthDragBp = 950, contributionText = "1,250.50"))
            case("typed with an error", saved, editable = true, edits = Plan529Edits(contributionText = "400", contributionError = "Couldn't save."))
            case("typed invalid", saved, editable = true, edits = Plan529Edits(contributionText = "12.345"))
            case("editor, saved", saved, editable = true, edits = Plan529Edits(drawStartOpen = true))
            case("editor, not saved", null, editable = true, edits = Plan529Edits(drawStartOpen = true))
            case("member never gets the editor", saved, editable = false, edits = Plan529Edits(drawStartOpen = true))
        })
        put("notes", buildJsonObject {
            put("notSavedMatt", Plan529Display.notSavedMember("Matt"))
            put("notSavedUnknown", Plan529Display.notSavedMember(null))
            put("memberNoteMatt", Plan529Display.memberNote("Matt"))
            put("memberNoteUnknown", Plan529Display.memberNote(null))
        })
    }

    private fun sectionJson(x: Plan529Section) = buildJsonObject {
        put("editable", x.editable)
        put("saved", x.saved)
        put("showView", x.showView)
        put("chartPlan", x.chartPlan?.let(::planJson) ?: JsonNull)
        put("notSavedText", x.notSavedText)
        put("showSetupButton", x.showSetupButton)
        put("showMemberValues", x.showMemberValues)
        put("memberNote", x.memberNote)
        put("inputs", x.inputs?.let(::objectJson) ?: JsonNull)
        put("growthBp", x.growthBp)
        put("canFewerYears", x.canFewerYears)
        put("canMoreYears", x.canMoreYears)
        put("contributionText", x.contributionText)
        put("contributionError", x.contributionError)
        put("editor", x.editor?.let { e ->
            buildJsonObject {
                put("selected", e.selected?.toString()); put("initialYear", e.initialYear); put("hint", e.hint?.toString())
                put("rangeStart", e.rangeStart.toString()); put("rangeEnd", e.rangeEnd.toString())
            }
        } ?: JsonNull)
    }

    private fun planJson(p: Plan529) = buildJsonObject {
        put("growthBp", p.growthBp)
        put("monthlyContributionCents", p.monthlyContributionCents)
        put("drawStartMonth", p.drawStartMonth.toString())
        put("drawYears", p.drawYears)
    }

    private fun projectionJson(r: Plan529Projection) = buildJsonObject {
        put("phase", r.phase.name)
        put("balanceTodayCents", r.balanceToday.cents)
        put("peakCents", r.peak?.cents)
        put("peakMonth", r.peakMonth?.toString())
        put("yearlyDrawCents", r.yearlyDraw?.cents)
        put("drawsLeft", r.drawsLeft)
        put("firstDrawMonth", r.firstDrawMonth?.toString())
        put("lastDrawMonth", r.lastDrawMonth.toString())
        put("lastDrawCents", r.lastDraw?.cents)
        put("pointCount", r.points.size) // the points themselves are the chart's x / valuesCents
        put("years", buildJsonArray {
            r.years.forEach { y ->
                add(buildJsonObject {
                    put("year", y.year); put("addedCents", y.added.cents); put("drawnCents", y.drawn.cents); put("endBalanceCents", y.endBalance.cents)
                })
            }
        })
    }

    private fun view(v: Plan529View) = buildJsonObject {
        put("kind", v.kind.name)
        put("example", v.example)
        put("message", v.message)
        put("readout", v.readout)
        put("readoutSpoken", v.readoutSpoken)
        put("chart", v.chart?.let(::chartJson) ?: JsonNull)
        put("summary", v.summary?.let(::objectJson) ?: JsonNull)
        put("table", v.table?.let { t ->
            buildJsonObject {
                put("header", strings(t.header))
                // The cents behind the cells are in projection.years; the words as sampled lines + a digest of every row.
                put("rows", stringSeries(t.rows.map(::rowLine)))
            }
        } ?: JsonNull)
    }

    /**
     * Hidden: only what masking changes (the chart's points, ticks and markers are the Shown ones, which the web test
     * checks by comparing its own Shown and Hidden output).
     */
    private fun masked(v: Plan529View) = buildJsonObject {
        put("kind", v.kind.name)
        put("message", v.message)
        put("readout", v.readout)
        put("readoutSpoken", v.readoutSpoken)
        put("summary", v.summary?.let(::objectJson) ?: JsonNull)
        v.chart?.let { c ->
            put("description", c.description)
            put("axisLabels", strings(c.axis.ticks.map { it.label }))
            put("scrubReadouts", stringSeries(c.scrubReadouts))
            put("scrubSpoken", stringSeries(c.scrubSpoken))
        }
        v.table?.let { t -> put("tableRows", stringSeries(t.rows.map(::rowLine))) }
    }

    /** A table row's cells in order, "|"-joined (the web test builds the same line). */
    private fun rowLine(r: com.qualityspend.shared.display.Plan529TableRow) =
        listOf(r.year, r.added, r.drawn, r.endBalance, r.addedCompact, r.drawnCompact, r.endBalanceCompact, r.spoken).joinToString("|")

    // ---------- Long series: a sample plus a checksum of every element, so parity stays exact without dumping them ----------

    private const val P = 1_000_000_007L

    /** Polynomial hash mod [P]; inputs stay under 2^53 at every step, so JS computes the same number. */
    private fun digest(values: List<Long>): Long = values.fold(0L) { h, v -> (h * 31 + v.mod(P)).mod(P) }

    private fun sampleIndexes(n: Int): List<Int> {
        if (n == 0) return emptyList()
        val step = (n + 5) / 6
        return ((0 until n step step) + (n - 1)).distinct()
    }

    private fun numberSeries(values: List<Long>) = buildJsonObject {
        put("count", values.size)
        put("sample", JsonArray(sampleIndexes(values.size).map { i -> buildJsonArray { add(i); add(values[i]) } }))
        put("digest", digest(values))
    }

    private fun stringSeries(values: List<String>) = buildJsonObject {
        put("count", values.size)
        put("sample", JsonArray(sampleIndexes(values.size).map { i -> buildJsonArray { add(i); add(values[i]) } }))
        put("digest", digest(values.flatMap { s -> s.map { it.code.toLong() } + 10L }))
    }

    private fun chartJson(c: Plan529Chart) = buildJsonObject {
        put("x", numberSeries(c.x.map { it.toLong() }))
        put("valuesCents", numberSeries(c.values.map { it.cents }))
        put("axis", axisJson(c.axis))
        put("xTicks", JsonArray(c.xTicks.map(::objectJson)))
        put("xTicksLarge", JsonArray(c.xTicksLarge.map(::objectJson)))
        put("markers", JsonArray(c.markers.map { m -> buildJsonObject { put("x", m.x); put("valueCents", m.value.cents); put("filled", m.filled) } }))
        put("keys", strings(c.keys))
        put("scrubReadouts", stringSeries(c.scrubReadouts))
        put("scrubSpoken", stringSeries(c.scrubSpoken))
        put("description", c.description)
    }

    private fun axisJson(a: RetirementAxis) = buildJsonObject {
        put("maxCents", a.max.cents)
        put("ticks", JsonArray(a.ticks.map { t -> buildJsonObject { put("valueCents", t.value.cents); put("label", t.label) } }))
    }

    private fun rows(p: Plan529, v: AmountVisibility) = JsonArray(Plan529Display.memberValues(p, v).map(::objectJson))

    private fun strings(l: List<String>) = JsonArray(l.map(::JsonPrimitive))

    /** A display data class whose properties are all strings, ints or null, in declaration order. */
    private fun objectJson(o: Any): JsonElement = buildJsonObject {
        o::class.java.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }.forEach { f ->
            f.isAccessible = true
            when (val value = f.get(o)) {
                null -> put(f.name, JsonNull)
                is String -> put(f.name, value)
                is Int -> put(f.name, value)
                is Boolean -> put(f.name, value)
                else -> error("${f.name}: ${value::class}")
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private val prettyJson = Json { prettyPrint = true; prettyPrintIndent = "  " }

    private fun pretty(e: JsonElement): String = prettyJson.encodeToString(JsonElement.serializer(), e) + "\n"
}
