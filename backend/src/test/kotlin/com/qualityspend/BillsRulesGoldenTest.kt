package com.qualityspend

import com.qualityspend.support.BillsLab
import com.qualityspend.support.BillsLab.Companion.billsLab
import com.qualityspend.support.TestClock
import com.qualityspend.support.apiTest
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The Bills rules as cases for the clients' fakes, in `web/test/golden/bills-rules.json`: a household's starting cards,
 * entries, labels and labeled sums, then calls with the status and body the real server answered. Ids are short names
 * ("dish"); a card or label made along the way is "new-1", "new-label-1" in the order it's first seen.
 *
 * Fails when the checked-in file is out of date. `./gradlew :backend:billsRulesGolden` writes it.
 */
class BillsRulesGoldenTest {

    private class Case(val name: String) {
        val start = linkedMapOf<String, MutableList<JsonObject>>(
            "labels" to mutableListOf(), "cards" to mutableListOf(), "entries" to mutableListOf(), "labeledSums" to mutableListOf(), "balances" to mutableListOf(),
        )
        val calls = mutableListOf<Triple<String, String, JsonObject?>>()

        private fun add(list: String, build: JsonObjectBuilder.() -> Unit) { start.getValue(list) += buildJsonObject(build) }

        fun label(id: String, name: String) = add("labels") { put("id", id); put("name", name) }
        fun card(
            id: String, name: String, kind: String = "bill", label: String? = null, labelFrom: String? = null, from: String? = null, until: String? = null,
        ) = add("cards") {
            put("id", id); put("name", name); put("kind", kind); put("position", start.getValue("cards").size)
            put("labelId", label); put("labelFrom", labelFrom); put("startMonth", from); put("endMonth", until)
        }
        fun entry(card: String, month: String, cents: Long, typed: Boolean = false, payee: String? = null) =
            add("entries") { put("typeId", card); put("month", month); put("amountCents", cents); put("payee", payee); put("typed", typed) }
        /** A month's one posted transaction with the label. */
        fun sum(label: String, month: String, cents: Long, payee: String = "Shop") =
            add("labeledSums") { put("labelId", label); put("month", month); put("amountCents", cents); put("payee", payee) }
        fun balance(month: String, cents: Long) = add("balances") { put("month", month); put("balanceBeforeCents", cents) }

        fun call(method: String, path: String, body: JsonObject? = null) { calls += Triple(method, path, body) }
        fun month(m: String) = call("GET", "/v1/bills/$m$TODAY")
        fun chart(card: String, m: String) = call("GET", "/v1/bill-types/$card/chart?month=$m")
        fun create(m: String, name: String, kind: String = "bill", cents: Long? = null, suggestion: String? = null, createId: Int = calls.size + 1) =
            call("POST", "/v1/bills/$m/types$TODAY", buildJsonObject {
                put("createId", "00000000-0000-4000-8000-%012d".format(createId)); put("kind", kind); put("name", name)
                if (suggestion != null) put("suggestionKey", suggestion)
                if (cents != null) put("amountCents", cents)
            })
        fun patch(card: String, m: String, build: JsonObjectBuilder.() -> Unit) =
            call("PATCH", "/v1/bill-types/$card$TODAY", buildJsonObject { build(); put("month", m) })
        fun pick(card: String, label: String, m: String) = patch(card, m) { put("labelId", label) }
        fun rename(card: String, name: String, m: String) = patch(card, m) { put("name", name) }
        fun clear(card: String, m: String) = patch(card, m) { put("clearLabel", true) }
        fun remove(card: String, m: String) = call("POST", "/v1/bill-types/$card/remove$TODAY", buildJsonObject { put("month", m) })
        fun restore(card: String, m: String, start: String? = null, label: String? = null, labelFrom: String? = null) =
            call("POST", "/v1/bill-types/$card/restore$TODAY", buildJsonObject {
                put("month", m)
                put("previous", buildJsonObject { put("startMonth", start); put("labelId", label); put("labelFrom", labelFrom) })
            })
        fun amount(card: String, m: String, cents: Long) = call("PUT", "/v1/bills/$m/types/$card$TODAY", buildJsonObject { put("amountCents", cents) })
        fun clearAmount(card: String, m: String) = call("DELETE", "/v1/bills/$m/types/$card$TODAY")
        fun balanceBefore(m: String, cents: Long?) = call("PUT", "/v1/bills/$m/balance$TODAY", buildJsonObject { put("balanceBeforeCents", cents) })
        fun suggestions(action: String, vararg keys: String) = call("POST", "/v1/bill-suggestions/$action", buildJsonObject {
            if (keys.isEmpty()) put("all", true) else put("keys", buildJsonArray { keys.forEach { add(JsonPrimitive(it)) } })
        })
    }

