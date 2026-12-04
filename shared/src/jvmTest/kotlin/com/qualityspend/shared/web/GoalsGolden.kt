package com.qualityspend.shared.web

import com.qualityspend.shared.api.PaycheckCandidateDto
import com.qualityspend.shared.api.PaycheckDepositDto
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.api.SavingsEntryDto
import com.qualityspend.shared.api.SavingsEntryPage
import com.qualityspend.shared.api.SavingsGoalDto
import com.qualityspend.shared.display.GoalFormInput
import com.qualityspend.shared.display.GoalHistoryWindow
import com.qualityspend.shared.display.accountName
import com.qualityspend.shared.display.check
import com.qualityspend.shared.display.display
import com.qualityspend.shared.display.editorAccountOptions
import com.qualityspend.shared.display.freesText
import com.qualityspend.shared.display.moneyLeftDisplay
import com.qualityspend.shared.display.pickerSubtitle
import com.qualityspend.shared.display.positiveAmountText
import com.qualityspend.shared.display.subtitle
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalPayment
import com.qualityspend.shared.model.GoalSchedule
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.IncreaseKind
import com.qualityspend.shared.model.IncreasePlan
import com.qualityspend.shared.model.AutoIncrease
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.PaycheckSchedule
import com.qualityspend.shared.model.SavingsEntry
import com.qualityspend.shared.model.SavingsGoal
import com.qualityspend.shared.model.afterPaying
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.model.toDto
import com.qualityspend.shared.model.withDerived
import com.qualityspend.shared.repo.changesFrom
import com.qualityspend.shared.repo.createRequest
import kotlinx.datetime.LocalDate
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
 * Savings goals and Pay from savings (web phase P4b), kept out of [WebGolden] like [RulesGolden]: the goal panel's
 * strings for Couch and Summer trip (and paused, completed and no-account variants) from the server's `derived`,
 * history lines and the "Show all" window, the editor's Save check (shared [check]) with what Save sends (create and
 * edit), the form read back from a goal, the paycheck picker's subtitles, the Pay from savings picker and Keep / Take
 * out words. Also the wire fixtures the web's mocked API serves: goals, ledgers and paycheck candidates.
 */
object GoalsGolden {
    private val data = FakeQualitySpendData()
    private val today = data.today
    private val accounts = data.connections.flatMap { it.accounts }

    fun files(): Map<String, String> = linkedMapOf(
        "web/test/fixtures/goals.json" to pretty(QualitySpendJson.encodeToJsonElement(data.goals.map { wire(it) })),
        "web/test/fixtures/goal-entries.json" to pretty(entriesFixture()),
        "web/test/fixtures/paycheck-candidates.json" to pretty(QualitySpendJson.encodeToJsonElement(candidates())),
        "web/test/golden/goals.json" to pretty(goals()),
    )

    /** A goal as `GET /v1/goals` sends it: with the server's derived values as of [today]. */
    private fun wire(g: SavingsGoal): SavingsGoalDto =
        g.toDto().withDerived(today, accountCanHold = accounts.any { it.id == g.accountId && it.canHoldGoal })

    private fun SavingsEntry.wire() = SavingsEntryDto(id, goalId, kind.wire, amount.cents, onDate.toString(), transactionId, note, createdAt.toString(), fromPaycheck)

    private fun ledger(goalId: String) = data.goalEntries[goalId].orEmpty().sortedWith(compareByDescending<SavingsEntry> { it.onDate }.thenByDescending { it.createdAt })

    private fun entriesFixture(): JsonObject = buildJsonObject {
        data.goals.forEach { g -> put(g.id, QualitySpendJson.encodeToJsonElement(SavingsEntryPage(ledger(g.id).map { it.wire() }, null))) }
    }

    private fun candidates(): List<PaycheckCandidateDto> = data.paycheckCandidates[FakeQualitySpendData.ACCOUNT_SAMPLE].orEmpty().map { c ->
        PaycheckCandidateDto(c.payer, c.name, c.cadenceDays, c.recent.map { PaycheckDepositDto(it.date.toString(), it.amount.cents) })
    }

