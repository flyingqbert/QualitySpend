package com.qualityspend.shared.web

import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.api.RetirementAccountDto
import com.qualityspend.shared.api.RetirementDto
import com.qualityspend.shared.api.RetirementPausedDto
import com.qualityspend.shared.api.RetirementPersonDto
import com.qualityspend.shared.api.RetirementReleasedDto
import com.qualityspend.shared.api.RetirementSettingsDto
import com.qualityspend.shared.display.AmountVisibility
import com.qualityspend.shared.display.RetirementAccountSection
import com.qualityspend.shared.display.RetirementBalanceDisplay as D
import com.qualityspend.shared.display.RetirementBalanceSheet
import com.qualityspend.shared.display.RetirementBalanceTotal
import com.qualityspend.shared.display.RetirementCountsToward
import com.qualityspend.shared.display.RetirementSheet
import com.qualityspend.shared.display.RetirementSheetUi
import com.qualityspend.shared.display.retirementSheetUi
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_401K
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_EMPOWER
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_IRA
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_ROTH
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.PERSON_KELLY
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.PERSON_MATT
import com.qualityspend.shared.model.ConnectionStatus
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Retirement
import com.qualityspend.shared.model.RetirementAccount
import com.qualityspend.shared.model.RetirementBalanceSource
import com.qualityspend.shared.model.RetirementLinkOutcome
import com.qualityspend.shared.model.RetirementLinkStep
import com.qualityspend.shared.model.RetirementUndo
import com.qualityspend.shared.model.RetirementMath
import com.qualityspend.shared.model.RetirementPauseReason
import com.qualityspend.shared.model.RetirementPaused
import com.qualityspend.shared.model.RetirementPayForm
import com.qualityspend.shared.model.RetirementPerson
import com.qualityspend.shared.model.RetirementReleaseKind
import com.qualityspend.shared.model.RetirementReleased
import com.qualityspend.shared.model.RetirementWizard
import com.qualityspend.shared.model.RetirementWizardAction
import com.qualityspend.shared.model.RetirementWizardAnswers
import com.qualityspend.shared.model.RetirementWizardStep
import com.qualityspend.shared.model.projectionDto
import com.qualityspend.shared.model.toCreateRequest
import com.qualityspend.shared.model.withLink
import com.qualityspend.shared.model.withoutLink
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
import kotlin.time.Instant

/**
 * Retirement balances from Plaid on the web (design/retirement-balances/plan.md, phase R4): what shared
 * `RetirementBalanceDisplay`, `Retirement.withLink` / `withoutLink` and the wizard's account ticks say for a set of plans
 * as `GET /v1/retirement` sends them. `web/test/golden/retirement-linked.json`; `src/display/retirementBalance.ts` and
 * `retirementWizard.ts` are tested against it (`test/golden-retirement-linked.test.ts`), and the e2e mock serves its
 * `e2e` plans. Part of [WebGolden.files], so `WebGoldenTest` keeps it fresh.
 */
object RetirementLinkedGolden {
    private val data = FakeQualitySpendData()
    private val now: Instant = data.now
    private val zone = TimeZone.UTC
    private val today: YearMonth = data.month
    private const val OWNER = "Matt"

    fun files(): Map<String, String> = linkedMapOf("web/test/golden/retirement-linked.json" to pretty(golden()))

    // ---------- Plans ----------

    private val typed = data.retirement
    private val linked = data.retirementLinked

    private fun Retirement.mapPerson(id: String, f: (RetirementPerson) -> RetirementPerson) = copy(people = people.map { if (it.id == id) f(it) else it })

    private fun mattPaused(reason: RetirementPauseReason) = linked.mapPerson(PERSON_MATT) {
        it.copy(balanceSource = RetirementBalanceSource.Paused, paused = RetirementPaused(reason, ACCOUNT_ROTH, "item-vanguard", "Vanguard", "Roth IRA ••0912"))
    }

