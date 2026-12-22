package com.qualityspend.shared.web

import com.qualityspend.shared.display.RULES_SEARCH_MIN
import com.qualityspend.shared.display.RuleRowModel
import com.qualityspend.shared.display.filterRuleRows
import com.qualityspend.shared.display.normalized
import com.qualityspend.shared.display.operators
import com.qualityspend.shared.display.problems
import com.qualityspend.shared.display.saveValue
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Rule
import com.qualityspend.shared.model.RuleDraft
import com.qualityspend.shared.model.RuleField
import com.qualityspend.shared.model.RuleOp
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
 * The Rules screen's golden file (web phase P4a), kept out of [WebGolden] so that file doesn't keep growing:
 * `RuleDraft.problems()` (the editor's Save check), `RuleDraft.saveValue()` (an amount as "50.00"),
 * `RuleField.operators()`, `RuleDraft.normalized()` after a field change, and `Rule.conditionText(accounts)` for each field and operator.
 * [WebGolden.files] includes [files], so `:shared:exportWebGolden` writes it and `WebGoldenTest` keeps it fresh.
 */
object RulesGolden {
    private val data = FakeQualitySpendData()

    fun files(): Map<String, String> = linkedMapOf("web/test/golden/rules.json" to pretty(rules()))

    private fun rules(): JsonObject = buildJsonObject {
        // (field, operator, value as typed, category, labels)
        val drafts = listOf(
            RuleDraft(RuleField.Merchant, RuleOp.Contains, "Costco", "cat-groceries"),
            RuleDraft(RuleField.Merchant, RuleOp.Is, "  Wayzata Public Schools ", null, listOf("label-kids")),
            RuleDraft(RuleField.Merchant, RuleOp.StartsWith, "", "cat-dining"),
            RuleDraft(RuleField.Merchant, RuleOp.Contains, "   ", null),
            RuleDraft(RuleField.Merchant, RuleOp.Contains, "Target", null),
            RuleDraft(RuleField.Merchant, RuleOp.Contains, "-5", "cat-household"),
            RuleDraft(RuleField.PlaidCategory, RuleOp.StartsWith, "FOOD_AND_DRINK", "cat-dining"),
            RuleDraft(RuleField.Amount, RuleOp.GreaterThan, "100", "cat-household"),
            RuleDraft(RuleField.Amount, RuleOp.LessThan, " 0 ", "cat-household"),
            RuleDraft(RuleField.Amount, RuleOp.Is, "$12.5", null, listOf("label-reimbursable")),
            RuleDraft(RuleField.Amount, RuleOp.GreaterThan, "$1,200", "cat-household"),
            RuleDraft(RuleField.Amount, RuleOp.GreaterThan, "49.999", "cat-household"),
            RuleDraft(RuleField.Amount, RuleOp.GreaterThan, "-5", "cat-household"),
            RuleDraft(RuleField.Amount, RuleOp.GreaterThan, "abc", null),
            RuleDraft(RuleField.Amount, RuleOp.LessThan, "", null),
            RuleDraft(RuleField.Amount, RuleOp.LessThan, ".", "cat-household"),
            RuleDraft(RuleField.Account, RuleOp.Is, "acc-bcu-4417", "cat-household"),
            RuleDraft(RuleField.Account, RuleOp.Is, "", "cat-household"),
        )
        put("drafts", buildJsonArray {
            drafts.forEach { d ->
                val problems = d.problems()
                add(buildJsonObject {
                    put("field", d.field.wire); put("op", d.op.wire); put("value", d.value)
                    put("categoryId", d.categoryId); put("labelIds", buildJsonArray { d.labelIds.forEach { add(JsonPrimitive(it)) } })
                    put("problems", buildJsonArray { problems.forEach { add(JsonPrimitive(it.name.lowercase())) } })
                    // What Save sends as `value` (null when Save is refused).
                    put("saveValue", d.saveValue()?.let(::JsonPrimitive) ?: JsonNull)
                })
            }
        })

        put("operators", buildJsonObject {
            RuleField.entries.forEach { f -> put(f.wire, buildJsonArray { f.operators().forEach { add(JsonPrimitive(it.wire)) } }) }
        })

        // An edit (field and operator before → after, with the value typed so far) and what the editor shows then.
        val edits = listOf(
            Triple(RuleField.Merchant, RuleDraft(RuleField.Amount, RuleOp.Contains, "Costco"), "field to amount"),
            Triple(RuleField.Merchant, RuleDraft(RuleField.Account, RuleOp.StartsWith, "Costco"), "field to account"),
            Triple(RuleField.Amount, RuleDraft(RuleField.Merchant, RuleOp.GreaterThan, "50"), "field to merchant"),
            Triple(RuleField.Amount, RuleDraft(RuleField.PlaidCategory, RuleOp.Is, "50"), "field to bank category, is stays"),
            Triple(RuleField.Merchant, RuleDraft(RuleField.Merchant, RuleOp.StartsWith, "Cost"), "same field"),
            Triple(null, RuleDraft(RuleField.Amount, RuleOp.Contains, "50"), "just opened"),
        )
        put("normalize", buildJsonArray {
            edits.forEach { (previous, d, name) ->
                val n = d.normalized(previous)
                add(buildJsonObject {
                    put("name", name); put("previousField", previous?.wire)
                    put("field", d.field.wire); put("op", d.op.wire); put("value", d.value)
                    put("normalizedOp", n.op.wire); put("normalizedValue", n.value)
                })
            }
        })

        // The Rules search (`filterRuleRows`): rows, then each query and the row ids it keeps.
        val rows = listOf(
            RuleRowModel("r1", 1, "Merchant contains “Costco”", "Groceries", emptyList(), true, false, true),
            RuleRowModel("r2", 2, "Merchant is “Wayzata Public Schools”", null, listOf("Kids"), true, true, true),
            RuleRowModel("r3", 3, "Amount is more than $100", "Household", listOf("Reimbursable"), true, true, true),
            RuleRowModel("r4", 4, "Merchant starts with “Trader Joe's”", "Groceries", emptyList(), false, true, false),
        )
        put("searchMin", RULES_SEARCH_MIN)
        put("filter", buildJsonObject {
            put("rows", buildJsonArray {
                rows.forEach { r ->
                    add(buildJsonObject {
                        put("id", r.id); put("condition", r.condition); put("categoryName", r.categoryName)
                        put("labels", buildJsonArray { r.labels.forEach { add(JsonPrimitive(it)) } })
                    })
                }
            })
            val queries = listOf("", "   ", "costco", "GROCERIES", "kids", "$100", "merchant", "  trader   groceries ", "costco household", "\"costco\"", "“Costco”", "joe's", "\"", "netflix")
            put("queries", buildJsonArray {
                queries.forEach { q ->
                    add(buildJsonObject {
                        put("query", q)
                        put("ids", buildJsonArray { filterRuleRows(rows, q).forEach { add(JsonPrimitive(it.id)) } })
                    })
                }
            })
        })

        val accounts = data.connections.flatMap { it.accounts }
        val extra = listOf(
            Rule("r-gt", RuleField.Amount, RuleOp.GreaterThan, "50.00", "cat-household", emptyList(), 3, true),
            Rule("r-lt", RuleField.Amount, RuleOp.LessThan, "49.99", "cat-household", emptyList(), 4, true),
            Rule("r-amount-odd", RuleField.Amount, RuleOp.Is, "about 5", null, emptyList(), 5, false),
            Rule("r-acc-id", RuleField.Account, RuleOp.Is, "acc-bcu-4417", "cat-household", emptyList(), 6, true),
            Rule("r-acc-mask", RuleField.Account, RuleOp.Is, "0000", "cat-household", emptyList(), 7, true),
            Rule("r-acc-name", RuleField.Account, RuleOp.Is, "bcu visa signature", "cat-household", emptyList(), 8, true),
            Rule("r-acc-unknown", RuleField.Account, RuleOp.Is, "9999", "cat-household", emptyList(), 9, true),
            Rule("r-acc-contains", RuleField.Account, RuleOp.Contains, "4417", "cat-household", emptyList(), 10, true),
            Rule("r-bank", RuleField.PlaidCategory, RuleOp.StartsWith, "FOOD_AND_DRINK", "cat-dining", emptyList(), 11, true),
        )
        put("conditions", buildJsonArray {
            (data.rules + extra).forEach { r ->
                add(buildJsonObject {
                    put("field", r.field.wire); put("op", r.op.wire); put("value", r.value)
                    put("text", r.conditionText(accounts))
                })
            }
        })
    }

    @OptIn(ExperimentalSerializationApi::class)
    private val prettyJson = Json { prettyPrint = true; prettyPrintIndent = "  " }

    private fun pretty(e: JsonElement): String = prettyJson.encodeToString(JsonElement.serializer(), e) + "\n"
}
