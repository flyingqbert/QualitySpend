package com.qualityspend.shared.web

import com.qualityspend.shared.api.AccountUpdate
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.display.AccountSettingsFields
import com.qualityspend.shared.display.BalanceAlertDisplay
import com.qualityspend.shared.display.BalanceAlertKind
import com.qualityspend.shared.display.BalanceAlertSheetItem
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.BalanceAlertInput
import com.qualityspend.shared.model.BalanceAlertLevels
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.display.FieldCommit
import com.qualityspend.shared.display.accountWithManualLimit
import com.qualityspend.shared.display.saveClosingFields
import com.qualityspend.shared.fake.FakeBackend
import kotlinx.coroutines.async
import com.qualityspend.shared.repo.AccountSettingSave
import com.qualityspend.shared.repo.AccountSettingValues
import com.qualityspend.shared.repo.AccountSettingsQueue
import com.qualityspend.shared.repo.withSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Balance alerts' golden file (design/balance-alerts/custom-amounts.md): `BalanceAlertDisplay`'s sheet item (switch,
 * description, field; no off-for-you note: the web has no notification settings), the switch's pre-fill, the amount
 * field's `BalanceAlertInput.parse`, `BalanceAlertLevels.defaultLeftCents` and the save words, for cards, credit lines,
 * checking, savings and accounts with no alert; `AccountSettingsFields`' commits (alert amount and credit limit text on
 * keyboard Done / blur / close) per case; and `AccountSettingsQueue` scenarios (§3.4: saves and server answers in
 * order, with what's shown, what's sent and how each save settled after every step); and `closeCommits`: the panel
 * closing with typed text (`AccountSettingsFields` on the limit, then on the amount against `accountWithManualLimit`,
 * sent through `saveClosingFields`), as the PATCHes in order plus the not-saved messages. [WebGolden.files] includes [files], so `:shared:exportWebGolden` writes
 * it and `WebGoldenTest` keeps it fresh.
 */
object BalanceAlertsGolden {
    fun files(): Map<String, String> = linkedMapOf("web/test/golden/balance-alerts.json" to pretty(build()))

    private val visa = Account("acc-visa", "BCU Visa Signature", "4417", "credit", "credit card", balance = Money(41_238), creditLimit = Money(500_000))

    /** (case name, account) */
    private val cases: List<Pair<String, Account>> = listOf(
        "card at \$500" to visa.copy(creditAlertLeftCents = 50_000),
        "card off" to visa,
        "card at \$412.50" to visa.copy(creditAlertLeftCents = 41_250),
        "card paused (limit lowered to \$3,000)" to visa.copy(creditLimit = Money(300_000), creditAlertLeftCents = 300_000),
        "card with a typed limit only" to visa.copy(creditLimit = null, manualCreditLimit = Money(735_000), creditAlertLeftCents = 74_000),
        "card without a limit" to visa.copy(creditLimit = null),
        "card without a limit, amount kept" to visa.copy(creditLimit = null, creditAlertLeftCents = 50_000),
        "card with no mask" to visa.copy(mask = null, creditAlertLeftCents = 100_000),
        "credit line with a limit" to Account("acc-heloc", "Home equity line", "7788", "loan", "line of credit", creditLimit = Money(2_500_000)),
        "loan without a limit" to Account("acc-auto", "Auto loan", "1200", "loan", "auto"),
        "checking off" to Account("acc-chk", "Checking", "0000", "depository", "checking", balance = Money(110_000)),
        "checking below \$500" to Account("acc-chk", "Checking", "0000", "depository", "checking", lowBalanceCents = 50_000),
        "checking below \$300.50" to Account("acc-chk", "Checking", "0000", "depository", "checking", lowBalanceCents = 30_050),
        "savings below \$2,500" to Account("acc-sav", "Savings", "2231", "depository", "savings", lowBalanceCents = 250_000),
        "money market (capitalized subtype)" to Account("acc-mm", "Money Market", "8080", "depository", "Money Market", lowBalanceCents = 100_000),
        "CD" to Account("acc-cd", "12-month CD", "5555", "depository", "cd"),
        "529" to Account("acc-529", "Ava's 529", "3333", "investment", "529"),
    )