    private val cases: List<Case> = buildList {
        fun case(name: String, build: Case.() -> Unit) { add(Case(name).apply(build)) }

        // §2.3, each cell
        case("add: a removed card has the name until after M") { card("gas", "Gas", from = "2026-01", until = "2027-01"); create("2026-12", " GAS ") }
        case("add: a card on the screen has the name") { card("gas", "Gas", from = "2026-01"); create("2026-12", "gas") }
        case("add: a card with last month's amount has the name") { card("gas", "Gas"); entry("gas", "2026-11", 100); create("2026-12", "Gas") }
        case("add: a card of the other kind has the name") { card("m", "Mortgage", "withholding"); create("2026-12", "Mortgage") }
        case("add: a hidden old import comes back, and so does its retry") {
            label("l", "Bill: Gas"); card("gas", "Gas", label = "l"); entry("gas", "2026-03", 100); sum("l", "2026-04", 200)
            create("2026-12", "gas", createId = 1); create("2026-12", "gas", createId = 1); chart("gas", "2026-12")
        }
        case("add: a hidden withholding import comes back with an amount") {
            card("m", "Mortgage", "withholding"); card("n", "Minimum", "withholding"); entry("m", "2026-02", 100); entry("n", "2026-05", 200)
            create("2026-12", "Mortgage", "withholding", 300)
        }
        case("add: only removed cards have the name") { card("gas", "Gas", from = "2026-01", until = "2026-12"); create("2026-12", "Gas"); month("2026-11") }
        case("add: from a suggestion, the same createId again, then the same name") {
            create("2026-12", "TV", suggestion = "tv", createId = 1); create("2026-12", "TV", suggestion = "tv", createId = 1); create("2026-12", "TV", createId = 2)
            remove("new-1", "2026-12")
        }
        case("add: what's refused") {
            create("2026-12", "   "); create("2026-12", "X", cents = 1); create("2026-12", "X", "withholding"); create("2026-12", "X", suggestion = "rent"); create("2026-12", "X", "savings")
        }
        case("rename: a removed card has the name until after M") { card("a", "A", from = "2026-01"); card("gas", "Gas", until = "2027-01"); rename("a", "Gas", "2026-12") }
        case("rename: a card on the screen, or of the other kind, has the name") {
            card("a", "A", from = "2026-01"); card("gas", "Gas", from = "2026-01"); card("m", "Mortgage", "withholding")
            rename("a", "gas", "2026-12"); rename("a", "Mortgage", "2026-12")
        }
        case("rename: a hidden old import has the name") { card("a", "A", from = "2026-01"); card("gas", "Gas"); rename("a", "Gas", "2026-12") }
        case("rename: free, in every month, then another case") {
            card("a", "A", from = "2026-01"); card("gas", "Gas", until = "2026-12"); rename("a", "Gas", "2026-12"); rename("a", "GAS", "2026-12"); month("2026-02")
        }

        // §2.1 and §2.5
        case("visibility: a permanent card, an import, and a removed one") {
            card("p", "Permanent", from = "2026-10"); card("i", "Import"); card("r", "Removed", from = "2026-01", until = "2026-11")
            entry("i", "2026-09", 100); entry("r", "2026-10", 200); balance("2026-10", 1_000)
            listOf("2026-08", "2026-09", "2026-10", "2026-11", "2026-12").forEach(::month)
        }
        case("amounts: imported, then posted, then typed") {
            label("l", "L"); card("a", "A", label = "l", from = "2026-01")
            entry("a", "2026-09", 1); sum("l", "2026-09", 2); entry("a", "2026-10", 3, typed = true); sum("l", "2026-10", 4, "Example Net")
            month("2026-09"); month("2026-10"); amount("a", "2026-10", 5); amount("a", "2026-11", 6); clearAmount("a", "2026-11"); balanceBefore("2026-10", 100); balanceBefore("2026-10", null)
        }
        case("withholding: the worked example") {
            card("m", "Mortgage", "withholding"); card("n", "Minimum balance", "withholding"); entry("m", "2026-01", 85_000); entry("n", "2026-01", 20_000)
            remove("m", "2026-04"); amount("n", "2026-06", 25_000); create("2026-08", "Mortgage", "withholding", 90_000)
            listOf("2026-03", "2026-04", "2026-05", "2026-06", "2026-07", "2026-08", "2026-09").forEach(::month)
            chart("new-1", "2026-12")
        }
        case("withholding: the next month has its own set") {
            card("a", "A", "withholding"); entry("a", "2026-10", 1); entry("a", "2026-12", 2); create("2026-11", "B", "withholding", 3); month("2026-12")
        }
        case("withholding: Undo after another item was edited") {
            card("a", "A", "withholding", from = "2026-01"); card("b", "B", "withholding", from = "2026-01"); entry("a", "2026-11", 1); entry("b", "2026-11", 2)
            remove("a", "2026-12"); amount("b", "2026-12", 3); restore("a", "2026-12", start = "2026-01")
        }

        // Remove and Undo
        case("remove: again, for another month, then changes and amounts, then Undo twice") {
            label("l", "L"); card("a", "A", label = "l", from = "2026-01"); entry("a", "2026-11", 1, typed = true)
            remove("a", "2026-12"); remove("a", "2026-12"); remove("a", "2026-11"); rename("a", "B", "2026-12"); clear("a", "2026-12")
            amount("a", "2026-12", 5); amount("a", "2026-11", 6)
            restore("a", "2026-11", start = "2026-01", label = "l"); restore("a", "2026-12", start = "2026-01", label = "l"); restore("a", "2026-12", start = "2026-01", label = "l")
        }
        case("remove: at or before its start and its label's first month") {
            label("l", "L"); card("a", "A", label = "l", labelFrom = "2026-11", from = "2026-10"); entry("a", "2026-08", 1)
            remove("a", "2026-10"); month("2026-08"); restore("a", "2026-10", start = "2026-10", label = "l", labelFrom = "2026-11")
        }
        case("undo: the name is taken") { card("a", "A", from = "2026-01"); remove("a", "2026-12"); create("2026-12", "a"); restore("a", "2026-12", start = "2026-01") }
        case("undo: the label is taken") {
            label("l", "L"); card("a", "A", label = "l", from = "2026-01"); card("b", "B", from = "2026-01")
            remove("a", "2026-12"); pick("b", "l", "2026-12"); restore("a", "2026-12", start = "2026-01", label = "l")
        }
        case("undo: the label it lost on removal is taken") {
            label("l", "L"); card("a", "A", label = "l", labelFrom = "2026-12", from = "2026-01"); card("b", "B", from = "2026-01")
            remove("a", "2026-12"); pick("b", "l", "2026-12"); restore("a", "2026-12", start = "2026-01", label = "l", labelFrom = "2026-12")
        }
        case("undo: a label two cards already shared isn't taken") {
            label("l", "L"); card("a", "A", label = "l", from = "2026-01"); card("b", "B", label = "l", from = "2026-01"); sum("l", "2026-12", 7)
            remove("a", "2026-12"); restore("a", "2026-12", start = "2026-01", label = "l")
        }

        // §2.4
        case("label: in use now, or in a later month") {
            label("l", "Bill: Phone"); label("k", "K"); card("p", "Phone", label = "l", from = "2026-01"); card("i", "Import", label = "k"); card("b", "B", from = "2026-01")
            entry("i", "2026-12", 1); pick("b", "l", "2026-12"); pick("b", "k", "2026-03")
        }
        case("label: from a hidden import, then adding the import's name") {
            label("l", "Bill: Cable"); card("cable", "Cable", label = "l"); card("tv", "TV", from = "2026-12"); entry("cable", "2026-02", 5); sum("l", "2026-03", 6)
            month("2026-12"); pick("tv", "l", "2026-12"); month("2026-12"); create("2026-12", "Cable"); month("2026-02")
        }
        case("label: a hidden import that hadn't started counting it just loses it") {
            label("l", "L"); card("h", "Hidden", label = "l", labelFrom = "2027-02"); card("b", "B", from = "2026-01"); sum("l", "2026-11", 5)
            pick("b", "l", "2026-12"); month("2026-11")
        }
        case("label: picked before the old card's end counts from that end") {
            label("l", "L"); card("a", "A", label = "l", from = "2026-01", until = "2026-11"); card("b", "B", from = "2026-01"); sum("l", "2026-10", 1); sum("l", "2026-11", 2)
            pick("b", "l", "2026-09"); month("2026-10"); month("2026-11")
        }
        case("label: A ends, C takes and clears it, B picks it") {
            label("l", "L"); card("a", "A", label = "l", from = "2026-01", until = "2026-03"); card("c", "C", from = "2026-01"); card("b", "B", from = "2026-01")
            (2..7).forEach { sum("l", "2026-0$it", 100L + it) }
            pick("c", "l", "2026-04"); month("2026-05"); clear("c", "2026-06"); pick("b", "l", "2026-07")
            (2..7).forEach { month("2026-0$it") }
        }
        case("label: created by name, reused, refused, and not for withholding") {
            card("a", "A", from = "2026-01"); card("b", "B", from = "2026-01"); card("w", "W", "withholding", from = "2026-01")
            patch("a", "2026-12") { put("newLabelName", "Bill:  A") }; patch("b", "2026-12") { put("newLabelName", "bill: a") }
            clear("a", "2026-12"); patch("b", "2026-12") { put("newLabelName", "bill: a") }; patch("w", "2026-12") { put("newLabelName", "Bill: W") }
        }

        // §2.7
        case("suggestions: this month and the next only, whole words") {
            card("a", "Electric", from = "2026-01"); card("b", "Gasoline", from = "2026-01"); card("c", "Water")
            listOf("2026-11", "2026-12", "2027-01", "2027-02").forEach(::month)
            call("GET", "/v1/bills/2027-01?today=2026-11-01")
        }
        case("suggestions: hide, hide all, Undo, show again") {
            suggestions("dismiss", "gas"); suggestions("dismiss", "gas"); month("2026-12"); suggestions("dismiss"); month("2026-12")
            suggestions("restore", "tv", "phone"); month("2026-12"); suggestions("restore"); month("2026-12"); suggestions("dismiss", "rent")
            call("POST", "/v1/bill-suggestions/dismiss", buildJsonObject { })
        }

        // §2.8
        case("chart: one old card, its precedence, and where its label went") {
            label("l", "L"); card("cable", "Cable", label = "l", from = "2026-01", until = "2026-12"); card("tv", "TV", from = "2026-01")
            entry("cable", "2026-08", 9_000); sum("l", "2026-08", 1); entry("cable", "2026-09", 2, typed = true); sum("l", "2026-09", 8_000, "Metro Media")
            entry("cable", "2026-10", 7_000, typed = true); entry("cable", "2026-11", 6_000); entry("tv", "2026-11", 50, typed = true)
            chart("tv", "2026-12"); pick("tv", "l", "2026-12"); chart("tv", "2026-12"); chart("cable", "2026-12"); month("2026-10")
        }
        case("chart: a chain with a gap") {
            label("l", "L"); card("dish", "Dish", label = "l", until = "2026-01"); card("cable", "Cable", label = "l", labelFrom = "2026-01", from = "2026-01", until = "2026-03")
            card("tv", "TV", from = "2026-07")
            (listOf("2025-08", "2025-09", "2025-10", "2025-11", "2025-12") + (1..7).map { "2026-0$it" }).forEachIndexed { i, m -> sum("l", m, 100L + i) }
            pick("tv", "l", "2026-07"); chart("tv", "2026-07"); chart("cable", "2026-07"); chart("dish", "2026-07")
        }
        case("chart: the same name in another case isn't marked") {
            label("l", "L"); card("a", "Cable", label = "l", from = "2026-01", until = "2026-12"); entry("a", "2026-10", 1)
            create("2026-12", "CABLE"); pick("new-1", "l", "2026-12"); chart("new-1", "2026-12"); chart("a", "2026-12")
        }
        case("chart: the label changed, cleared and picked again") {
            label("l", "L"); label("k", "K"); card("a", "A", label = "l", from = "2026-01", until = "2026-12"); card("b", "B", from = "2026-01")
            entry("a", "2026-10", 1); sum("k", "2026-09", 2); entry("b", "2026-12", 3, typed = true)
            pick("b", "l", "2026-12"); chart("b", "2026-12"); pick("b", "k", "2026-12"); chart("b", "2026-12"); chart("a", "2026-12")
            clear("b", "2026-12"); chart("b", "2026-12"); pick("b", "l", "2026-12"); chart("b", "2026-12")
        }
        case("chart: no label") { card("a", "A", from = "2026-01"); entry("a", "2026-09", 1); entry("a", "2026-10", 4, typed = true); chart("a", "2026-12") }
        case("chart: two cards ended in the same month, the lowest position supplies the months") {
            label("l", "L"); card("import", "Import", label = "l"); card("a", "A", label = "l", from = "2026-01", until = "2026-12"); card("b", "B", from = "2026-12")
            entry("import", "2026-05", 1); entry("a", "2026-05", 2); entry("a", "2026-06", 3)
            month("2026-12"); pick("b", "l", "2026-12"); chart("b", "2026-12")
        }
        case("chart: a middle card with only typed amounts") {
            label("l", "L"); card("a", "A", label = "l", from = "2026-01", until = "2026-08"); card("b", "B", from = "2026-01"); card("c", "C", from = "2026-12")
            entry("a", "2026-05", 1); entry("a", "2026-06", 2); entry("b", "2026-06", 3, typed = true); entry("b", "2026-09", 4, typed = true)
            pick("b", "l", "2026-08"); remove("b", "2026-11"); pick("c", "l", "2026-12"); chart("c", "2026-12"); chart("b", "2026-12"); chart("a", "2026-12")
        }
        case("chart: a card renamed, then removed, goes by its last name") {
            label("l", "L"); card("a", "A", label = "l", from = "2026-01", until = "2026-06"); card("b", "B", from = "2026-01"); card("c", "C", from = "2026-12")
            entry("b", "2026-07", 1); pick("b", "l", "2026-06"); rename("b", "Bee", "2026-08"); remove("b", "2026-10"); pick("c", "l", "2026-12")
            chart("c", "2026-12"); chart("a", "2026-12")
        }
        case("another household's or a missing card or label") {
            label("l", "L"); card("a", "A", from = "2026-01")
            rename("nobody", "X", "2026-12"); remove("nobody", "2026-12"); chart("nobody", "2026-12"); pick("a", "nobody", "2026-12"); amount("nobody", "2026-12", 1)
        }
    }

