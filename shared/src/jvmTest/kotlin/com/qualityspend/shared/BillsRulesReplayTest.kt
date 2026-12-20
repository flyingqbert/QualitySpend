package com.qualityspend.shared

import com.qualityspend.shared.api.BillAmountUpdate
import com.qualityspend.shared.api.BillBalanceUpdate
import com.qualityspend.shared.api.BillCardDto
import com.qualityspend.shared.api.BillHistoryDto
import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillSuggestionsRequest
import com.qualityspend.shared.api.BillTypeUpdate
import com.qualityspend.shared.api.CreateBillTypeRequest
import com.qualityspend.shared.api.CreatedBillTypeDto
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.QualitySpendJson
import com.qualityspend.shared.api.RemoveBillTypeRequest
import com.qualityspend.shared.api.RemovedBillTypeDto
import com.qualityspend.shared.api.RestoreBillTypeRequest
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.core.map
import com.qualityspend.shared.fake.FakeBillCard
import com.qualityspend.shared.fake.FakeBillEntry
import com.qualityspend.shared.fake.FakeBillsError
import com.qualityspend.shared.fake.FakeBillsRepository
import com.qualityspend.shared.fake.FakeBillsServer
import com.qualityspend.shared.fake.FakeLabeledSum
import com.qualityspend.shared.model.BillKind
import com.qualityspend.shared.model.BillRemoval
import com.qualityspend.shared.model.BillSuggestion
import com.qualityspend.shared.model.HiddenBillSuggestions
import com.qualityspend.shared.model.Label
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.NewBillCard
import com.qualityspend.shared.model.billNameKey
import com.qualityspend.shared.model.toDomain
import com.qualityspend.shared.repo.AppClock
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * The fake follows the server: every call in `web/test/golden/bills-rules.json` (written by the backend's
 * BillsRulesGoldenTest from real answers) gets the same answer from [FakeBillsServer], and through
 * [FakeBillsRepository] the same models or error. If one fails, fix the fake, never the file.
 */
class BillsRulesReplayTest {
    @Serializable data class NameKey(val name: String, val key: String)
    @Serializable data class LabelRow(val id: String, val name: String)
    @Serializable data class CardRow(
        val id: String, val name: String, val kind: String, val position: Int, val labelId: String?, val labelFrom: String?, val startMonth: String?, val endMonth: String?,
    )
    @Serializable data class EntryRow(val typeId: String, val month: String, val amountCents: Long, val payee: String?, val typed: Boolean)
    @Serializable data class SumRow(val labelId: String, val month: String, val amountCents: Long, val payee: String?)
    @Serializable data class BalanceRow(val month: String, val balanceBeforeCents: Long)
    @Serializable data class Start(val labels: List<LabelRow>, val cards: List<CardRow>, val entries: List<EntryRow>, val labeledSums: List<SumRow>, val balances: List<BalanceRow>)
    @Serializable data class Call(val method: String, val path: String, val body: JsonElement, val status: Int, val response: JsonElement) {
        val parts = path.substringBefore('?').removePrefix("/v1/").split('/')
        val query = path.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.associate { it.substringBefore('=') to it.substringAfter('=') }
        val today = LocalDate.parse(query["today"] ?: "2026-12-20")
    }
    @Serializable data class Case(val name: String, val start: Start, val calls: List<Call>)
    @Serializable data class Golden(val about: String, val nameKeys: List<NameKey>, val cases: List<Case>)

    private val golden: Golden = QualitySpendJson.decodeFromString(File("../web/test/golden/bills-rules.json").readText())

    private fun Start.server() = FakeBillsServer(
        cards = cards.map { c ->
            FakeBillCard(c.id, c.name, BillKind.parse(c.kind), c.position, c.labelId, c.labelFrom?.let(YearMonth::parse), c.startMonth?.let(YearMonth::parse), c.endMonth?.let(YearMonth::parse))
        },
        labels = labels.map { Label(it.id, it.name) },
        entries = entries.map { FakeBillEntry(it.typeId, YearMonth.parse(it.month), it.amountCents, it.payee, it.typed) },
        sums = labeledSums.map { FakeLabeledSum(it.labelId, YearMonth.parse(it.month), it.amountCents, it.payee) },
        balances = balances.associate { YearMonth.parse(it.month) to it.balanceBeforeCents },
        date = LocalDate(2026, 12, 20),
    )

    private inline fun <reified T> Call.req(): T = QualitySpendJson.decodeFromJsonElement(body)
    private inline fun <reified T> T.wire(): JsonElement = QualitySpendJson.encodeToJsonElement(this)

    @Test fun `name keys match the database's`() {
        assertTrue(golden.nameKeys.size >= 12)
        golden.nameKeys.forEach { assertEquals(it.key, billNameKey(it.name), "key of \"${it.name}\"") }
    }

    @Test fun `the fake server answers every case as the real one did`() {
        assertTrue(golden.cases.size >= 41)
        golden.cases.forEach { c ->
            val server = c.start.server()
            c.calls.forEachIndexed { i, call ->
                val (status, answer) = try {
                    server.answer(call)
                } catch (e: FakeBillsError) {
                    e.status to ErrorResponse(e.code, e.message, e.field).wire()
                }
                val at = "${c.name}, call ${i + 1}: ${call.method} ${call.path}"
                assertEquals(call.response, answer, at)
                assertEquals(call.status, status, at)
            }
        }
    }

