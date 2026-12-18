package com.qualityspend.shared.web

import com.qualityspend.shared.display.AmountVisibility
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.api.RetirementDto
import com.qualityspend.shared.api.RetirementPersonDto
import com.qualityspend.shared.api.RetirementPreviewPersonDto
import com.qualityspend.shared.api.RetirementPreviewRequest
import com.qualityspend.shared.api.RetirementSettingsDto
import com.qualityspend.shared.api.UpdateRetirementSettingsRequest
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.display.RetirementPartDisplay
import com.qualityspend.shared.display.RetirementScreenDisplay
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.ContributionKind
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementInput
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPayForm
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementPersonDraft
import com.qualityspend.shared.model.RetirementSettings
import com.qualityspend.shared.model.RetirementWizard
import com.qualityspend.shared.model.RetirementWizardAction
import com.qualityspend.shared.model.RetirementWizardAnswers
import com.qualityspend.shared.model.RetirementWizardStep
import com.qualityspend.shared.model.asPerson
import com.qualityspend.shared.model.projectionDto
import com.qualityspend.shared.model.toCreateRequest
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.model.toDraft
import kotlinx.datetime.TimeZone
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

/**
 * The Retirement screen's golden files (web phase P5a), kept out of [WebGolden] so that file doesn't keep growing.
 *
 * `web/test/golden/retirement.json`: for a set of plans as `GET /v1/retirement` sends them (Matt + Kelly first), what
 * `RetirementDisplay` / `RetirementScreenDisplay` / `RetirementInput` say: person cards, lanes, Together, the dock,
 * the chart (readout, scrub readouts, stacked tops, markers, axes, the table), each person's editor values and the
 * delete dialog's figure; plus money words, typed input, the pay form, visit messages, the Add person wizard
 * (`RetirementWizard.reduce` over scripted actions) and its review.
 *
 * `web/test/fixtures/retirement-previews.json`: `POST /v1/retirement/preview` requests the web sends in its tests and
 * what the server answers (the same override rules as RetirementService.preview, the same `projectionDto`).
 *
 * [WebGolden.files] includes [files], so `:shared:exportWebGolden` writes them and `WebGoldenTest` keeps them fresh.
 */
object RetirementGolden {
    private val data = FakeQualitySpendData()
    private val today: YearMonth = data.month
    private val zone = TimeZone.UTC

    fun files(): Map<String, String> = linkedMapOf(
        "web/test/golden/retirement.json" to pretty(golden()),
        "web/test/fixtures/retirement-previews.json" to pretty(previews()),
    )

    // ---------- Plans ----------

    private val matt = data.retirementMatt
    private val kelly = data.retirementKelly

    /** (name, plan): Matt + Kelly (the fixture), each alone, and edge cases for the words and the axes. */
    private val plans: List<Pair<String, Retirement>> = listOf(
        "Matt + Kelly" to data.retirement,
        "Matt" to data.retirement.copy(people = listOf(matt)),
        // Kelly already stopped, returns changed, an "Other" tax rate.
        "Kelly stopped" to Retirement(
            RetirementSettings(roiBeforeBp = 800, roiAfterBp = 450, taxRateBp = 3_000),
            listOf(matt, kelly.copy(stopWorkMonth = YearMonth(2025, 3))),
        ),
        // Stops this month and draws at once (no wait); a $5M balance (large axis); one year of withdrawals.
        "Pat stops now" to Retirement(
            RetirementSettings(taxRateBp = 2_200),
            listOf(matt.copy(id = "person-pat", name = "Pat", birthMonth = YearMonth(1960, 3), balance = Money(500_000_000), stopWorkMonth = today, withdrawalAge = 66, retirementYears = 1)),
        ),
        // A small balance, no contributions (the $K axis), a stop month after withdrawals would start (the one-tap fix).
        "Sam small" to Retirement(
            RetirementSettings(roiBeforeBp = 0, roiAfterBp = 0),
            listOf(
                kelly.copy(
                    id = "person-sam", position = 0, name = "Sam", birthMonth = YearMonth(1990, 1), salary = Money.ZERO, contributionBp = 0,
                    matchBp = 0, matchUpToBp = 0, balance = Money(3_000_000), stopWorkMonth = YearMonth(2052, 6), withdrawalAge = 60, retirementYears = 25,
                ),
            ),
        ),
        // Kelly puts in $500 a month instead of 4% (over her match cap), her 4% kept for switching back.
        "Kelly by the month" to data.retirement.copy(
            people = listOf(matt, kelly.copy(contributionKind = ContributionKind.Amount, contributionMonthly = Money(50_000))),
        ),
        // Matt's employer adds $300 a month though he puts in 0%; Kelly's adds $150 on her 4% (both percents and caps kept).
        "Employer amounts" to data.retirement.copy(
            people = listOf(
                matt.copy(matchKind = ContributionKind.Amount, matchMonthly = Money(30_000)),
                kelly.copy(matchKind = ContributionKind.Amount, matchMonthly = Money(15_000)),
            ),
        ),
        // Someone already drawing for a long time: the year axis past 2100, the oldest withdrawal age.
        "Ruth late" to Retirement(
            RetirementSettings(roiAfterBp = 1_200),
            listOf(matt.copy(id = "person-ruth", name = "Ruth", birthMonth = YearMonth(2000, 5), withdrawalAge = 120, stopWorkMonth = YearMonth(2060, 5), retirementYears = 5)),
        ),
    )

    private fun personWire(p: RetirementPerson) = RetirementPersonDto(
        p.id, p.position, p.name, p.birthMonth.toString(), p.salary.cents, p.contributionBp, p.matchBp, p.matchUpToBp,
        p.pensionBp, p.balance.cents, p.balanceUpdatedAt.toString(), p.stopWorkMonth.toString(), p.withdrawalAge, p.retirementYears,
        p.contributionKind.wire, p.contributionMonthly.cents, p.matchKind.wire, p.matchMonthly.cents,
    )

