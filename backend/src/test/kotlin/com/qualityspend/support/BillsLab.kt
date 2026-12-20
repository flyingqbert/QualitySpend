package com.qualityspend.support

import com.qualityspend.Services
import com.qualityspend.apiJson
import com.qualityspend.db.uuid
import com.qualityspend.shared.api.BillAmountUpdate
import com.qualityspend.shared.api.BillBalanceUpdate
import com.qualityspend.shared.api.BillCardDto
import com.qualityspend.shared.api.BillHistoryDto
import com.qualityspend.shared.api.BillMonthDto
import com.qualityspend.shared.api.BillTypePreviousDto
import com.qualityspend.shared.api.BillTypeUpdate
import com.qualityspend.shared.api.CreateBillTypeRequest
import com.qualityspend.shared.api.CreatedBillTypeDto
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.shared.api.RemoveBillTypeRequest
import com.qualityspend.shared.api.RemovedBillTypeDto
import com.qualityspend.shared.api.RestoreBillTypeRequest
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.server.testing.ApplicationTestBuilder
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlin.test.assertEquals

/** What a month shows, for "this month didn't change": cards with their amounts, the totals and Left. */
data class MonthView(val month: String, val cards: List<List<Any?>>, val totals: List<Long?>)

/** One household's Bills, through the real API, with cards, entries, labels and transactions put straight in the database. */
class BillsLab private constructor(val s: Services, val http: HttpClient, val userId: UUID, private val user: String, val app: ApplicationTestBuilder) {

    companion object {
        suspend fun ApplicationTestBuilder.billsLab(s: Services, user: String = "matt"): BillsLab {
            val http = clientFor(user)
            http.get("/v1/me")
            val id = s.db.tx { one("SELECT id FROM users WHERE firebase_uid = ?", "dev-$user") { it.uuid("id") } }!!
            return BillsLab(s, http, id, user, this)
        }

        private fun first(month: String?): LocalDate? = month?.let { YearMonth.parse(it).atDay(1) }
        private var counter = 0
    }

    private val accounts = HashMap<Boolean, UUID>()

    fun card(
        name: String, kind: String = "bill", position: Int = 0, label: UUID? = null, labelFrom: String? = null,
        start: String? = null, end: String? = null,
    ): UUID = s.db.txBlocking {
        one(
            """INSERT INTO bill_types (user_id, name, kind, position, label_id, label_from, start_month, end_month)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""",
            userId, name, kind, position, label, first(labelFrom), first(start), first(end),
        ) { it.uuid("id") }!!
    }

    fun entry(card: UUID, month: String, cents: Long, typed: Boolean = false, payee: String? = null, paid: Boolean = false) {
        s.db.txBlocking {
            update("INSERT INTO bill_entries (type_id, month, amount_cents, payee, paid, manual) VALUES (?, ?, ?, ?, ?, ?)", card, first(month), cents, payee, paid, typed)
        }
    }

    fun label(name: String): UUID = s.db.txBlocking {
        one("INSERT INTO labels (user_id, name) VALUES (?, ?) RETURNING id", userId, name) { it.uuid("id") }!!
    }

    fun balance(month: String, cents: Long) {
        s.db.txBlocking { update("INSERT INTO bill_months (user_id, month, balance_before_cents) VALUES (?, ?, ?)", userId, first(month), cents) }
    }

    /** A transaction on [date] carrying [label], on a shown account (or a hidden one). */
    fun txn(label: UUID?, date: String, cents: Long, merchant: String = "Shop", pending: Boolean = false, shown: Boolean = true): UUID = s.db.txBlocking {
        val account = accounts.getOrPut(shown) {
            val item = one(
                "INSERT INTO plaid_items (user_id, plaid_item_id, access_token_enc) VALUES (?, ?, ?) RETURNING id", userId, "lab-$user-$shown", ByteArray(1),
            ) { it.uuid("id") }!!
            one(
                "INSERT INTO accounts (user_id, item_id, plaid_account_id, name, type, shown) VALUES (?, ?, ?, 'Card', 'credit', ?) RETURNING id",
                userId, item, "lab-$user-$shown", shown,
            ) { it.uuid("id") }!!
        }
        val id = one(
            "INSERT INTO transactions (user_id, account_id, plaid_txn_id, date, merchant, amount_cents, pending) VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id",
            userId, account, "lab-$user-${++counter}", LocalDate.parse(date), merchant, cents, pending,
        ) { it.uuid("id") }!!
        if (label != null) update("INSERT INTO transaction_labels (transaction_id, label_id) VALUES (?, ?)", id, label)
        id
    }