    @Test fun `checked-in cases match the server`() = apiTest(clock = TestClock().apply { set("2026-12-20T18:00:00Z") }) { s ->
        assertEquals(cases.size, cases.map { it.name }.toSet().size)
        val fresh = pretty.encodeToString(JsonElement.serializer(), buildJsonObject {
            put("about", "Written by ./gradlew :backend:billsRulesGolden (BillsRulesGoldenTest). Don't edit. The server's date is 2026-12-20.")
            put("nameKeys", buildJsonArray { BILL_NAME_KEYS.forEach { (name, key) -> add(buildJsonObject { put("name", name); put("key", key) }) } })
            put("cases", buildJsonArray { cases.forEachIndexed { i, c -> add(run(billsLab(s, "case$i"), c)) } })
        }) + "\n"
        val file = File(System.getProperty("bills.rules") ?: "../web/test/golden/bills-rules.json")
        if (System.getProperty("bills.rules.write") == "true") return@apiTest file.writeText(fresh)
        if (!file.exists()) fail("${file.name} is missing: run ./gradlew :backend:billsRulesGolden")
        assertTrue(fresh == file.readText(), "${file.name} is out of date: run ./gradlew :backend:billsRulesGolden and review the diff")
    }

    private suspend fun run(lab: BillsLab, c: Case): JsonObject {
        val ids = linkedMapOf("nobody" to UUID(0, 0).toString())
        fun JsonObject.text(key: String) = getValue(key).takeUnless { it is JsonNull }?.jsonPrimitive?.content
        fun JsonObject.id(key: String) = text(key)?.let { UUID.fromString(ids.getValue(it)) }
        fun JsonObject.cents(key: String) = text(key)!!.toLong()
        c.start.getValue("labels").forEach { ids[it.text("id")!!] = lab.label(it.text("name")!!).toString() }
        c.start.getValue("cards").forEach {
            ids[it.text("id")!!] = lab.card(
                it.text("name")!!, it.text("kind")!!, it.text("position")!!.toInt(), it.id("labelId"), it.text("labelFrom"), it.text("startMonth"), it.text("endMonth"),
            ).toString()
        }
        c.start.getValue("entries").forEach { lab.entry(it.id("typeId")!!, it.text("month")!!, it.cents("amountCents"), it.text("typed") == "true", it.text("payee")) }
        c.start.getValue("labeledSums").forEach { lab.txn(it.id("labelId"), "${it.text("month")}-10", it.cents("amountCents"), it.text("payee")!!) }
        c.start.getValue("balances").forEach { lab.balance(it.text("month")!!, it.cents("balanceBeforeCents")) }

        val calls = c.calls.map { (method, path, body) ->
            val realPath = path.split('/').joinToString("/") { part -> ids[part.substringBefore('?')]?.let { it + part.removePrefix(part.substringBefore('?')) } ?: part }
            val response = lab.http.request(realPath) {
                this.method = HttpMethod.parse(method)
                if (body != null) setBody(TextContent(swap(body, ids).toString(), ContentType.Application.Json))
            }
            val text = response.bodyAsText()
            val answer = if (text.isEmpty()) JsonNull else Json.parseToJsonElement(text)
            nameNew(answer, ids)
            buildJsonObject {
                put("method", method); put("path", path); put("body", body ?: JsonNull)
                put("status", response.status.value)
                put("response", swap(answer, ids.entries.associate { it.value to it.key }))
            }
        }
        return buildJsonObject {
            put("name", c.name)
            put("start", JsonObject(c.start.mapValues { JsonArray(it.value) }))
            put("calls", JsonArray(calls))
        }
    }