    /** `GET /v1/retirement` for [r] (RetirementService: the projection is the server's). */
    private fun wire(r: Retirement) = RetirementDto(
        RetirementSettingsDto(r.settings.roiBeforeBp, r.settings.roiAfterBp, r.settings.taxRateBp),
        r.people.map(::personWire),
        RetirementMath.projectionDto(r.people, r.settings, today),
    )

    private fun golden(): JsonObject = buildJsonObject {
        put("today", today.toString())
        put("zone", zone.id)
        put("plans", buildJsonArray { plans.forEach { (name, r) -> add(plan(name, r)) } })
        put("money", money())
        put("input", input())
        put("pay", pay())
        put("matchApplies", buildJsonArray {
            listOf("", "0", "0.0", "abc", "3").forEach { t ->
                val form = RetirementPayForm(contributionText = t)
                add(buildJsonObject { put("contributionKind", "percent"); put("contributionText", t); put("contributionAmountText", ""); put("matchKind", "percent"); put("applies", RetirementDisplay.payMatchApplies(form)) })
            }
            listOf("", "0", "abc", "250").forEach { t ->
                val form = RetirementPayForm(contributionText = "3", contributionKind = ContributionKind.Amount, contributionAmountText = t)
                add(buildJsonObject { put("contributionKind", "amount"); put("contributionText", "3"); put("contributionAmountText", t); put("matchKind", "percent"); put("applies", RetirementDisplay.payMatchApplies(form)) })
            }
            listOf("0", "3").forEach { t ->
                val form = RetirementPayForm(contributionText = t, matchKind = ContributionKind.Amount)
                add(buildJsonObject { put("contributionKind", "percent"); put("contributionText", t); put("contributionAmountText", ""); put("matchKind", "amount"); put("applies", RetirementDisplay.payMatchApplies(form)) })
            }
        })
        put("visits", visits())
        put("reviews", reviews())
        put("wizard", wizard())
        put("limits", limits())
    }

    /** The limits and defaults the web copies (`RETIREMENT` in src/display/retirement.ts), so they can't drift. */
    private fun limits(): JsonObject = buildJsonObject {
        put("MAX_PEOPLE", RetirementMath.MAX_PEOPLE)
        put("NAME_MAX", RetirementMath.NAME_MAX)
        put("DEFAULT_ROI_BEFORE_BP", RetirementMath.DEFAULT_ROI_BEFORE_BP)
        put("DEFAULT_ROI_AFTER_BP", RetirementMath.DEFAULT_ROI_AFTER_BP)
        put("DEFAULT_TAX_BP", RetirementMath.DEFAULT_TAX_BP)
        put("ROI_BEFORE_MAX_BP", RetirementMath.ROI_BEFORE_MAX_BP)
        put("ROI_AFTER_MAX_BP", RetirementMath.ROI_AFTER_MAX_BP)
        put("TAX_MAX_BP", RetirementMath.TAX_MAX_BP)
        put("ROI_STEP_BP", RetirementMath.ROI_STEP_BP)
        put("DEFAULT_WITHDRAWAL_AGE", RetirementMath.DEFAULT_WITHDRAWAL_AGE)
        put("DEFAULT_RETIREMENT_YEARS", RetirementMath.DEFAULT_RETIREMENT_YEARS)
        put("WITHDRAWAL_AGE_MIN", RetirementMath.WITHDRAWAL_AGE_MIN)
        put("WITHDRAWAL_AGE_MAX", RetirementMath.WITHDRAWAL_AGE_MAX)
        put("RETIREMENT_YEARS_MAX", RetirementMath.RETIREMENT_YEARS_MAX)
        put("PERCENT_MAX_BP", RetirementMath.PERCENT_MAX_BP)
        put("MATCH_MAX_BP", RetirementMath.MATCH_MAX_BP)
        put("MAX_MONTHLY_CENTS", RetirementMath.MAX_MONTHLY_CENTS)
        put("MAX_CENTS", RetirementMath.MAX_CENTS)
        put("MIN_BIRTH_MONTH", RetirementMath.MIN_BIRTH_MONTH.toString())
        put("MIN_AGE_YEARS", RetirementInput.MIN_AGE_YEARS)
        put("MAX_AGE_YEARS", RetirementInput.MAX_AGE_YEARS)
        put("BIRTH_START_AGE", RetirementInput.BIRTH_START_AGE)
        put("YEARS_PRESETS", buildJsonArray { RetirementInput.YEARS_PRESETS.forEach { add(JsonPrimitive(it)) } })
        put("TAX_PRESETS_BP", buildJsonArray { RetirementScreenDisplay.TAX_PRESETS_BP.forEach { add(JsonPrimitive(it)) } })
        put("AMOUNT_PROBLEM", RetirementInput.AMOUNT_PROBLEM)
        put("MONTHLY_PROBLEM", RetirementInput.MONTHLY_PROBLEM)
        put("BIRTH_PROBLEM", RetirementInput.BIRTH_PROBLEM)
        put("WIZARD_STEP_COUNT", RetirementWizardStep.COUNT)
        put("WIZARD_START", answers(RetirementWizardAnswers()))
    }

    private fun parts(list: List<RetirementPartDisplay>) = buildJsonArray {
        list.forEach { p -> add(buildJsonObject { put("kind", p.kind.name.lowercase()); put("label", p.label); put("amountCents", p.amount.cents); put("text", p.text); put("spoken", p.spoken) }) }
    }

    private fun stepper(s: com.qualityspend.shared.display.RetirementStepper) = buildJsonObject { put("canDecrease", s.canDecrease); put("canIncrease", s.canIncrease) }