    /** Alert field text the commit cases try (null: the field shows the saved amount). */
    private val alertTexts = listOf(null, "", "500", "500.00", "$500", "412.5", "600", "4999.99", "5000", "abc", "0")

    /** Credit limit field text the commit cases try on accounts that take a typed limit. */
    private val limitTexts = listOf("", "  ", "5000", "5,000.00", "7350", "7,350.00", "4500", "0", "-1", "abc", "1.234")

    /** Field text the parse cases try on every account that has a control. */
    private val inputs = listOf("", "  ", "500", "$1,250.50", "300.5", "0", "-5", "abc", "1.234", "4999.99", "5000", "1000000", "1000000.01")

    private val limits = listOf(100L, 1_000L, 1_500L, 25_000L, 500_000L, 735_000L, 1_200_000L, 2L, 1L, 0L, 2_000_000_000L)

    private fun build(): JsonObject = buildJsonObject {
        put("words", buildJsonObject {
            put("saveFailedTitle", BalanceAlertDisplay.SAVE_FAILED)
            put("saveFailed", BalanceAlertDisplay.saveFailed("You're offline."))
            put("amountNotSaved", BalanceAlertDisplay.AMOUNT_NOT_SAVED)
            put("limitNotSaved", BalanceAlertDisplay.LIMIT_NOT_SAVED)
        })
        put("defaults", buildJsonArray {
            limits.forEach { l -> add(buildJsonObject { put("limitCents", l); put("leftCents", BalanceAlertLevels.defaultLeftCents(l)) }) }
        })
        put("closeCommits", buildJsonArray { closeCases.forEach { add(close(it)) } })
        put("queue", buildJsonArray { scenarios.forEach { (n, v, o) -> add(scenario(n, v, o)) } })
        put("cases", buildJsonArray {
            cases.forEach { (name, a) ->
                add(buildJsonObject {
                    put("name", name)
                    put("account", account(a))
                    val item = BalanceAlertDisplay.sheetItem(a)
                    put("item", item(item))
                    val kind = (item as? BalanceAlertSheetItem.Control)?.kind
                    put("prefill", kind?.let { k ->
                        buildJsonObject {
                            put("none", BalanceAlertDisplay.prefillCents(a, k, null))
                            put("remembered30000", BalanceAlertDisplay.prefillCents(a, k, 30_000))
                            put("remembered900000", BalanceAlertDisplay.prefillCents(a, k, 900_000))
                        }
                    } ?: JsonNull)
                    put("alertCommits", buildJsonArray {
                        alertTexts.forEach { t -> add(buildJsonObject { put("text", t); put("commit", commit(AccountSettingsFields.alert(a, t))) }) }
                    })
                    put("limitCommits", buildJsonArray {
                        if (!a.canSetCreditLimit) return@buildJsonArray
                        limitTexts.forEach { t -> add(buildJsonObject { put("text", t); put("commit", commit(AccountSettingsFields.limit(a, t))) }) }
                    })
                    put("parse", buildJsonArray {
                        if (kind == null) return@buildJsonArray
                        inputs.forEach { t ->
                            add(buildJsonObject {
                                put("text", t)
                                when (val r = BalanceAlertDisplay.parse(a, kind, t)) {
                                    is BalanceAlertInput.Result.Ok -> put("cents", r.cents)
                                    is BalanceAlertInput.Result.Error -> put("error", r.message)
                                }
                            })
                        }
                    })
                })
            }
        })
    }

    private fun commit(c: FieldCommit): JsonObject = when (c) {
        FieldCommit.Unchanged -> buildJsonObject { put("type", "unchanged") }
        is FieldCommit.Save -> buildJsonObject { put("type", "save"); put("cents", c.cents) }
        is FieldCommit.Invalid -> buildJsonObject { put("type", "invalid"); put("error", c.error); put("closedMessage", c.closedMessage) }
    }

    // ---- Closing the panel with typed text ----

    private val visaCase = visa.copy(creditAlertLeftCents = 50_000)
    private val checkingCase = Account("acc-chk", "Checking", "0000", "depository", "checking", lowBalanceCents = 50_000)