    private val plans: List<Pair<String, Retirement>> = listOf(
        "Typed with accounts" to typed,
        "No accounts" to typed.copy(eligibleAccounts = emptyList()),
        "Linked" to linked,
        "Linked one" to linked.withoutLink(PERSON_MATT, ACCOUNT_ROTH, now)!!.retirement,
        "As of" to linked.withoutLink(PERSON_MATT, ACCOUNT_401K, now)!!.retirement,
        "Paused hidden" to mattPaused(RetirementPauseReason.Hidden).let { r -> r.copy(eligibleAccounts = r.eligibleAccounts.filterNot { it.accountId == ACCOUNT_ROTH }) },
        "Paused missing" to mattPaused(RetirementPauseReason.Missing),
        "Paused no balance" to mattPaused(RetirementPauseReason.NoBalance).let { r ->
            r.copy(eligibleAccounts = r.eligibleAccounts.map { if (it.accountId == ACCOUNT_ROTH) it.copy(balance = null) else it })
        },
        "Kelly missing" to linked.mapPerson(PERSON_KELLY) { it.copy(paused = it.paused!!.copy(reason = RetirementPauseReason.Missing)) },
        "Released unlinked" to typed.mapPerson(PERSON_MATT) {
            it.copy(balanceUpdatedAt = Instant.parse("2026-11-14T12:00:00Z"), released = RetirementReleased(now, RetirementReleaseKind.Unlinked, "Fidelity"))
        },
        "Moved release" to linked.withLink(PERSON_MATT, ACCOUNT_IRA, Instant.parse("2026-11-28T20:00:00Z"))!!.retirement,
        "Kelly two" to linked.withLink(PERSON_KELLY, ACCOUNT_EMPOWER, now)!!.retirement,
        "Typed re-auth" to typed.copy(eligibleAccounts = typed.eligibleAccounts.map { if (it.accountId == ACCOUNT_IRA) it.copy(itemStatus = ConnectionStatus.NeedsReauth) else it }),
        "Negative" to linked.copy(eligibleAccounts = linked.eligibleAccounts.map { if (it.accountId == ACCOUNT_ROTH) it.copy(balance = Money(-12_000)) else it }),
        "Nobody" to typed.copy(people = emptyList()),
    )

    private fun plan(name: String) = plans.first { it.first == name }.second

    // ---------- Wire ----------

    private fun personWire(p: RetirementPerson) = RetirementPersonDto(
        p.id, p.position, p.name, p.birthMonth.toString(), p.salary.cents, p.contributionBp, p.matchBp, p.matchUpToBp,
        p.pensionBp, p.balance.cents, p.balanceUpdatedAt.toString(), p.stopWorkMonth.toString(), p.withdrawalAge, p.retirementYears,
        p.contributionKind.wire, p.contributionMonthly.cents, p.matchKind.wire, p.matchMonthly.cents,
        balanceSource = p.balanceSource.wire,
        balanceAsOf = p.balanceAsOf,
        paused = p.paused?.let { RetirementPausedDto(it.reason.wire, it.accountId, it.itemId, it.institutionName, it.accountLabel) },
        released = p.released?.let { RetirementReleasedDto(it.at.toString(), it.kind.wire, it.name) },
        accountIds = p.accountIds,
        growsFrom = p.growsFrom?.toString(),
    )

    private fun accountWire(a: RetirementAccount) = RetirementAccountDto(
        a.accountId, a.label, a.mask, a.institutionName, a.unmarked, a.balance?.cents, a.balanceDate?.toString(), a.balanceAsOf, a.personId, a.itemStatus.wire,
    )

    /** `GET /v1/retirement` for [r], with the server's projection. */
    private fun wire(r: Retirement) = RetirementDto(
        RetirementSettingsDto(r.settings.roiBeforeBp, r.settings.roiAfterBp, r.settings.taxRateBp),
        r.people.map(::personWire),
        projection = if (r.people.isEmpty()) null else RetirementMath.projectionDto(r.people, r.settings, today),
        eligibleAccounts = r.eligibleAccounts.map(::accountWire),
    )

