package com.qualityspend

import com.qualityspend.db.Db
import com.qualityspend.db.Tx
import com.qualityspend.db.date
import com.qualityspend.db.uuid
import com.qualityspend.service.BillsService
import com.qualityspend.support.TestClock
import com.qualityspend.support.TestDb
import kotlinx.coroutines.runBlocking
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.parallel.Isolated
import org.postgresql.ds.PGSimpleDataSource
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * V31 over V30 data: which cards become permanent, and that no month's totals or Left change. It takes the shared
 * database back to V30, so nothing may run beside it ([Isolated]; the test task also runs one class at a time).
 */
@Isolated
class BillsMigrationTest {

    /** Its own connections: the pinned date must not stay on the test pool's. */
    private fun migrate(to: String, today: String? = null, clean: Boolean = false) {
        val source = PGSimpleDataSource().apply {
            setURL(System.getenv("TEST_DATABASE_URL") ?: "jdbc:postgresql://localhost:5432/qualityspend_test")
            user = System.getenv("TEST_DATABASE_USER") ?: "qualityspend"
            password = System.getenv("TEST_DATABASE_PASSWORD") ?: "qualityspend"
        }
        val flyway = Flyway.configure().dataSource(source).locations("classpath:db/migration").target(to).cleanDisabled(false)
            .apply { if (today != null) initSql("SET qualityspend.migration_today = '$today'") }.load()
        if (clean) flyway.clean()
        flyway.migrate()
    }

    /** Whatever happened, the next class finds the latest schema. */
    @AfterTest fun latest() = TestDb.reset()

    private data class Old(val kind: String, val label: UUID?)

    /** The amounts each month showed before V31, worked out here from the rows (a frozen copy of those rules). */
    private class Before(tx: Tx, userId: UUID) {
        val types = tx.query("SELECT id, kind, label_id FROM bill_types WHERE user_id = ?", userId) { it.uuid("id") to Old(it.getString("kind"), it.getObject("label_id", UUID::class.java)) }.toMap()
        private val entries = tx.query("SELECT e.* FROM bill_entries e JOIN bill_types t ON t.id = e.type_id WHERE t.user_id = ?", userId) {
            Triple(it.uuid("type_id"), YearMonth.from(it.date("month")), it.getLong("amount_cents") to it.getBoolean("manual"))
        }
        private val sums = tx.query(
            """SELECT tl.label_id, t.date, t.amount_cents FROM transaction_labels tl JOIN transactions t ON t.id = tl.transaction_id
               JOIN accounts a ON a.id = t.account_id WHERE a.shown AND NOT t.pending AND t.user_id = ?""",
            userId,
        ) { Triple(it.uuid("label_id"), YearMonth.from(it.date("date")), it.getLong("amount_cents")) }
        private val balances = tx.query("SELECT month, balance_before_cents FROM bill_months WHERE user_id = ?", userId) { YearMonth.from(it.date("month")) to it.getLong("balance_before_cents") }.toMap()

        fun value(id: UUID, m: YearMonth): Long? {
            val t = types.getValue(id)
            if (t.kind == "withholding") {
                val set = entries.filter { types.getValue(it.first).kind == "withholding" && it.second <= m }.maxOfOrNull { it.second } ?: return null
                return entries.firstOrNull { it.first == id && it.second == set }?.third?.first
            }
            val entry = entries.firstOrNull { it.first == id && it.second == m }?.third
            if (entry != null && !entry.second) return entry.first
            return sums.filter { it.first == t.label && it.second == m }.takeIf { it.isNotEmpty() }?.sumOf { it.third } ?: entry?.first
        }

        fun shown(m: YearMonth): Set<UUID> = types.keys.filter { value(it, m) != null || value(it, m.minusMonths(1)) != null }.toSet()

        /** Bills, withholding and Left. */
        fun totals(m: YearMonth): List<Long?> {
            fun sum(kind: String) = types.filter { it.value.kind == kind }.keys.sumOf { value(it, m) ?: 0 }
            return listOf(sum("bill"), sum("withholding"), balances[m]?.let { it - sum("bill") - sum("withholding") })
        }
    }

    private fun check(today: String) {
        migrate("30", clean = true)
        val thisMonth = YearMonth.parse(today.take(7))
        val db = TestDb.db
        lateinit var ids: Map<String, UUID>
        val (matt, ana) = db.txBlocking {
            val users = listOf("matt", "ana").map { u -> one("INSERT INTO users (firebase_uid) VALUES (?) RETURNING id", u) { it.uuid("id") }!! }
            ids = seed(users[0], thisMonth)
            users
        }
        val before = db.txBlocking { Before(this, matt) }
        val months = generateSequence(YearMonth.parse("2026-01")) { it.plusMonths(1) }.takeWhile { it <= thisMonth.plusYears(1) }.toList()
        val totals = months.map { before.totals(it) }

        migrate("31", today)

        val permanent = db.txBlocking { query("SELECT id, start_month FROM bill_types WHERE start_month IS NOT NULL") { it.uuid("id") to it.date("start_month") } }
        assertEquals(before.shown(thisMonth), permanent.map { it.first }.toSet())
        assertEquals(setOf(thisMonth.atDay(1)), permanent.map { it.second }.toSet())
        assertEquals(
            setOf("active", "last month", "posted", "typed", "carried", "shared a", "shared b"),
            ids.filterValues { id -> permanent.any { it.first == id } }.keys,
        )
        Db.migrate(db.dataSource) // any later ones, which the service needs
        val bills = BillsService(db, TestClock().apply { set("${today}T18:00:00Z") })
        runBlocking {
            assertEquals(totals, months.map { m -> bills.month(matt, m, LocalDate.parse(today)).let { listOf(it.billsTotalCents, it.withholdingTotalCents, it.leftCents) } })
            // The months before this one still show just the same cards.
            months.filter { it < thisMonth }.forEach { m ->
                assertEquals(before.shown(m), bills.month(matt, m, LocalDate.parse(today)).cards.map { UUID.fromString(it.typeId) }.toSet(), "$m")
            }
            assertEquals(emptyList(), bills.month(matt, thisMonth, LocalDate.parse(today)).suggestions)
            assertEquals(8, bills.month(ana, thisMonth, LocalDate.parse(today)).suggestions.size)
        }
        assertTrue(totals.any { (it[0] ?: 0) > 0 })
    }