    /** Names the cards and labels [e] mentions for the first time. */
    private fun nameNew(e: JsonElement, ids: MutableMap<String, String>) {
        when (e) {
            is JsonArray -> e.jsonArray.forEach { nameNew(it, ids) }
            is JsonObject -> e.jsonObject.forEach { (key, v) ->
                if ((key == "typeId" || key == "labelId") && v is JsonPrimitive && v !is JsonNull && v.content !in ids.values) {
                    val prefix = if (key == "typeId") "new-" else "new-label-"
                    ids[prefix + (1 + ids.keys.count { it.matches(Regex("$prefix\\d+")) })] = v.content
                } else nameNew(v, ids)
            }
            else -> Unit
        }
    }

    /** Swaps the ids in typeId and labelId fields. */
    private fun swap(e: JsonElement, names: Map<String, String>): JsonElement = when (e) {
        is JsonArray -> JsonArray(e.map { swap(it, names) })
        is JsonObject -> JsonObject(e.mapValues { (key, v) ->
            if ((key == "typeId" || key == "labelId") && v is JsonPrimitive && v !is JsonNull) JsonPrimitive(names.getValue(v.content)) else swap(v, names)
        })
        else -> e
    }

    private companion object {
        const val TODAY = "?today=2026-12-20"
        @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
        val pretty = Json { prettyPrint = true; prettyPrintIndent = "  " }
    }
}