    private fun plan(name: String, plan: Retirement): JsonObject = buildJsonObject {
        val dto = wire(plan)
        put("name", name)
        put("retirement", QualitySpendJson.encodeToJsonElement(dto))
        // What the screen reads: the server's projection, through the same path as Android.
        val r = dto.toDomain()
        val h = r.household(today)
        val c = r.chart(today)
        val people = r.people
        fun cards(v: AmountVisibility) = buildJsonArray {
            people.forEachIndexed { i, p ->
                val card = RetirementDisplay.personCard(p, h.people[i], today, zone, v)
                add(buildJsonObject {
                    put("name", card.name); put("age", card.age); put("balance", card.balance); put("balanceDescription", card.balanceDescription)
                    put("phaseCaption", card.phaseCaption); put("timelineDescription", card.timelineDescription)
                    put("withdrawalLabel", card.withdrawalLabel); put("endLabel", card.endLabel)
                    put("atWithdrawalLabel", card.atWithdrawalLabel); put("atWithdrawal", card.atWithdrawal)
                    put("atWithdrawalSpoken", card.atWithdrawalSpoken)
                    put("parts", parts(card.parts))
                    put("balanceUpdated", RetirementDisplay.balanceUpdatedText(p, zone))
                })
            }
        }
        put("cards", cards(AmountVisibility.Shown))
        put("lanes", buildJsonArray {
            RetirementScreenDisplay.lanes(h).forEach { l -> add(buildJsonObject { put("working", l.working); put("waiting", l.waiting); put("drawing", l.drawing) }) }
        })
        fun together(v: AmountVisibility) = RetirementDisplay.together(people, h, v)?.let { t ->
            buildJsonObject {
                put("balanceToday", t.balanceToday); put("sumAtStarts", t.sumAtStarts); put("starts", t.starts); put("parts", parts(t.parts))
                put("balanceTodaySpoken", t.balanceTodaySpoken); put("sumAtStartsSpoken", t.sumAtStartsSpoken)
            }
        } ?: JsonNull
        fun income(v: AmountVisibility) = RetirementDisplay.income(h, r.settings, v)!!.let { income ->
            buildJsonObject {
                put("fromPrefix", income.fromPrefix); put("compactFromPrefix", income.compactFromPrefix); put("taxLink", income.taxLink)
                put("taxLinkDescription", income.taxLinkDescription); put("spendDownAfterTax", income.spendDownAfterTax)
                put("spendDownBeforeTax", income.spendDownBeforeTax); put("keepPrincipalAfterTax", income.keepPrincipalAfterTax)
                put("keepPrincipalBeforeTax", income.keepPrincipalBeforeTax); put("liveDescription", income.liveDescription)
                put("amountsDescription", income.amountsDescription)
            }
        }
        put("together", together(AmountVisibility.Shown))
        put("income", income(AmountVisibility.Shown))
        put("returnsSummary", RetirementDisplay.returnsSummary(r.settings))
        put("returnsChanged", RetirementScreenDisplay.returnsChanged(r.settings))
        val tax = RetirementScreenDisplay.taxChoices(r.settings)
        put("tax", buildJsonObject {
            put("presets", buildJsonArray { tax.presets.forEach { o -> add(buildJsonObject { put("bp", o.bp); put("text", o.text); put("selected", o.selected) }) } })
            put("otherText", tax.otherText); put("otherSelected", tax.otherSelected)
            put("otherFieldText", RetirementInput.percentText(r.settings.taxRateBp))
        })
        val series = RetirementDisplay.chartSeries(c, people, AmountVisibility.Shown)
        val table = RetirementDisplay.chartTable(c, people, AmountVisibility.Shown)
        fun axis(v: AmountVisibility) = RetirementDisplay.chartValueAxis(c, v).let { axis ->
            buildJsonObject {
                put("maxCents", axis.max.cents)
                put("ticks", buildJsonArray { axis.ticks.forEach { t -> add(buildJsonObject { put("valueCents", t.value.cents); put("label", t.label) }) } })
            }
        }
        fun strings(list: List<String>) = buildJsonArray { list.forEach { add(JsonPrimitive(it)) } }
        fun table(t: com.qualityspend.shared.display.RetirementTable) = buildJsonObject {
            put("header", strings(t.header))
            put("rows", buildJsonArray { t.rows.forEach { row -> add(strings(row)) } })
            put("spokenRows", strings(t.spokenRows))
        }
        put("chart", buildJsonObject {
            put("readout", RetirementDisplay.chartReadout(c, people, AmountVisibility.Shown))
            put("readoutSpoken", RetirementDisplay.chartReadoutSpoken(c, people, AmountVisibility.Shown))
            put("description", RetirementDisplay.chartDescription(c, people, AmountVisibility.Shown))
            put("scrubReadouts", strings(series.scrubReadouts))
            put("scrubSpoken", strings(series.scrubSpoken))
            put("tops", buildJsonArray { series.tops.forEach { band -> add(buildJsonArray { band.forEach { add(JsonPrimitive(it.cents)) } }) } })
            put("markers", buildJsonArray {
                series.markers.forEach { m -> add(buildJsonObject { put("year", m.year); put("valueCents", m.value.cents); put("position", m.position); put("stop", m.stop) }) }
            })
            put("axis", axis(AmountVisibility.Shown))
            put("yearTicks", buildJsonArray { RetirementDisplay.chartYearTicks(c).forEach { add(JsonPrimitive(it)) } })
            put("yearTicksLarge", buildJsonArray { RetirementDisplay.chartYearTicks(c, minGapYears = 25).forEach { add(JsonPrimitive(it)) } })
            put("table", table(table))
        })
        // Hide balances: every amount above masked (AmountVisibility.Hidden); bars, years and words stay.
        put("hidden", buildJsonObject {
            val hv = AmountVisibility.Hidden
            val hs = RetirementDisplay.chartSeries(c, people, hv)
            put("cards", cards(hv))
            put("together", together(hv))
            put("income", income(hv))
            put("chart", buildJsonObject {
                put("readout", RetirementDisplay.chartReadout(c, people, hv))
                put("readoutSpoken", RetirementDisplay.chartReadoutSpoken(c, people, hv))
                put("description", RetirementDisplay.chartDescription(c, people, hv))
                put("scrubReadouts", strings(hs.scrubReadouts))
                put("scrubSpoken", strings(hs.scrubSpoken))
                put("axis", axis(hv))
                put("table", table(RetirementDisplay.chartTable(c, people, hv)))
            })
            put("settings", buildJsonArray {
                people.forEach { p ->
                    add(buildJsonObject {
                        put("payText", RetirementDisplay.payText(p.toDraft(), hv)); put("paySpoken", RetirementDisplay.paySpoken(p.toDraft(), hv))
                        put("balanceRowText", RetirementDisplay.balanceText(p, hv)); put("balanceSpoken", RetirementDisplay.balanceSpoken(p, hv))
                    })
                }
            })
        })
        // Person settings and its editors.
        put("editors", buildJsonArray {
            people.forEachIndexed { i, p ->
                val proj = h.people[i]
                val stopRange = RetirementInput.stopRange(p, today)
                val birthRange = RetirementInput.birthRange(p, today)
                val rest = people.filterNot { it.id == p.id }
                add(buildJsonObject {
                    put("id", p.id)
                    put("ageToday", RetirementDisplay.ageTodayText(p, today))
                    put("payText", RetirementDisplay.payText(p.toDraft(), AmountVisibility.Shown))
                    put("paySpoken", RetirementDisplay.paySpoken(p.toDraft(), AmountVisibility.Shown))
                    put("balanceRowText", RetirementDisplay.balanceText(p, AmountVisibility.Shown))
                    put("balanceSpoken", RetirementDisplay.balanceSpoken(p, AmountVisibility.Shown))
                    put("withdrawalAgeStepper", stepper(RetirementScreenDisplay.withdrawalAgeStepper(p, proj, today)))
                    put("yearsStepper", stepper(RetirementScreenDisplay.yearsStepper(p)))
                    put("withdrawalStartsAtAge", RetirementScreenDisplay.withdrawalStartsAtAge(p.birthMonth, p.withdrawalAge, proj))
                    put("latestStopMonth", RetirementScreenDisplay.latestStopMonth(p, today).toString())
                    put("canWorkLonger", RetirementScreenDisplay.canWorkLonger(p))
                    put("stopRange", buildJsonArray { add(JsonPrimitive(stopRange.start.toString())); add(JsonPrimitive(stopRange.endInclusive.toString())) })
                    put("birthRange", buildJsonArray { add(JsonPrimitive(birthRange.start.toString())); add(JsonPrimitive(birthRange.endInclusive.toString())) })
                    put("stopShownYear", RetirementScreenDisplay.stopShownYear(p, null, stopRange))
                    put("stopShownYearPicked", RetirementScreenDisplay.stopShownYear(p, 1990, stopRange))
                    put("withdrawalFix", RetirementDisplay.withdrawalFix(p, today)?.let { f -> buildJsonObject { put("text", f.text); put("button", f.button); put("age", f.age) } } ?: JsonNull)
                    val form = RetirementPayForm.from(p.toDraft())
                    put("payForm", buildJsonObject {
                        put("salaryText", form.salaryText); put("contributionText", form.contributionText); put("matchText", form.matchText)
                        put("matchUpToText", form.matchUpToText); put("pensionText", form.pensionText)
                        put("contributionKind", form.contributionKind.wire); put("contributionAmountText", form.contributionAmountText)
                    put("matchKind", form.matchKind.wire); put("matchAmountText", form.matchAmountText)
                    })
                    put("balanceText", RetirementInput.amountText(p.balance))
                    // The delete dialog: what the household's "spend it down" is without this person (null: the last one).
                    put("deleteMonthly", if (rest.isEmpty()) JsonNull else JsonPrimitive(RetirementDisplay.dollars(RetirementMath.household(rest, r.settings, today).spendDown.afterTax)))
                })
            }
        })
    }