    private fun Tx.seed(user: UUID, m: YearMonth): Map<String, UUID> {
        var pos = 0
        fun label(name: String) = one("INSERT INTO labels (user_id, name) VALUES (?, ?) RETURNING id", user, name) { it.uuid("id") }!!
        fun type(name: String, kind: String = "bill", label: UUID? = null) =
            one("INSERT INTO bill_types (user_id, name, kind, position, label_id) VALUES (?, ?, ?, ?, ?) RETURNING id", user, name, kind, pos++, label) { it.uuid("id") }!!
        fun entry(t: UUID, month: YearMonth, cents: Long, manual: Boolean = false) =
            update("INSERT INTO bill_entries (type_id, month, amount_cents, manual) VALUES (?, ?, ?, ?)", t, month.atDay(1), cents, manual)
        val accounts = listOf(true, false).map { shown ->
            val item = one("INSERT INTO plaid_items (user_id, plaid_item_id, access_token_enc) VALUES (?, ?, ?) RETURNING id", user, "i-$shown", ByteArray(1)) { it.uuid("id") }!!
            one("INSERT INTO accounts (user_id, item_id, plaid_account_id, name, type, shown) VALUES (?, ?, ?, 'Card', 'credit', ?) RETURNING id", user, item, "a-$shown", shown) { it.uuid("id") }!!
        }
        var n = 0
        fun txn(label: UUID, date: LocalDate, cents: Long, shown: Boolean = true, pending: Boolean = false) {
            val id = one(
                "INSERT INTO transactions (user_id, account_id, plaid_txn_id, date, merchant, amount_cents, pending) VALUES (?, ?, ?, ?, 'Shop', ?, ?) RETURNING id",
                user, accounts[if (shown) 0 else 1], "t-${++n}", date, cents, pending,
            ) { it.uuid("id") }!!
            update("INSERT INTO transaction_labels (transaction_id, label_id) VALUES (?, ?)", id, label)
        }
        val ids = linkedMapOf<String, UUID>()
        ids["active"] = type("Electric").also { t -> for (k in 0..4L) entry(t, m.minusMonths(k), 1_000 + k) }
        ids["last month"] = type("Water").also { entry(it, m.minusMonths(1), 2_000) }
        ids["finished"] = type("Old phone").also { entry(it, m.minusMonths(2), 3_000) }
        val posted = label("Posted"); ids["posted"] = type("Internet", label = posted)
        txn(posted, m.minusMonths(1).atDay(1), 4_000); txn(posted, m.minusMonths(5).atEndOfMonth(), 4_100)
        ids["typed"] = type("Gas").also { entry(it, m, 5_000, manual = true) }
        val hidden = label("Hidden"); ids["hidden account"] = type("Trash", label = hidden); txn(hidden, m.atDay(1), 6_000, shown = false)
        val off = label("Off"); ids["hidden account, last month"] = type("Pool", label = off); txn(off, m.minusMonths(1).atDay(9), 6_100, shown = false)
        val shared = label("Shared"); ids["shared a"] = type("Cell", label = shared); ids["shared b"] = type("Mobile", label = shared)
        txn(shared, m.minusMonths(1).atEndOfMonth(), 6_200); txn(shared, m.minusMonths(4).atDay(2), 6_300)
        val pending = label("Pending"); ids["pending only"] = type("Cable", label = pending); txn(pending, m.atDay(1), 6_500, pending = true)
        val earlier = label("Earlier"); ids["label, long ago"] = type("Gym", label = earlier); txn(earlier, m.minusMonths(2).atEndOfMonth(), 6_600)
        ids["nothing"] = type("Empty")
        // An older set with two items, then the latest with one: it carries into this month, and the other isn't in it.
        ids["carried"] = type("Minimum", "withholding").also { entry(it, m.minusMonths(6), 7_000); entry(it, m.minusMonths(3), 7_500) }
        ids["not in the set"] = type("Spring ball", "withholding").also { entry(it, m.minusMonths(6), 8_000) }
        for (k in 0..3L) update("INSERT INTO bill_months (user_id, month, balance_before_cents) VALUES (?, ?, ?)", user, m.minusMonths(k).atDay(1), 50_000)
        return ids
    }

    @Test fun `on the last day of a month`() = check("2026-12-31")

    @Test fun `on the first day of the next`() = check("2027-01-01")
}
