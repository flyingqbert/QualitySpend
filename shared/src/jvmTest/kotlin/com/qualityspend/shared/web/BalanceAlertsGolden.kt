package com.qualityspend.shared.web

import com.qualityspend.shared.display.BalanceAlertDisplay
import com.qualityspend.shared.display.BalanceAlertKind
import com.qualityspend.shared.display.BalanceAlertSheetItem
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.BalanceAlertInput
import com.qualityspend.shared.model.BalanceAlertLevels
import com.qualityspend.shared.model.Money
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
 * checking, savings and accounts with no alert. [WebGolden.files] includes [files], so `:shared:exportWebGolden` writes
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
        put("cases", buildJsonArray {
            cases.forEach { (name, a) ->
                add(buildJsonObject {
                    put("name", name)
                    put("account", buildJsonObject {
                        put("id", a.id); put("name", a.name); put("mask", a.mask); put("type", a.type); put("subtype", a.subtype)
                        put("creditLimitCents", a.creditLimit?.cents); put("manualCreditLimitCents", a.manualCreditLimit?.cents)
                        put("creditAlertLeftCents", a.creditAlertLeftCents); put("lowBalanceCents", a.lowBalanceCents)
                    })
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