    private fun FakeBillsServer.answer(call: Call): Pair<Int, JsonElement> {
        val (top, id) = call.parts
        val last = call.parts.last()
        fun m() = YearMonth.parse(id)
        val today = call.today
        return when {
            top == "bill-suggestions" -> { if (last == "dismiss") dismiss(call.req()) else showAgain(call.req()); 204 to JsonNull }
            last == "chart" -> 200 to chart(id, YearMonth.parse(call.query.getValue("month"))).wire()
            last == "remove" -> 200 to remove(id, YearMonth.parse(call.req<RemoveBillTypeRequest>().month), today).wire()
            last == "restore" -> 200 to restore(id, call.req(), today).wire()
            top == "bill-types" && call.method == "PATCH" -> 200 to update(id, call.req(), today).wire()
            last == "types" -> create(m(), call.req<CreateBillTypeRequest>(), today).let { (r, added) -> (if (added) 201 else 200) to r.wire() }
            last == "balance" -> 200 to setBalance(m(), call.req<BillBalanceUpdate>().balanceBeforeCents, today).wire()
            top == "bills" && call.method == "GET" -> 200 to month(m(), today).wire()
            top == "bills" && call.method == "PUT" -> 200 to setAmount(last, m(), call.req<BillAmountUpdate>().amountCents!!, today).wire()
            top == "bills" && call.method == "DELETE" -> 200 to removeAmount(last, m(), today).wire()
            else -> error("No such call: ${call.method} ${call.path}")
        }
    }

    private class MovableClock(var date: LocalDate) : AppClock {
        override fun now() = Instant.parse("${date}T18:00:00Z")
        override fun today() = date
    }

    @Test fun `the fake repository gives every case's models and errors`() = runTest {
        // Requests the repository can't make: it has no such kind, and always sends keys or all.
        fun Call.possible() = !body.toString().contains("\"savings\"") && body.toString() != "{}"
        golden.cases.forEach { c ->
            val clock = MovableClock(LocalDate(2026, 12, 20))
            val repo = FakeBillsRepository(server = c.start.server(), clock = clock)
            c.calls.filter { it.possible() }.forEachIndexed { i, call ->
                clock.date = call.today
                val expected: Any = if (call.status >= 400) {
                    val e: ErrorResponse = QualitySpendJson.decodeFromJsonElement(call.response)
                    AppError.fromCode(call.status, e.code, e.message, field = e.field)
                } else call.models()
                val actual = when (val r = repo.answer(call)) {
                    is ApiResult.Ok -> r.value
                    is ApiResult.Err -> r.error
                }
                assertEquals(expected, actual, "${c.name}, call ${i + 1}: ${call.method} ${call.path}")
            }
        }
    }

    private inline fun <reified T> Call.sent(): T = QualitySpendJson.decodeFromJsonElement(response)

    private fun Call.models(): Any = when {
        status == 204 || parts.last() == "restore" -> Unit
        parts.last() == "chart" -> sent<BillHistoryDto>().toDomain()
        parts.last() == "remove" -> sent<RemovedBillTypeDto>().let { it.month.toDomain() to it.previous }
        method == "PATCH" -> sent<BillCardDto>().toDomain()
        parts.last() == "types" -> sent<CreatedBillTypeDto>().toDomain()
        else -> sent<BillMonthDto>().toDomain()
    }

    private suspend fun FakeBillsRepository.answer(call: Call): ApiResult<Any> {
        val (top, id) = call.parts
        val last = call.parts.last()
        fun m() = YearMonth.parse(id)
        return when {
            top == "bill-suggestions" -> {
                val req = call.req<BillSuggestionsRequest>()
                val keys = req.keys
                when {
                    last == "dismiss" -> hideSuggestions(YearMonth(2026, 12), keys?.single()).map { }
                    else -> restoreSuggestions(keys?.let { k -> HiddenBillSuggestions(k.map { BillSuggestion(it, it) }, all = false) })
                }
            }
            last == "chart" -> history(id, YearMonth.parse(call.query.getValue("month")))
            last == "remove" -> YearMonth.parse(call.req<RemoveBillTypeRequest>().month).let { m -> remove(id, m).map { month(m).value.value!! to it.previous } }
            last == "restore" -> call.req<RestoreBillTypeRequest>().let { undoRemove(BillRemoval(id, "", YearMonth.parse(it.month), it.previous)) }
            top == "bill-types" -> {
                val req = call.req<BillTypeUpdate>()
                val m = YearMonth.parse(req.month!!)
                val newLabel = req.newLabelName
                when {
                    req.name != null -> rename(id, req.name!!, m)
                    newLabel != null -> createLabel(id, newLabel, m)
                    else -> setLabel(id, req.labelId, m)
                }
            }
            last == "types" -> call.req<CreateBillTypeRequest>().let { add(NewBillCard(m(), BillKind.parse(it.kind), it.name, it.amountCents?.let(::Money), it.suggestionKey, it.createId)) }
            last == "balance" -> setBalanceBefore(m(), call.req<BillBalanceUpdate>().balanceBeforeCents?.let(::Money))
            call.method == "GET" -> refresh(m())
            call.method == "PUT" -> setAmount(last, m(), Money(call.req<BillAmountUpdate>().amountCents!!))
            else -> removeAmount(last, m())
        }
    }
}