    /** (name, account, limit text (null: untouched), alert text (null: untouched)) */
    private val closeCases: List<CloseCase> = listOf(
        CloseCase("limit and amount: the limit first, the amount checked against it", visaCase, "8000", "6000"),
        CloseCase("an amount over the current limit, no limit typed", visaCase, null, "6000"),
        CloseCase("an amount over the new, lower limit", visaCase, "3000", "4000"),
        CloseCase("the limit cleared (removed), the amount checked against the bank's", visaCase.copy(manualCreditLimit = Money(800_000)), "", "600"),
        CloseCase("the limit cleared with no bank limit: no alert field left", visa.copy(creditLimit = null, manualCreditLimit = Money(735_000), creditAlertLeftCents = 74_000), "", "500"),
        CloseCase("bad limit text: not saved, the amount still saves", visaCase, "abc", "600"),
        CloseCase("bad text in both", visaCase, "abc", "abc"),
        CloseCase("only the limit typed", visaCase, "8000", null),
        CloseCase("the bank's limit typed in as the manual one", visaCase, "5000", "500"),
        CloseCase("checking: only the amount", checkingCase, null, "300.50"),
        CloseCase("checking: empty amount", checkingCase, null, ""),
        CloseCase("an alert that's off saves no amount", visa, "8000", "600"),
    )

    private data class CloseCase(val name: String, val account: Account, val limitText: String?, val alertText: String?)

    private fun close(c: CloseCase): JsonObject {
        val a = c.account
        val limit = if (a.canSetCreditLimit && c.limitText != null) AccountSettingsFields.limit(a, c.limitText) else null
        val checked = (limit as? FieldCommit.Save)?.let { accountWithManualLimit(a, it.cents) } ?: a
        val alert = c.alertText?.let { AccountSettingsFields.alert(checked, it) }
        val kind = (BalanceAlertDisplay.sheetItem(checked) as? BalanceAlertSheetItem.Control)?.kind
        val sent = ArrayList<AccountUpdate>()
        runTest {
            val backend = FakeBackend()
            backend.connections.value = listOf(backend.connections.value.first().copy(accounts = listOf(a)))
            backend.connectionsRepo.refresh()
            backend.holdSettingsSaves()
            val saveLimit = limit as? FieldCommit.Save
            val saveAlert = (alert as? FieldCommit.Save)?.cents
            val r = async { backend.connectionsRepo.saveClosingFields(a.id, saveLimit != null, saveLimit?.cents, kind.takeIf { saveAlert != null }, saveAlert) }
            backend.releaseSettingsSaves()
            r.await()
            sent += backend.settingsSent
        }
        return buildJsonObject {
            put("name", c.name)
            put("account", account(a))
            put("limitText", c.limitText)
            put("alertText", c.alertText)
            put("sent", buildJsonArray { sent.forEach { add(body(it)) } })
            put("notSaved", buildJsonArray { listOf(limit, alert).filterIsInstance<FieldCommit.Invalid>().forEach { add(JsonPrimitive(it.closedMessage)) } })
        }
    }

    private fun account(a: Account) = buildJsonObject {
        put("id", a.id); put("name", a.name); put("mask", a.mask); put("type", a.type); put("subtype", a.subtype)
        put("creditLimitCents", a.creditLimit?.cents); put("manualCreditLimitCents", a.manualCreditLimit?.cents)
        put("creditAlertLeftCents", a.creditAlertLeftCents); put("lowBalanceCents", a.lowBalanceCents)
    }

    // ---- AccountSettingsQueue scenarios ----

    private sealed interface Op
    private data class Enqueue(val save: AccountSettingSave) : Op
    private data class Respond(val ok: Boolean) : Op

    private val near = BalanceAlertKind.NearLimit
    private val low = BalanceAlertKind.LowBalance
    private fun on(cents: Long, kind: BalanceAlertKind = near) = Enqueue(AccountSettingSave.AlertOn(kind, cents))
    private fun amount(cents: Long, kind: BalanceAlertKind = near) = Enqueue(AccountSettingSave.AlertAmount(kind, cents))
    private fun off(kind: BalanceAlertKind = near) = Enqueue(AccountSettingSave.AlertOff(kind))
    private fun limit(cents: Long?) = Enqueue(AccountSettingSave.Limit(cents))
    private val ok = Respond(true)
    private val fail = Respond(false)