    private fun goals(): JsonObject = buildJsonObject {
        put("today", today.toString())
        val couch = data.couch
        val trip = data.trip
        val increasing = couch.copy(increase = AutoIncrease(IncreasePlan(IncreaseKind.Percent, 500, 12), LocalDate(2027, 5, 20)))
        val panels = listOf(
            "Couch" to couch,
            "Summer trip" to trip,
            "Couch paused" to couch.copy(savingPaused = true),
            "Couch increasing" to increasing,
            "Couch without an account" to couch.copy(accountId = null),
            "Couch completed" to couch.copy(status = GoalStatus.Completed),
            "Trip kept" to trip.copy(kept = true, saved = Money(15_000)),
            "Empty" to couch.copy(id = "goal-new", name = "Bike", saved = Money.ZERO, scheduledThrough = null),
        )
        put("panels", buildJsonArray {
            panels.forEach { (name, g) ->
                val dto = wire(g)
                val d = dto.toDomain().display(today, accounts)
                add(buildJsonObject {
                    put("name", name)
                    put("goal", QualitySpendJson.encodeToJsonElement(dto))
                    put("title", d.name); put("savedText", d.savedText); put("ofText", d.ofText); put("statusText", d.statusText)
                    put("progressLine", d.progressLine); put("percent", d.percent); put("reached", d.reached)
                    put("completed", g.status == GoalStatus.Completed); put("paused", d.paused); put("savingPaused", d.savingPaused)
                    put("accountText", g.accountName(accounts)); put("canTakeOut", d.canWithdraw); put("canPause", d.canPause)
                    put("canPayFrom", d.canPayFrom); put("freesText", g.freesText); put("increaseText", d.increaseText)
                    put("accessibilityText", d.accessibilityText); put("barLabel", d.barLabel); put("barState", d.barState)
                })
            }
        })

        put("entries", buildJsonArray {
            val extra = listOf(
                SavingsEntry("e-out", couch.id, com.qualityspend.shared.model.EntryKind.Withdrawal, Money(-5_000), LocalDate(2026, 11, 20), note = "  new tires ", createdAt = data.now),
                SavingsEntry("e-paid", couch.id, com.qualityspend.shared.model.EntryKind.Paid, Money(-21_263), LocalDate(2025, 12, 3), transactionId = "t1", createdAt = data.now),
                SavingsEntry("e-pay", couch.id, com.qualityspend.shared.model.EntryKind.Scheduled, Money(10_000), LocalDate(2026, 11, 27), createdAt = data.now, fromPaycheck = true),
            )
            (ledger(couch.id) + ledger(trip.id).take(2) + extra).forEach { e ->
                val d = e.display(today)
                add(buildJsonObject {
                    put("entry", QualitySpendJson.encodeToJsonElement(e.wire()))
                    put("title", d.title); put("amountText", d.amountText); put("dateText", d.dateText)
                    put("note", d.note); put("added", d.added); put("accessibilityText", d.accessibilityText)
                })
            }
        })

        put("historyWindows", buildJsonArray {
            listOf(Triple(7, false, false), Triple(7, true, false), Triple(3, false, false), Triple(50, false, true), Triple(50, true, true), Triple(5, false, false), Triple(0, false, false))
                .forEach { (loaded, all, more) ->
                    val w = GoalHistoryWindow.of(loaded, all, more)
                    add(buildJsonObject {
                        put("loaded", loaded); put("showingAll", all); put("serverHasMore", more)
                        put("shown", w.shown); put("more", w.more); put("showAll", w.showAll); put("hasMore", w.hasMore)
                    })
                }
        })

        val acme = PaycheckSchedule("acme corp payroll", "Acme Corp Payroll", 1, 0, LocalDate(2026, 11, 27), 14)
        val forms = listOf(
            Triple("empty", GoalFormInput(), true),
            Triple("valid day", GoalFormInput("  Couch ", "5,000", FakeQualitySpendData.ACCOUNT_SAMPLE, amountText = "200", dayText = "1"), true),
            Triple("last day", GoalFormInput("Couch", "5000", FakeQualitySpendData.ACCOUNT_SAMPLE, amountText = "200", dayText = "", lastDay = true), true),
            Triple("bad day", GoalFormInput("Couch", "5000", FakeQualitySpendData.ACCOUNT_SAMPLE, amountText = "200", dayText = "29"), true),
            Triple("too large", GoalFormInput("Couch", "20000000", FakeQualitySpendData.ACCOUNT_SAMPLE, amountText = "10000001"), true),
            Triple("long name", GoalFormInput("A".repeat(GoalMath.NAME_MAX + 1), "10", FakeQualitySpendData.ACCOUNT_SAMPLE, amountText = "1"), true),
            Triple("auto save off", GoalFormInput("Gift", "100", FakeQualitySpendData.ACCOUNT_SAMPLE, autoSave = false, dayText = "", increaseOn = true), true),
            Triple("paycheck missing", GoalFormInput("Trip", "100", FakeQualitySpendData.ACCOUNT_SAMPLE, amountText = "10", schedule = GoalSchedule.Paycheck, dayText = "", everyText = "99"), true),
            Triple("paycheck", GoalFormInput("Trip", "3000", FakeQualitySpendData.ACCOUNT_SAMPLE, amountText = "100", schedule = GoalSchedule.Paycheck, paycheck = acme, everyText = "2"), true),
            Triple("increase percent", GoalFormInput("Trip", "3000", FakeQualitySpendData.ACCOUNT_SAMPLE, amountText = "100", increaseOn = true, increaseText = "2.5", increaseMonthsText = "6"), true),
            Triple("increase bad", GoalFormInput("Trip", "3000", FakeQualitySpendData.ACCOUNT_SAMPLE, amountText = "100", increaseOn = true, increaseText = "150", increaseMonthsText = "0"), true),
            Triple("increase amount", GoalFormInput("Trip", "3000", FakeQualitySpendData.ACCOUNT_SAMPLE, amountText = "100", increaseOn = true, increaseKind = IncreaseKind.Amount, increaseText = "25.50", increaseMonthsText = "12"), true),
            Triple("increase amount bad", GoalFormInput("Trip", "3000", FakeQualitySpendData.ACCOUNT_SAMPLE, amountText = "100", increaseOn = true, increaseKind = IncreaseKind.Amount, increaseText = "", increaseMonthsText = "12"), true),
            Triple("no account, edit", GoalFormInput("Couch", "5000", null, amountText = "200"), false),
        )
        put("forms", buildJsonArray {
            forms.forEach { (name, input, required) ->
                val c = input.check(required)
                add(buildJsonObject {
                    put("name", name); put("input", inputJson(input)); put("accountRequired", required)
                    put("problems", buildJsonObject { c.problems.forEach { (f, p) -> put(lowerFirst(f.name), lowerFirst(p.name)) } })
                    put("create", c.draft?.createRequest()?.let { QualitySpendJson.encodeToJsonElement(it) } ?: JsonNull)
                })
            }
        })

        // Edit Couch: what Save sends (only what changed), from the form read back and then edited.
        val couchForm = GoalFormInput.from(couch)
        val edits = listOf(
            "unchanged" to couchForm,
            "renamed" to couchForm.copy(name = "Sofa"),
            "new amount and day" to couchForm.copy(amountText = "250", dayText = "", lastDay = true),
            "auto save off" to couchForm.copy(autoSave = false),
            "to paychecks with an increase" to couchForm.copy(schedule = GoalSchedule.Paycheck, paycheck = acme, everyText = "1", increaseOn = true, increaseText = "5"),
        )
        put("edits", buildJsonArray {
            edits.forEach { (name, input) ->
                add(buildJsonObject {
                    put("name", name); put("goalId", couch.id); put("input", inputJson(input))
                    put("update", QualitySpendJson.encodeToJsonElement(input.check().draft!!.changesFrom(couch)))
                })
            }
            // Turning an increase off sends kind "off".
            val inc = increasing
            add(buildJsonObject {
                put("name", "increase off"); put("goalId", inc.id); put("goal", QualitySpendJson.encodeToJsonElement(wire(inc)))
                val input = GoalFormInput.from(inc).copy(increaseOn = false)
                put("input", inputJson(input))
                put("update", QualitySpendJson.encodeToJsonElement(input.check().draft!!.changesFrom(inc)))
            })
        })

        val paycheckGoal = trip.copy(
            paycheck = acme.copy(every = 2),
            increase = AutoIncrease(IncreasePlan(IncreaseKind.Percent, 250, 6), LocalDate(2027, 2, 1)),
        )
        val amountGoal = couch.copy(
            autoSave = false, contribution = Money(2_550), scheduleDay = GoalMath.LAST_DAY,
            increase = AutoIncrease(IncreasePlan(IncreaseKind.Amount, 2_550, 1), LocalDate(2026, 12, 1)),
        )
        put("fromGoal", buildJsonArray {
            listOf(couch, paycheckGoal, amountGoal).forEach { g ->
                add(buildJsonObject {
                    put("goal", QualitySpendJson.encodeToJsonElement(wire(g)))
                    put("input", inputJson(GoalFormInput.from(g)))
                })
            }
        })

        put("positiveAmounts", buildJsonArray {
            listOf("50", "50.5", "1,200", "$12", "0", "", "lots", "-5", "0.01").forEach { t ->
                add(buildJsonObject { put("text", t); put("label", positiveAmountText(t)) })
            }
        })

        put("paycheckSubtitles", buildJsonArray {
            data.paycheckCandidates[FakeQualitySpendData.ACCOUNT_SAMPLE].orEmpty().forEachIndexed { i, c ->
                add(buildJsonObject { put("payer", c.payer); put("index", i); put("subtitle", c.subtitle()) })
            }
            listOf(7, 30, 91, 365, 10, null).forEach { days ->
                val c = data.paycheckCandidates[FakeQualitySpendData.ACCOUNT_SAMPLE]!!.first().copy(cadenceDays = days, recent = listOf(com.qualityspend.shared.model.PaycheckCandidate.Deposit(LocalDate(2026, 11, 3), Money(4_000))))
                add(buildJsonObject {
                    put("candidate", QualitySpendJson.encodeToJsonElement(PaycheckCandidateDto(c.payer, c.name, c.cadenceDays, c.recent.map { PaycheckDepositDto(it.date.toString(), it.amount.cents) })))
                    put("subtitle", c.subtitle())
                })
            }
        })

        put("payPicker", buildJsonArray {
            listOf(couch to Money(21_263), couch to Money(170_000), couch.copy(saved = Money(10_000)) to Money(21_263), trip to Money(300_001)).forEach { (g, purchase) ->
                add(buildJsonObject { put("savedCents", g.saved.cents); put("purchaseCents", purchase.cents); put("subtitle", g.pickerSubtitle(purchase)) })
            }
        })

        put("moneyLeft", buildJsonArray {
            listOf(trip.copy(saved = Money(15_000), kept = true), couch.copy(saved = Money(148_737))).forEach { g ->
                val d = GoalPayment(data.transactions.first(), g, reachedBefore = true).moneyLeftDisplay()
                add(buildJsonObject {
                    put("goal", QualitySpendJson.encodeToJsonElement(wire(g)))
                    put("title", d.title); put("keepText", d.keepText); put("takeOutText", d.takeOutText); put("stillInText", d.stillInText)
                })
            }
        })

        // Pay from savings: what the goal gives (`GoalMath.paidAmount`) and what's asked after (`GoalPayment`).
        put("paidAmounts", buildJsonArray {
            listOf(21_263L to 170_000L, 21_263L to 10_000L, 21_263L to 0L, 5_000L to 5_000L, 300_001L to 300_000L).forEach { (purchase, saved) ->
                add(buildJsonObject {
                    put("purchaseCents", purchase); put("savedCents", saved)
                    put("paidCents", GoalMath.paidAmount(Money(purchase), Money(saved)).cents)
                })
            }
        })
        put("paymentOutcomes", buildJsonArray {
            listOf(
                "reached, money left" to (trip to Money(21_263)),
                "reached and kept, money left" to (trip.copy(saved = Money(15_000), kept = true) to Money(5_000)),
                "active, money left" to (couch to Money(21_263)),
                "active, emptied" to (couch.copy(saved = Money(10_000)) to Money(21_263)),
                "reached, emptied exactly" to (trip to Money(300_000)),
                "completed (closed)" to (couch.copy(status = GoalStatus.Completed) to Money(21_263)),
            ).forEach { (name, case) ->
                val (before, purchase) = case
                val paid = GoalMath.paidAmount(purchase, before.saved)
                val after = before.afterPaying(paid, today)
                val p = GoalPayment(data.transactions.first(), after, reachedBefore = before.status == GoalStatus.Reached)
                add(buildJsonObject {
                    put("name", name)
                    put("statusBefore", before.status.wire)
                    put("reachedBefore", p.reachedBefore)
                    put("after", buildJsonObject { put("status", after.status.wire); put("savedCents", after.saved.cents); put("kept", after.kept) })
                    put("moneyLeft", p.moneyLeft)
                    put("asksKeepOrTakeOut", p.asksKeepOrTakeOut)
                })
            }
        })

        put("accountOptions", buildJsonArray {
            listOf(null, FakeQualitySpendData.ACCOUNT_SAMPLE, "acc-bcu-4417").forEach { current ->
                add(buildJsonObject {
                    put("currentId", current)
                    put("options", buildJsonArray {
                        editorAccountOptions(data.connections, current).forEach { o ->
                            add(buildJsonObject { put("id", o.id); put("title", o.title); put("subtitle", o.subtitle); put("unavailable", o.unavailable) })
                        }
                    })
                })
            }
        })
    }