    // ---------- Words ----------

    private fun money(): JsonObject = buildJsonObject {
        val cents = listOf(0L, 49L, 50L, -49L, -50L, 99_949L, 99_950L, 9_999_949L, 9_999_950L, 41_667_281L, 99_995_000L, 100_000_000L, 361_000_000L,
            362_924_626L, -362_924_626L, 1_234_567_890L, 50_000L, 49_999L)
        put("amounts", buildJsonArray {
            cents.forEach { c -> add(buildJsonObject { put("cents", c); put("dollars", RetirementDisplay.dollars(Money(c))); put("compact", RetirementDisplay.compact(Money(c))) }) }
        })
        put("percents", buildJsonArray {
            listOf(0, 5, 50, 250, 400, 700, 750, 1_500, 2_800, 3_333, 9_900, 10_000, 20_000).forEach { bp ->
                add(buildJsonObject { put("bp", bp); put("text", RetirementDisplay.percent(bp)); put("fieldText", RetirementInput.percentText(bp)) })
            }
        })
        put("yearsMonths", buildJsonArray {
            listOf(0.0, 0.04, 0.0417, 0.5, 1.0, 4.0, 8.833333333333334, 10.666666666666666, 10.58, 12.0, 0.99).forEach { y ->
                add(buildJsonObject { put("years", y); put("text", RetirementDisplay.yearsMonths(y)) })
            }
        })
        put("yearsShort", buildJsonArray { listOf(1, 2, 40).forEach { n -> add(buildJsonObject { put("n", n); put("text", RetirementDisplay.yearsShort(n)) }) } })
        put("amountText", buildJsonArray {
            listOf(0L, 10_294_800L, 41_667_281L, 100_770_058L, 5L).forEach { c -> add(buildJsonObject { put("cents", c); put("text", RetirementInput.amountText(Money(c))) }) }
        })
    }