    /** (name, starting values (near-limit left, low balance, typed limit), steps) */
    private val scenarios: List<Triple<String, AccountSettingValues, List<Op>>> = listOf(
        Triple("rapid on, off, on ends on and sends once", AccountSettingValues(null, null, null), listOf(on(50_000), off(), on(50_000), ok, ok)),
        Triple("rapid off, on, off ends off", AccountSettingValues(50_000, null, null), listOf(off(), on(50_000), off(), ok, ok)),
        Triple("off then on while the off is in flight ends on", AccountSettingValues(50_000, null, null), listOf(off(), on(50_000), ok, ok)),
        Triple("an amount behind an off is dropped", AccountSettingValues(50_000, null, null), listOf(off(), amount(60_000), ok, ok)),
        Triple("keyboard Done then blur with the same text sends once", AccountSettingValues(50_000, null, null), listOf(amount(60_000), amount(60_000), ok, ok)),
        Triple("the same amount after it landed sends nothing", AccountSettingValues(50_000, null, null), listOf(amount(60_000), ok, amount(60_000))),
        Triple("an amount equal to the saved one sends nothing", AccountSettingValues(50_000, null, null), listOf(amount(50_000))),
        Triple("a failure rolls back to confirmed plus queued", AccountSettingValues(50_000, null, null), listOf(amount(60_000), limit(800_000), fail, ok)),
        Triple("a failure never undoes a newer save of the field", AccountSettingValues(50_000, null, null), listOf(amount(60_000), amount(70_000), fail, ok)),
        Triple("queued saves of one field collapse to the newest", AccountSettingValues(50_000, null, null), listOf(limit(800_000), amount(60_000), amount(70_000), ok, ok, ok)),
        Triple("collapsing back to the in-flight value drops the queued save", AccountSettingValues(50_000, null, null), listOf(amount(60_000), amount(70_000), amount(60_000), ok, ok)),
        Triple("a failed switch-on drops the amount behind it", AccountSettingValues(null, null, null), listOf(on(50_000), amount(60_000), fail, ok)),
        Triple("an amount behind a queued switch-on becomes its amount", AccountSettingValues(null, null, 500_000), listOf(limit(800_000), on(50_000), amount(60_000), ok, ok)),
        Triple("closing during an in-flight save: limit, then amount, after it", AccountSettingValues(50_000, null, 500_000), listOf(amount(45_000), limit(800_000), amount(600_000), ok, ok, ok)),
        Triple("closing: a failed first save doesn't undo the next", AccountSettingValues(50_000, null, 500_000), listOf(amount(45_000), limit(800_000), amount(600_000), fail, ok, ok)),
        Triple("closing: the limit fails, the amount still goes", AccountSettingValues(50_000, null, null), listOf(limit(800_000), amount(600_000), fail, ok)),
        Triple("remove limit, then a limit again", AccountSettingValues(50_000, null, 500_000), listOf(limit(null), limit(700_000), ok, ok)),
        Triple("low balance: on, a typed amount, off", AccountSettingValues(null, null, null), listOf(on(50_000, low), amount(30_050, low), off(low), ok, ok, ok)),
        Triple("low balance off fails: back on at the confirmed amount", AccountSettingValues(null, 50_000, null), listOf(off(low), fail)),
        Triple("a response with nothing in flight changes nothing", AccountSettingValues(50_000, null, null), listOf(ok)),
    )

    private val base = Account("acc", "Card", "4417", "credit", "credit card", creditLimit = Money(1_000_000))

    private fun values(v: AccountSettingValues) = buildJsonObject {
        put("creditAlertLeftCents", v.creditAlertLeftCents); put("lowBalanceCents", v.lowBalanceCents); put("manualCreditLimitCents", v.manualLimitCents)
    }

    /** The PATCH body as the web sends it: set fields only, true clears only. */
    private fun body(u: AccountUpdate) = buildJsonObject {
        u.creditLimitCents?.let { put("creditLimitCents", it) }
        if (u.clearCreditLimit) put("clearCreditLimit", true)
        u.creditAlertLeftCents?.let { put("creditAlertLeftCents", it) }
        if (u.clearCreditAlert) put("clearCreditAlert", true)
        u.lowBalanceCents?.let { put("lowBalanceCents", it) }
        if (u.clearLowBalance) put("clearLowBalance", true)
    }