    private fun inputJson(f: GoalFormInput): JsonObject = buildJsonObject {
        put("name", f.name); put("goalText", f.goalText); put("accountId", f.accountId); put("autoSave", f.autoSave)
        put("amountText", f.amountText); put("schedule", f.schedule.wire); put("dayText", f.dayText); put("lastDay", f.lastDay)
        put("paycheck", f.paycheck?.let { p ->
            buildJsonObject {
                put("payer", p.payer); put("payerName", p.payerName); put("every", p.every); put("counted", p.counted)
                put("lastOn", p.lastOn?.toString()); put("cadenceDays", p.cadenceDays?.let(::JsonPrimitive) ?: JsonNull)
            }
        } ?: JsonNull)
        put("everyText", f.everyText); put("increaseOn", f.increaseOn); put("increaseKind", f.increaseKind.wire)
        put("increaseText", f.increaseText); put("increaseMonthsText", f.increaseMonthsText)
    }

    private fun lowerFirst(s: String) = s.replaceFirstChar { it.lowercase() }

    @OptIn(ExperimentalSerializationApi::class)
    private val prettyJson = Json { prettyPrint = true; prettyPrintIndent = "  " }

    private fun pretty(e: JsonElement): String = prettyJson.encodeToString(JsonElement.serializer(), e) + "\n"
}