    private fun input(): JsonObject = buildJsonObject {
        put("amounts", buildJsonArray {
            listOf("", "  ", "416,672.81", "$1,050,000.25", "12.5", "-4", "abc", "1.234", "1000000000", "1000000000.01", ".", "0").forEach { t ->
                add(buildJsonObject { put("text", t); put("cents", RetirementInput.parseAmount(t)?.cents?.let(::JsonPrimitive) ?: JsonNull) })
            }
        })
        put("percents", buildJsonArray {
            for ((t, max) in listOf("4" to 10_000, "2.5" to 10_000, "7%" to 10_000, "" to 10_000, " " to 10_000, "100" to 10_000, "100.01" to 10_000,
                "200" to 20_000, "-1" to 10_000, "abc" to 10_000, "99" to 9_900, "99.5" to 9_900, "0.005" to 10_000)) {
                add(buildJsonObject {
                    put("text", t); put("maxBp", max)
                    put("bp", RetirementInput.parsePercent(t, max)?.let(::JsonPrimitive) ?: JsonNull)
                    put("bpBlankNotZero", RetirementInput.parsePercent(t, max, blankIsZero = false)?.let(::JsonPrimitive) ?: JsonNull)
                })
            }
        })
        put("names", buildJsonArray {
            listOf("", "   ", "Kelly", "  Kelly  ", "a".repeat(40), "a".repeat(41), " ${"a".repeat(40)} ").forEach { n ->
                add(buildJsonObject { put("name", n); put("problem", RetirementInput.nameProblem(n)) })
            }
        })
        put("percentProblems", buildJsonArray {
            listOf(10_000, 20_000, 9_900).forEach { m -> add(buildJsonObject { put("maxBp", m); put("text", RetirementInput.percentProblem(m)) }) }
        })
        put("amountProblem", RetirementInput.AMOUNT_PROBLEM)
        put("monthlyProblem", RetirementInput.MONTHLY_PROBLEM)
        put("birthProblem", RetirementInput.BIRTH_PROBLEM)
        put("wizardBirthRange", buildJsonArray { RetirementInput.birthRange(today).let { add(JsonPrimitive(it.start.toString())); add(JsonPrimitive(it.endInclusive.toString())) } })
        put("birthStartYear", RetirementInput.birthStartYear(today))
    }

    private val payForms = listOf(
        RetirementPayForm.from(kelly.toDraft()),
        RetirementPayForm.from(matt.toDraft()),
        RetirementPayForm("90000", "6", "50", "6", "3"),
        RetirementPayForm("90000", "0", "0", "0", "5"),
        RetirementPayForm("90000", "", "", "", ""),
        RetirementPayForm("0", "10", "100", "10", "0"),
        RetirementPayForm("", "4", "75", "4", "0"),
        RetirementPayForm("90,000", "101", "250", "x", "-1"),
        RetirementPayForm("123456.78", "7.5", "200", "3", "0"),
        RetirementPayForm.from(kelly.toDraft().copy(contributionKind = ContributionKind.Amount, contributionMonthly = Money(50_000))),
        RetirementPayForm("90000", "abc", "50", "6", "0", contributionKind = ContributionKind.Amount, contributionAmountText = "$412.50"),
        RetirementPayForm("90000", "4", "50", "6", "0", contributionKind = ContributionKind.Amount, contributionAmountText = ""),
        RetirementPayForm("90000", "4", "50", "6", "0", contributionKind = ContributionKind.Amount, contributionAmountText = "lots"),
        RetirementPayForm("90000", "4", "50", "6", "0", contributionKind = ContributionKind.Amount, contributionAmountText = "10000000.01"),
        RetirementPayForm.from(kelly.toDraft().copy(matchKind = ContributionKind.Amount, matchMonthly = Money(20_000))),
        RetirementPayForm("90000", "4", "x", "y", "0", matchKind = ContributionKind.Amount, matchAmountText = "150.50"),
        RetirementPayForm("90000", "0", "50", "6", "0", matchKind = ContributionKind.Amount, matchAmountText = ""),
        RetirementPayForm("90000", "4", "50", "6", "0", matchKind = ContributionKind.Amount, matchAmountText = "lots"),
        RetirementPayForm("90000", "", "50", "6", "0", contributionKind = ContributionKind.Amount, contributionAmountText = "500", matchKind = ContributionKind.Amount, matchAmountText = "250"),
    )

    private fun pay(): JsonElement = buildJsonArray {
        payForms.forEach { form ->
            val (checked, values) = form.validate()
            add(buildJsonObject {
                put("form", buildJsonObject {
                    put("salaryText", form.salaryText); put("contributionText", form.contributionText); put("matchText", form.matchText)
                    put("matchUpToText", form.matchUpToText); put("pensionText", form.pensionText)
                    put("contributionKind", form.contributionKind.wire); put("contributionAmountText", form.contributionAmountText)
                    put("matchKind", form.matchKind.wire); put("matchAmountText", form.matchAmountText)
                })
                put("errors", buildJsonObject {
                    put("salary", checked.salaryError); put("contribution", checked.contributionError); put("match", checked.matchError)
                    put("matchUpTo", checked.matchUpToError); put("pension", checked.pensionError)
                })
                put("values", values?.let { v ->
                    buildJsonObject {
                        put("salaryCents", v.salary.cents); put("contributionBp", v.contributionBp); put("matchBp", v.matchBp)
                        put("matchUpToBp", v.matchUpToBp); put("pensionBp", v.pensionBp)
                        put("contributionKind", v.contributionKind.wire); put("contributionMonthlyCents", v.contributionMonthly.cents)
                        put("matchKind", v.matchKind.wire); put("matchMonthlyCents", v.matchMonthly.cents)
                    }
                } ?: JsonNull)
                put("summary", RetirementDisplay.paySummary(form))
                put("payText", values?.let { RetirementDisplay.payText(it.applyTo(kelly.toDraft()), AmountVisibility.Shown) })
            })
        }
    }