    fun relabel(txn: UUID, label: UUID) {
        s.db.txBlocking {
            update("DELETE FROM transaction_labels WHERE transaction_id = ?", txn)
            update("INSERT INTO transaction_labels (transaction_id, label_id) VALUES (?, ?)", txn, label)
        }
    }

    /** The card's start, end, label and label_from, as stored. */
    fun stored(card: UUID): List<String?> = s.db.txBlocking {
        one("SELECT start_month, end_month, label_id, label_from FROM bill_types WHERE id = ?", card) { rs ->
            listOf("start_month", "end_month", "label_id", "label_from").map { c -> rs.getString(c)?.removeSuffix("-01") }
        }!!
    }

    // ---------- Calls

    suspend fun month(m: String, today: String? = null): BillMonthDto = ok(http.get("/v1/bills/$m" + (today?.let { "?today=$it" } ?: "")))
    suspend fun chart(card: Any, m: String): BillHistoryDto = ok(http.get("/v1/bill-types/$card/chart?month=$m"))

    suspend fun create(
        m: String, name: String, kind: String = "bill", cents: Long? = null, suggestion: String? = null, createId: String = UUID.randomUUID().toString(),
    ): HttpResponse = http.post("/v1/bills/$m/types") { setBody(CreateBillTypeRequest(createId, kind, name, suggestion, cents)) }

    suspend fun patch(card: Any, req: BillTypeUpdate): HttpResponse = http.patch("/v1/bill-types/$card") { setBody(req) }
    suspend fun pick(card: Any, label: UUID, m: String): HttpResponse = patch(card, BillTypeUpdate(labelId = label.toString(), month = m))
    suspend fun remove(card: Any, m: String): HttpResponse = http.post("/v1/bill-types/$card/remove") { setBody(RemoveBillTypeRequest(m)) }
    suspend fun restore(card: Any, m: String, previous: BillTypePreviousDto): HttpResponse =
        http.post("/v1/bill-types/$card/restore") { setBody(RestoreBillTypeRequest(m, previous)) }
    suspend fun amount(card: Any, m: String, cents: Long): HttpResponse = http.put("/v1/bills/$m/types/$card") { setBody(BillAmountUpdate(cents)) }
    suspend fun setBalance(m: String, cents: Long?): HttpResponse = http.put("/v1/bills/$m/balance") { setBody(BillBalanceUpdate(cents)) }

    suspend fun added(m: String, name: String, kind: String = "bill", cents: Long? = null): String =
        ok<CreatedBillTypeDto>(create(m, name, kind, cents), 201).typeId
    suspend fun removed(card: Any, m: String): BillTypePreviousDto = ok<RemovedBillTypeDto>(remove(card, m)).previous!!
    suspend fun picked(card: Any, label: UUID, m: String): BillCardDto = ok(pick(card, label, m))

    /** Every month in the range, as the screen shows it. */
    suspend fun views(from: String, to: String): List<MonthView> =
        generateSequence(YearMonth.parse(from)) { it.plusMonths(1) }.takeWhile { it <= YearMonth.parse(to) }.toList().map { m ->
            val d = month(m.toString())
            MonthView(
                d.month, d.cards.map { listOf(it.typeId, it.name, it.kind, it.amountCents, it.payee, it.paid, it.source) },
                listOf(d.billsTotalCents, d.withholdingTotalCents, d.leftCents),
            )
        }

    suspend inline fun <reified T> ok(r: HttpResponse, status: Int = 200): T {
        val text = r.bodyAsText()
        assertEquals(status, r.status.value, text)
        return apiJson.decodeFromString(text)
    }

    suspend fun refused(r: HttpResponse, status: Int, code: String, message: String? = null, field: String? = null) {
        val text = r.bodyAsText()
        assertEquals(status, r.status.value, text)
        val e: ErrorResponse = apiJson.decodeFromString(text)
        assertEquals(code, e.code)
        if (message != null) assertEquals(message, e.message)
        if (field != null) assertEquals(field, e.field)
    }
}

/** "name amount" per card, in order ("Phone —" without an amount). */
fun BillMonthDto.words(): List<String> = cards.map { "${it.name} ${it.amountCents ?: "—"}" }

/** Amounts by month, only the months with one. */
fun BillHistoryDto.amounts(): Map<String, Long> = points.mapNotNull { p -> p.amountCents?.let { p.month to it } }.toMap()