    private fun json(r: Retirement) = QualitySpendJson.encodeToJsonElement(wire(r))

    /** What an optimistic link leaves: the people and accounts (the projection waits for the server). */
    private fun after(r: Retirement) = buildJsonObject {
        put("people", QualitySpendJson.encodeToJsonElement(r.people.map(::personWire)))
        put("eligibleAccounts", QualitySpendJson.encodeToJsonElement(r.eligibleAccounts.map(::accountWire)))
    }

    // ---------- Display models ----------

    private fun lower(e: Enum<*>) = e.name.replaceFirstChar { it.lowercase() }

    private fun total(t: RetirementBalanceTotal?) = t?.let {
        buildJsonObject { put("label", it.label); put("detail", it.detail); put("amount", it.amount); put("spoken", it.spoken) }
    } ?: JsonNull

    private fun sections(list: List<RetirementAccountSection>) = buildJsonArray {
        list.forEach { s ->
            add(buildJsonObject {
                put("header", s.header)
                put("rows", buildJsonArray {
                    s.rows.forEach { r ->
                        add(buildJsonObject {
                            put("accountId", r.accountId); put("title", r.title); put("subtitle", r.subtitle); put("amount", r.amount)
                            put("checked", r.checked); put("checkable", r.checkable); put("spoken", r.spoken); put("moveAction", r.moveAction)
                        })
                    }
                })
            })
        }
    }

    private fun sheet(s: RetirementBalanceSheet?): JsonElement = s?.let {
        buildJsonObject {
            put("title", it.title); put("subtitle", it.subtitle); put("source", it.source.wire); put("order", lower(it.order))
            put("focusField", it.focusField); put("note", it.note)
            put("paused", it.paused?.let { p ->
                buildJsonObject {
                    put("reason", p.reason.wire); put("isReauth", p.isReauth); put("hiddenIcon", p.hiddenIcon); put("title", p.title)
                    put("body", p.body); put("fixLabel", p.fixLabel); put("itemId", p.itemId)
                }
            } ?: JsonNull)
            put("fieldLabel", it.fieldLabel); put("fieldHelper", it.fieldHelper); put("total", total(it.total))
            put("sections", sections(it.sections)); put("helper", it.helper); put("showSave", it.showSave)
        }
    } ?: JsonNull

    private fun counts(c: RetirementCountsToward?): JsonElement = c?.let {
        buildJsonObject {
            put("title", it.title); put("subtitle", it.subtitle); put("sheetTitle", it.sheetTitle); put("sheetSubtitle", it.sheetSubtitle)
            put("options", buildJsonArray { it.options.forEach { o -> add(buildJsonObject { put("personId", o.personId); put("label", o.label); put("selected", o.selected) }) } })
            put("canChange", it.canChange)
        }
    } ?: JsonNull

    private fun settingsRow(r: Retirement, p: RetirementPerson, hide: Boolean) = buildJsonObject {
        val ui = retirementSheetUi(RetirementSheet.Settings(p.id), r, r.settings, today, zone, hideBalances = hide) as RetirementSheetUi.Settings
        val row = D.settingsWithSuffix(ui, p, now, zone).rows.first()
        put("value", row.value)
        put("spoken", row.spokenValue ?: row.value)
    }