    private fun visits(): JsonElement = buildJsonArray {
        val before = kelly.toDraft()
        listOf(
            before.copy(withdrawalAge = 62, stopWorkMonth = YearMonth(2038, 7)),
            before.copy(stopWorkMonth = YearMonth(2038, 7)),
            before.copy(birthMonth = YearMonth(1982, 1)),
            before.copy(retirementYears = 35),
            before.copy(retirementYears = 1),
        ).forEach { now ->
            add(buildJsonObject {
                put("before", QualitySpendJson.encodeToJsonElement(before.toCreateRequest()))
                put("now", QualitySpendJson.encodeToJsonElement(now.toCreateRequest()))
                put("text", RetirementDisplay.visitMessage("Kelly", before, now))
            })
        }
    }

    /** The wizard's review and step 4's summary, from the draft's projection (the web reads it from a preview). */
    private fun reviews(): JsonElement = buildJsonArray {
        val drafts = listOf(
            kelly.toDraft() to RetirementSettings(),
            kelly.toDraft().copy(retirementYears = 1, contributionBp = 0, matchBp = 0, matchUpToBp = 0) to RetirementSettings(roiBeforeBp = 800, roiAfterBp = 450),
            matt.toDraft().copy(name = "  Matt  ", stopWorkMonth = YearMonth(2039, 9)) to RetirementSettings(taxRateBp = 2_200),
            kelly.toDraft().copy(name = "Ann", birthMonth = YearMonth(1950, 1), stopWorkMonth = today, withdrawalAge = 76, balance = Money(5)) to RetirementSettings(),
        )
        drafts.forEach { (d, s) ->
            val p = d.asPerson()
            val r = RetirementMath.project(p, s, today)
            val monthly = RetirementMath.household(listOf(p), s, today).spendDown.afterTax
            val review = RetirementDisplay.review(d, s, r, monthly, today)
            check(review == RetirementDisplay.review(d, s, today))
            add(buildJsonObject {
                put("draft", QualitySpendJson.encodeToJsonElement(d.toCreateRequest()))
                put("settings", QualitySpendJson.encodeToJsonElement(RetirementSettingsDto(s.roiBeforeBp, s.roiAfterBp, s.taxRateBp)))
                put("projection", buildJsonObject {
                    put("stopMonth", r.stopMonth.toString()); put("withdrawalMonth", r.withdrawalMonth.toString()); put("stopAge", r.stopAge)
                    put("withdrawalStartAge", r.withdrawalStartAge); put("yearsWaiting", r.yearsWaiting); put("atWithdrawalCents", r.atWithdrawal.cents)
                    put("endMonth", r.endMonth.toString()); put("endAge", r.endAge)
                })
                put("monthlyAfterTaxCents", monthly.cents)
                put("withdrawalStartsAtAge", RetirementScreenDisplay.withdrawalStartsAtAge(d.birthMonth, d.withdrawalAge, r))
                put("stopSummary", RetirementDisplay.wizardStopSummary(r))
                put("review", buildJsonObject {
                    put("nameAndBirth", review.nameAndBirth); put("pay", review.pay); put("balance", review.balance); put("stop", review.stop)
                    put("years", review.years); put("projection", review.projection)
                    put("projectionEmphasis", buildJsonArray { review.projectionEmphasis.forEach { add(JsonPrimitive(it)) } })
                })
            })
        }
    }

    // ---------- Add person wizard ----------