    private fun serverApply(v: AccountSettingValues, u: AccountUpdate) = AccountSettingValues(
        creditAlertLeftCents = if (u.clearCreditAlert) null else u.creditAlertLeftCents ?: v.creditAlertLeftCents,
        lowBalanceCents = if (u.clearLowBalance) null else u.lowBalanceCents ?: v.lowBalanceCents,
        manualLimitCents = if (u.clearCreditLimit) null else u.creditLimitCents ?: v.manualLimitCents,
    )

    private fun op(o: Op): JsonObject = when (o) {
        is Respond -> buildJsonObject { put("op", "respond"); put("ok", o.ok) }
        is Enqueue -> buildJsonObject {
            put("op", "save")
            put("save", when (val s = o.save) {
                is AccountSettingSave.AlertOn -> buildJsonObject { put("type", "alertOn"); put("kind", s.kind.wire()); put("cents", s.cents) }
                is AccountSettingSave.AlertAmount -> buildJsonObject { put("type", "alertAmount"); put("kind", s.kind.wire()); put("cents", s.cents) }
                is AccountSettingSave.AlertOff -> buildJsonObject { put("type", "alertOff"); put("kind", s.kind.wire()) }
                is AccountSettingSave.Limit -> buildJsonObject { put("type", "limit"); put("cents", s.cents) }
            })
        }
    }

    private fun scenario(name: String, start: AccountSettingValues, ops: List<Op>): JsonObject {
        var steps: List<JsonObject> = emptyList()
        runTest {
            var screen = start
            var server = start
            val sent = ArrayList<AccountUpdate>()
            var inFlight: Pair<AccountUpdate, CompletableDeferred<ApiResult<Account>>>? = null
            val results = ArrayList<String>()
            val queue = AccountSettingsQueue(
                send = { _, u ->
                    sent += u
                    val d = CompletableDeferred<ApiResult<Account>>()
                    inFlight = u to d
                    d.await()
                },
                show = { _, v -> screen = v },
                current = { true },
            )
            steps = ops.map { o ->
                when (o) {
                    is Enqueue -> {
                        val i = results.size
                        results += "pending"
                        val onScreen = screen
                        launch { results[i] = if (queue.save("acc", 0, onScreen, o.save) is ApiResult.Ok) "ok" else "err" }
                    }
                    is Respond -> inFlight?.let { (u, d) ->
                        inFlight = null
                        if (o.ok) {
                            server = serverApply(server, u)
                            d.complete(ApiResult.Ok(base.withSettings(server)))
                        } else {
                            d.complete(ApiResult.Err(AppError.Offline))
                        }
                    }
                }
                testScheduler.runCurrent()
                buildJsonObject {
                    put("do", op(o))
                    put("shown", values(screen))
                    put("sent", buildJsonArray { sent.forEach { add(body(it)) } })
                    put("results", buildJsonArray { results.forEach { add(JsonPrimitive(it)) } })
                }
            }
        }
        return buildJsonObject { put("name", name); put("start", values(start)); put("steps", buildJsonArray { steps.forEach { add(it) } }) }
    }

    private fun BalanceAlertKind.wire() = when (this) {
        BalanceAlertKind.NearLimit -> "nearLimit"
        BalanceAlertKind.LowBalance -> "lowBalance"
    }

    private fun item(i: BalanceAlertSheetItem?): JsonElement = when (i) {
        null -> JsonNull
        is BalanceAlertSheetItem.Helper -> buildJsonObject { put("kind", i.kind.wire()); put("type", "helper"); put("text", i.text) }
        is BalanceAlertSheetItem.Control -> buildJsonObject {
            put("kind", i.kind.wire()); put("type", "control")
            put("title", i.title); put("description", i.description); put("on", i.on)
            put("fieldLabel", i.fieldLabel); put("fieldText", i.fieldText); put("placeholder", i.placeholder); put("paused", i.paused)
            put("help", buildJsonArray { i.help.forEach { add(JsonPrimitive(it)) } })
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private val prettyJson = Json { prettyPrint = true; prettyPrintIndent = "  " }

    private fun pretty(e: JsonElement): String = prettyJson.encodeToString(JsonElement.serializer(), e) + "\n"
}