    private fun planJson(name: String, r: Retirement) = buildJsonObject {
        put("name", name)
        put("retirement", json(r))
        put("people", buildJsonArray {
            r.people.forEach { p ->
                add(buildJsonObject {
                    put("id", p.id)
                    put("owner", sheet(D.sheet(r, p.id, canEdit = true, ownerName = OWNER, now = now, zone = zone)))
                    put("member", sheet(D.sheet(r, p.id, canEdit = false, ownerName = OWNER, now = now, zone = zone)))
                    put("caption", D.caption(r, p, now, zone)?.let { c -> buildJsonObject { put("text", c.text); put("isReauth", c.isReauth) } } ?: JsonNull)
                    put("settingsSuffix", D.settingsSuffix(p, now, zone))
                    put("settingsShown", settingsRow(r, p, hide = false))
                    put("settingsHidden", settingsRow(r, p, hide = true))
                    put("cardShown", D.cardDescription(r, p, now, zone, AmountVisibility.Shown))
                    put("cardHidden", D.cardDescription(r, p, now, zone, AmountVisibility.Hidden))
                    put("releasedNote", D.releasedNote(r, p, zone))
                    put("lastSynced", D.lastSyncedText(r, p, zone))
                })
            }
        })
        put("countsToward", buildJsonArray {
            (r.eligibleAccounts.map { it.accountId } + "acc-bcu-4417").forEach { id ->
                add(buildJsonObject { put("accountId", id); put("owner", counts(D.countsToward(r, id, true))); put("member", counts(D.countsToward(r, id, false))) })
            }
        })
    }

    // ---------- Links (the optimistic copy, the snackbar and Undo) ----------

    private data class LinkCase(val plan: String, val personId: String, val accountId: String, val linked: Boolean)

    private val linkCases = listOf(
        LinkCase("Typed with accounts", PERSON_MATT, ACCOUNT_401K, true),
        LinkCase("Typed with accounts", PERSON_MATT, ACCOUNT_EMPOWER, true),
        LinkCase("Typed with accounts", PERSON_MATT, ACCOUNT_401K, false),
        LinkCase("Typed with accounts", PERSON_MATT, "nope", true),
        LinkCase("Linked", PERSON_MATT, ACCOUNT_IRA, true),
        LinkCase("Linked", PERSON_MATT, ACCOUNT_ROTH, false),
        LinkCase("Linked", PERSON_KELLY, ACCOUNT_IRA, false),
        LinkCase("Linked", PERSON_KELLY, ACCOUNT_EMPOWER, true),
        LinkCase("Linked", PERSON_KELLY, ACCOUNT_401K, true),
        LinkCase("Linked", PERSON_MATT, ACCOUNT_401K, true),
        LinkCase("Linked one", PERSON_MATT, ACCOUNT_401K, false),
        LinkCase("Linked one", PERSON_MATT, ACCOUNT_ROTH, true),
        LinkCase("Moved release", PERSON_KELLY, ACCOUNT_IRA, true),
        LinkCase("Kelly two", PERSON_MATT, ACCOUNT_IRA, true),
        LinkCase("Typed re-auth", PERSON_KELLY, ACCOUNT_IRA, true),
        LinkCase("Paused hidden", PERSON_MATT, ACCOUNT_401K, false),
        LinkCase("Paused hidden", PERSON_MATT, ACCOUNT_EMPOWER, true),
        LinkCase("Negative", PERSON_MATT, ACCOUNT_401K, false),
        LinkCase("Released unlinked", PERSON_MATT, ACCOUNT_401K, true),
    )

    private fun links() = buildJsonArray {
        linkCases.forEach { c ->
            val r = plan(c.plan)
            val result = if (c.linked) r.withLink(c.personId, c.accountId, now) else r.withoutLink(c.personId, c.accountId, now)
            add(buildJsonObject {
                put("plan", c.plan); put("personId", c.personId); put("accountId", c.accountId); put("linked", c.linked)
                put("after", result?.let { after(it.retirement) } ?: JsonNull)
                put("change", result?.let { buildJsonObject { put("movedFrom", it.change.movedFrom); put("releasedPersonId", it.change.releasedPersonId) } } ?: JsonNull)
                put("outcome", result?.let { D.linkOutcome(it.retirement, c.personId, c.accountId, c.linked, it.change) }?.let { o ->
                    buildJsonObject {
                        put("text", o.text)
                        put("undo", o.undo?.let { u -> buildJsonObject { put("personId", u.personId); put("accountId", u.accountId) } } ?: JsonNull)
                    }
                } ?: JsonNull)
            })
        }
    }