    private fun action(type: String, f: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}) = buildJsonObject { put("type", type); f() }

    private fun pickBirth(m: YearMonth) = RetirementWizardAction.PickBirth(m) to action("birth") { put("month", m.toString()) }
    private fun pickStop(m: YearMonth) = RetirementWizardAction.PickStop(m) to action("stop") { put("month", m.toString()) }
    private val next = RetirementWizardAction.Next to action("next")
    private val back = RetirementWizardAction.Back to action("back")
    private val fix = RetirementWizardAction.FixWithdrawalAge to action("fix")
    private fun name(t: String) = RetirementWizardAction.NameText(t) to action("name") { put("text", t) }
    private fun balance(t: String) = RetirementWizardAction.BalanceText(t) to action("balance") { put("text", t) }
    private fun age(d: Int) = RetirementWizardAction.StepWithdrawalAge(d) to action("age") { put("delta", d) }
    private fun years(n: Int) = RetirementWizardAction.SetYears(n) to action("years") { put("years", n) }
    private fun goTo(s: RetirementWizardStep) = RetirementWizardAction.GoTo(s) to action("goto") { put("step", s.name.lowercase()) }
    private fun pay(f: RetirementPayForm) = RetirementWizardAction.PayChange(f) to action("pay") {
        put("form", buildJsonObject {
            put("salaryText", f.salaryText); put("contributionText", f.contributionText); put("matchText", f.matchText)
            put("matchUpToText", f.matchUpToText); put("pensionText", f.pensionText)
            put("salaryError", f.salaryError); put("contributionError", f.contributionError); put("matchError", f.matchError)
            put("matchUpToError", f.matchUpToError); put("pensionError", f.pensionError)
            put("contributionKind", f.contributionKind.wire); put("contributionAmountText", f.contributionAmountText)
            put("matchKind", f.matchKind.wire); put("matchAmountText", f.matchAmountText)
        })
    }

    private fun answers(a: RetirementWizardAnswers) = buildJsonObject {
        put("step", a.step.name.lowercase()); put("fromReview", a.fromReview); put("name", a.name); put("nameError", a.nameError)
        put("birth", a.birth?.toString()); put("birthError", a.birthError)
        put("pay", buildJsonObject {
            put("salaryText", a.pay.salaryText); put("contributionText", a.pay.contributionText); put("matchText", a.pay.matchText)
            put("matchUpToText", a.pay.matchUpToText); put("pensionText", a.pay.pensionText)
            put("salaryError", a.pay.salaryError); put("contributionError", a.pay.contributionError); put("matchError", a.pay.matchError)
            put("matchUpToError", a.pay.matchUpToError); put("pensionError", a.pay.pensionError)
            put("contributionKind", a.pay.contributionKind.wire); put("contributionAmountText", a.pay.contributionAmountText)
            put("matchKind", a.pay.matchKind.wire); put("matchAmountText", a.pay.matchAmountText)
        })
        put("balanceText", a.balanceText); put("balanceError", a.balanceError); put("stop", a.stop?.toString())
        put("withdrawalAge", a.withdrawalAge); put("withdrawalAgeSet", a.withdrawalAgeSet); put("years", a.years)
        put("accountIds", buildJsonArray { a.accountIds.forEach { add(JsonPrimitive(it)) } })
    }

    private fun wizard(): JsonElement = buildJsonArray {
        val kellyPay = RetirementPayForm.from(kelly.toDraft())
        val scripts = listOf(
            "Kelly, every check" to listOf(
                next, name("Kelly"), next, pickBirth(YearMonth(1981, 7)), next,
                pay(RetirementPayForm("", "4", "75", "4", "0")), next,
                pay(kellyPay.copy(contributionKind = ContributionKind.Amount, contributionAmountText = "500")),
                pay(kellyPay.copy(matchKind = ContributionKind.Amount, matchAmountText = "200")), pay(kellyPay), next,
                balance("abc"), next, balance("416,672.81"), next,
                pickStop(YearMonth(2043, 7)), next, fix, pickStop(YearMonth(2037, 7)), age(-1), age(-1), next,
                years(35), years(0), years(99), years(40), next,
                goTo(RetirementWizardStep.Pay), next, goTo(RetirementWizardStep.Balance), balance(""), next, balance("416,672.81"), next, next,
            ),
            "Older than the default age" to listOf(
                name("  Ann "), pickBirth(YearMonth(1950, 1)), next, back, back, age(-1), next, next, balance("5"), next, age(-1), age(1), next, next,
            ),
            "A stepped age survives a new birth month" to listOf(
                name("Lee"), pickBirth(YearMonth(1990, 3)), age(2), pickBirth(YearMonth(1955, 3)), pickBirth(YearMonth(1990, 3)), age(1),
            ),
        )
        scripts.forEach { (title, steps) ->
            var a = RetirementWizardAnswers()
            add(buildJsonObject {
                put("name", title)
                put("steps", buildJsonArray {
                    steps.forEach { (act, json) ->
                        a = RetirementWizard.reduce(a, act, today)
                        add(buildJsonObject {
                            put("action", json)
                            put("answers", answers(a))
                            put("stopMonth", RetirementWizard.stopMonth(a, today)?.toString())
                            put("withdrawalFixAge", RetirementWizard.withdrawalFixAge(a, today)?.let(::JsonPrimitive) ?: JsonNull)
                            put("withdrawalFix", RetirementWizard.draft(a, today)?.let { RetirementDisplay.withdrawalFix(it.asPerson(), today) }?.let { f ->
                                buildJsonObject { put("text", f.text); put("button", f.button); put("age", f.age) }
                            } ?: JsonNull)
                            put("valid", buildJsonObject { RetirementWizardStep.entries.forEach { s -> put(s.name.lowercase(), RetirementWizard.isValid(a, s, today)) } })
                            put("firstInvalid", RetirementWizard.firstInvalid(a, today)?.name?.lowercase())
                            put("draft", RetirementWizard.draft(a, today)?.let { QualitySpendJson.encodeToJsonElement(it.toCreateRequest()) } ?: JsonNull)
                            put("readyToSave", RetirementWizard.readyToSave(a, today)?.let { QualitySpendJson.encodeToJsonElement(it.toCreateRequest()) } ?: JsonNull)
                            put("ageToday", RetirementWizard.draft(a, today)?.let { RetirementDisplay.ageTodayText(it.asPerson(), today) })
                            a.birth?.let { b ->
                                val ages = RetirementInput.wizardAgeRange(b, today)
                                val stops = RetirementInput.wizardStopRange(b, today)
                                put("ageRange", buildJsonArray { add(JsonPrimitive(ages.first)); add(JsonPrimitive(ages.last)) })
                                put("stopRange", buildJsonArray { add(JsonPrimitive(stops.start.toString())); add(JsonPrimitive(stops.endInclusive.toString())) })
                            }
                        })
                    }
                })
            })
        }
    }

    // ---------- Previews ----------

    /** RetirementService.preview: [req]'s settings and people overrides on [base] (a new person takes the first free position). */
    private fun preview(base: Retirement, req: RetirementPreviewRequest): RetirementDto {
        val s = req.settings
        val settings = RetirementSettings(s?.roiBeforeBp ?: base.settings.roiBeforeBp, s?.roiAfterBp ?: base.settings.roiAfterBp, s?.taxRateBp ?: base.settings.taxRateBp)
        val people = base.people.toMutableList()
        for (p in req.people) {
            val id = p.id
            if (id != null) {
                val at = people.indexOfFirst { it.id == id }
                val o = people[at]
                people[at] = o.copy(
                    name = p.name?.trim() ?: o.name,
                    birthMonth = p.birthMonth?.let(YearMonth::parse) ?: o.birthMonth,
                    salary = p.salaryCents?.let(::Money) ?: o.salary,
                    contributionBp = p.contributionBp ?: o.contributionBp,
                    matchBp = p.matchBp ?: o.matchBp,
                    matchUpToBp = p.matchUpToBp ?: o.matchUpToBp,
                    pensionBp = p.pensionBp ?: o.pensionBp,
                    balance = p.balanceCents?.let(::Money) ?: o.balance,
                    stopWorkMonth = p.stopWorkMonth?.let(YearMonth::parse) ?: o.stopWorkMonth,
                    withdrawalAge = p.withdrawalAge ?: o.withdrawalAge,
                    retirementYears = p.retirementYears ?: o.retirementYears,
                    contributionKind = p.contributionKind?.let(ContributionKind::parse) ?: o.contributionKind,
                    contributionMonthly = p.contributionMonthlyCents?.let(::Money) ?: o.contributionMonthly,
                    matchKind = p.matchKind?.let(ContributionKind::parse) ?: o.matchKind,
                    matchMonthly = p.matchMonthlyCents?.let(::Money) ?: o.matchMonthly,
                )
            } else {
                val position = (0 until RetirementMath.MAX_PEOPLE).first { pos -> people.none { it.position == pos } }
                people += RetirementPerson(
                    "preview-$position", position, p.name!!.trim(), YearMonth.parse(p.birthMonth!!), Money(p.salaryCents!!), p.contributionBp ?: 0,
                    p.matchBp ?: 0, p.matchUpToBp ?: 0, p.pensionBp ?: 0, Money(p.balanceCents!!), data.now, YearMonth.parse(p.stopWorkMonth!!),
                    p.withdrawalAge!!, p.retirementYears!!, ContributionKind.parse(p.contributionKind ?: "percent"),
                    Money(p.contributionMonthlyCents ?: 0), ContributionKind.parse(p.matchKind ?: "percent"), Money(p.matchMonthlyCents ?: 0),
                )
            }
        }
        people.sortBy { it.position }
        return wire(Retirement(settings, people))
    }

    /** A saved person with no money: the household without them (the delete dialog; the wizard's review of someone new). */
    private fun zeroed(id: String) = RetirementPreviewPersonDto(id = id, salaryCents = 0, contributionBp = 0, matchBp = 0, pensionBp = 0, balanceCents = 0, contributionMonthlyCents = 0, matchMonthlyCents = 0)

    private fun newPerson(d: RetirementPersonDraft) = RetirementPreviewPersonDto(
        name = d.name.trim(), birthMonth = d.birthMonth.toString(), salaryCents = d.salary.cents, contributionBp = d.contributionBp, matchBp = d.matchBp,
        matchUpToBp = d.matchUpToBp, pensionBp = d.pensionBp, balanceCents = d.balance.cents, stopWorkMonth = d.stopWorkMonth.toString(),
        withdrawalAge = d.withdrawalAge, retirementYears = d.retirementYears, contributionKind = d.contributionKind.wire,
        contributionMonthlyCents = d.contributionMonthly.cents, matchKind = d.matchKind.wire, matchMonthlyCents = d.matchMonthly.cents,
    )

    private fun previews(): JsonElement {
        val full = data.retirement
        val mattOnly = full.copy(people = listOf(matt))
        val kellyDraft = kelly.toDraft()
        val cases = listOf(
            "full" to (full to RetirementPreviewRequest(settings = UpdateRetirementSettingsRequest(roiBeforeBp = 750))),
            "full" to (full to RetirementPreviewRequest(settings = UpdateRetirementSettingsRequest(roiBeforeBp = 800))),
            "full" to (full to RetirementPreviewRequest(settings = UpdateRetirementSettingsRequest(roiAfterBp = 550))),
            "full" to (full to RetirementPreviewRequest(settings = UpdateRetirementSettingsRequest(taxRateBp = 2_500))),
            "full" to (full to RetirementPreviewRequest(people = listOf(RetirementPreviewPersonDto(id = kelly.id, retirementYears = 35)))),
            "full" to (full to RetirementPreviewRequest(people = listOf(zeroed(matt.id)))),
            "full" to (full to RetirementPreviewRequest(people = listOf(zeroed(kelly.id)))),
            // The wizard on Matt's own plan, step by step to Kelly as the fixture has her: the default stop month and
            // years first, then her stop month, then her years.
            "matt" to (mattOnly to RetirementPreviewRequest(people = listOf(zeroed(matt.id), newPerson(kellyDraft.copy(stopWorkMonth = YearMonth(2041, 7), retirementYears = 30))))),
            "matt" to (mattOnly to RetirementPreviewRequest(people = listOf(zeroed(matt.id), newPerson(kellyDraft.copy(retirementYears = 30))))),
            "matt" to (mattOnly to RetirementPreviewRequest(people = listOf(zeroed(matt.id), newPerson(kellyDraft)))),
        )
        return buildJsonArray {
            cases.forEach { (base, pair) ->
                val (plan, req) = pair
                add(buildJsonObject {
                    put("base", base)
                    put("request", QualitySpendJson.encodeToJsonElement(req))
                    put("response", QualitySpendJson.encodeToJsonElement(preview(plan, req)))
                })
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private val prettyJson = Json { prettyPrint = true; prettyPrintIndent = "  " }

    private fun pretty(e: JsonElement): String = prettyJson.encodeToString(JsonElement.serializer(), e) + "\n"
}