    // ---------- Accounts' "Counts toward retirement" pick ----------

    private data class PickCase(val name: String, val plan: Retirement, val accountId: String, val personId: String?)

    private val ownerGone = linked.copy(people = linked.people.filterNot { it.id == PERSON_MATT })

    private val pickCases = listOf(
        PickCase("same person", linked, ACCOUNT_ROTH, PERSON_MATT),
        PickCase("Not counted", linked, ACCOUNT_ROTH, null),
        PickCase("move", linked, ACCOUNT_ROTH, PERSON_KELLY),
        PickCase("unowned, Not counted", linked, ACCOUNT_EMPOWER, null),
        PickCase("unowned, a person", linked, ACCOUNT_EMPOWER, PERSON_KELLY),
        PickCase("can't count", linked, "acc-bcu-4417", PERSON_MATT),
        PickCase("not in the plan", linked, ACCOUNT_ROTH, "person-gone"),
        PickCase("owner deleted, Not counted", ownerGone, ACCOUNT_ROTH, null),
        PickCase("owner deleted, a person", ownerGone, ACCOUNT_ROTH, PERSON_KELLY),
    )

    private fun picks() = buildJsonArray {
        pickCases.forEach { c ->
            add(buildJsonObject {
                put("name", c.name)
                put("people", buildJsonArray { c.plan.people.forEach { add(JsonPrimitive(it.id)) } })
                put("eligibleAccounts", QualitySpendJson.encodeToJsonElement(c.plan.eligibleAccounts.map(::accountWire)))
                put("accountId", c.accountId); put("personId", c.personId)
                put("pick", D.pickTarget(c.plan, c.accountId, c.personId)?.let { buildJsonObject { put("personId", it.personId); put("linked", it.linked) } } ?: JsonNull)
            })
        }
    }

    // ---------- The wizard's Save: the notice ----------

    private val moveToKelly = RetirementLinkOutcome("401(k) ••3318 moved to Kelly.", RetirementUndo(PERSON_MATT, ACCOUNT_401K))
    private val moveRelease = RetirementLinkOutcome("Roth IRA ••0912 moved to Kelly. Matt's balance is typed in again.", RetirementUndo(PERSON_MATT, ACCOUNT_ROTH))

    private val noticeCases: List<Pair<String, List<RetirementLinkStep>>> = listOf(
        "nothing ticked" to emptyList(),
        "all succeed, nothing to say" to listOf(RetirementLinkStep(null, null), RetirementLinkStep(null, null)),
        "two moves" to listOf(RetirementLinkStep(null, moveToKelly), RetirementLinkStep(null, null), RetirementLinkStep(null, moveRelease)),
        "fail then move" to listOf(RetirementLinkStep("Couldn't reach QualitySpend. Try again.", null), RetirementLinkStep(null, moveToKelly)),
        "move then fail" to listOf(RetirementLinkStep(null, moveToKelly), RetirementLinkStep("This account was just linked to someone else.", null), RetirementLinkStep("Later", null)),
    )

    private fun outcomeJson(o: RetirementLinkOutcome?): JsonElement = o?.let {
        buildJsonObject {
            put("text", it.text)
            put("undo", it.undo?.let { u -> buildJsonObject { put("personId", u.personId); put("accountId", u.accountId) } } ?: JsonNull)
        }
    } ?: JsonNull

    private fun notices() = buildJsonArray {
        noticeCases.forEach { (name, steps) ->
            add(buildJsonObject {
                put("name", name)
                put("steps", buildJsonArray { steps.forEach { st -> add(buildJsonObject { put("error", st.error); put("outcome", outcomeJson(st.outcome)) }) } })
                put("notice", outcomeJson(D.addedNotice(steps)))
            })
        }
    }

    // ---------- Wizard step 3 ----------

    private fun wizardViews() = buildJsonArray {
        for ((planName, ids) in listOf(
            "Typed with accounts" to emptyList(),
            "Typed with accounts" to listOf(ACCOUNT_401K),
            "Typed with accounts" to listOf(ACCOUNT_401K, ACCOUNT_ROTH),
            "Linked" to listOf(ACCOUNT_EMPOWER),
            "Linked" to listOf(ACCOUNT_IRA, ACCOUNT_401K),
            "Negative" to listOf(ACCOUNT_ROTH),
        )) {
            val r = plan(planName)
            add(buildJsonObject {
                put("plan", planName)
                put("accountIds", buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } })
                put("sections", sections(D.wizardSections(r, "Sam", ids, now, zone)))
                put("total", total(D.wizardTotal(r, ids)))
                put("review", if (ids.isEmpty()) JsonNull else JsonPrimitive(D.wizardReview(r, ids)))
                put("tickedTotalCents", D.tickedTotal(r.eligibleAccounts, ids).cents)
            })
        }
    }

    /** Scripted wizard runs with ticks (answers, validity and the draft with the ticked sum). */
    private fun wizardScripts() = buildJsonArray {
        val accounts = typed.eligibleAccounts
        val kellyPay = RetirementPayForm("", "4", "75", "4", "0")
        fun act(type: String, f: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}) = buildJsonObject { put("type", type); f() }
        val steps = listOf(
            RetirementWizardAction.NameText("Kelly") to act("name") { put("text", "Kelly") },
            RetirementWizardAction.PickBirth(YearMonth(1981, 7)) to act("birth") { put("month", "1981-07") },
            RetirementWizardAction.Next to act("next"),
            RetirementWizardAction.PayChange(kellyPay) to act("pay") {
                put("form", buildJsonObject {
                    put("salaryText", ""); put("contributionText", "4"); put("matchText", "75"); put("matchUpToText", "4"); put("pensionText", "0")
                    put("salaryError", null as String?); put("contributionError", null as String?); put("matchError", null as String?)
                    put("matchUpToError", null as String?); put("pensionError", null as String?)
                    put("contributionKind", "percent"); put("contributionAmountText", ""); put("matchKind", "percent"); put("matchAmountText", "")
                })
            },
            RetirementWizardAction.Next to act("next"),
            RetirementWizardAction.Next to act("next"),
            RetirementWizardAction.ToggleAccount(ACCOUNT_IRA) to act("account") { put("accountId", ACCOUNT_IRA) },
            RetirementWizardAction.ToggleAccount(ACCOUNT_401K) to act("account") { put("accountId", ACCOUNT_401K) },
            RetirementWizardAction.ToggleAccount(ACCOUNT_IRA) to act("account") { put("accountId", ACCOUNT_IRA) },
            RetirementWizardAction.ToggleAccount(ACCOUNT_401K) to act("account") { put("accountId", ACCOUNT_401K) },
            RetirementWizardAction.Next to act("next"),
            RetirementWizardAction.ToggleAccount(ACCOUNT_IRA) to act("account") { put("accountId", ACCOUNT_IRA) },
            RetirementWizardAction.Next to act("next"),
            RetirementWizardAction.Next to act("next"),
            RetirementWizardAction.Next to act("next"),
            RetirementWizardAction.GoTo(RetirementWizardStep.Balance) to act("goto") { put("step", "balance") },
            RetirementWizardAction.ToggleAccount(ACCOUNT_EMPOWER) to act("account") { put("accountId", ACCOUNT_EMPOWER) },
            RetirementWizardAction.Next to act("next"),
        )
        var a = RetirementWizardAnswers()
        add(buildJsonObject {
            put("name", "Kelly ticks her IRA")
            put("accounts", QualitySpendJson.encodeToJsonElement(accounts.map(::accountWire)))
            put("steps", buildJsonArray {
                steps.forEach { (action, json) ->
                    a = RetirementWizard.reduce(a, action, today)
                    add(buildJsonObject {
                        put("action", json)
                        put("step", a.step.name.lowercase())
                        put("accountIds", buildJsonArray { a.accountIds.forEach { add(JsonPrimitive(it)) } })
                        put("balanceError", a.balanceError)
                        put("balanceValid", RetirementWizard.isValid(a, RetirementWizardStep.Balance, today))
                        put("tickedTotalCents", RetirementWizard.tickedTotal(a, accounts).cents)
                        put("draft", RetirementWizard.draft(a, today, accounts)?.let { QualitySpendJson.encodeToJsonElement(it.toCreateRequest()) } ?: JsonNull)
                        put("readyToSave", RetirementWizard.readyToSave(a, today, accounts)?.let { QualitySpendJson.encodeToJsonElement(it.toCreateRequest()) } ?: JsonNull)
                    })
                }
            })
        })
    }

    // ---------- Words ----------

    private fun words() = buildJsonObject {
        put("TYPED_FIELD_LABEL", D.TYPED_FIELD_LABEL); put("PAUSED_FIELD_LABEL", D.PAUSED_FIELD_LABEL); put("OR_TYPE_LABEL", D.OR_TYPE_LABEL)
        put("SYNC_HEADER", D.SYNC_HEADER); put("SYNCED_HEADER", D.SYNCED_HEADER); put("UNMARKED_HEADER", D.UNMARKED_HEADER)
        put("TICK_HELPER", D.TICK_HELPER); put("LINKED_HELPER", D.LINKED_HELPER); put("PAUSED_HELPER", D.PAUSED_HELPER)
        put("NO_ACCOUNTS_HELPER", D.NO_ACCOUNTS_HELPER); put("TOTAL_LABEL", D.TOTAL_LABEL); put("WIZARD_BODY", D.WIZARD_BODY)
        put("COUNTS_TITLE", D.COUNTS_TITLE); put("COUNTS_SUBTITLE", D.COUNTS_SUBTITLE); put("NOT_COUNTED", D.NOT_COUNTED)
    }

    private fun dates() = buildJsonArray {
        listOf(
            now to false, Instant.parse("2026-11-28T18:00:00Z") to false, Instant.parse("2026-11-27T15:00:00Z") to false,
            Instant.parse("2026-11-02T15:00:00Z") to false, Instant.parse("2026-11-27T15:00:00Z") to true, Instant.parse("2026-11-28T20:59:00Z") to false,
            Instant.parse("2026-11-28T20:00:00Z") to false, Instant.parse("2025-12-30T23:30:00Z") to true,
        ).forEach { (at, asOf) ->
            add(buildJsonObject {
                put("at", at.toString()); put("asOf", asOf)
                put("text", D.syncedText(at, asOf, now, zone)); put("phrase", D.syncedPhrase(at, asOf, now, zone)); put("relative", D.relative(at, now, zone))
            })
        }
    }

    private fun amounts() = buildJsonArray {
        listOf(0L, -12_000L, 61_240_012L, -1L, 100L).forEach { c -> add(buildJsonObject { put("cents", c); put("text", D.amount(Money(c))) }) }
    }

    private fun golden(): JsonObject = buildJsonObject {
        put("now", now.toString())
        put("zone", zone.id)
        put("ownerName", OWNER)
        put("words", words())
        put("dates", dates())
        put("amounts", amounts())
        put("plans", buildJsonArray { plans.forEach { (name, r) -> add(planJson(name, r)) } })
        put("links", links())
        put("picks", picks())
        put("notices", notices())
        put("wizardViews", wizardViews())
        put("wizard", wizardScripts())
    }

    @OptIn(ExperimentalSerializationApi::class)
    private val prettyJson = Json { prettyPrint = true; prettyPrintIndent = "  " }

    private fun pretty(e: JsonElement): String = prettyJson.encodeToString(JsonElement.serializer(), e) + "\n"
}
