package com.qualityspend.db

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.flywaydb.core.Flyway
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import javax.sql.DataSource

/**
 * A thin layer over JDBC. SQL lives next to the code that uses it, parameters are always
 * bound (never concatenated) and every call runs inside a transaction.
 */
class Db(val dataSource: DataSource) {

    /** Runs [block] in a transaction on the IO dispatcher; commits on success, rolls back on any error. */
    suspend fun <T> tx(block: Tx.() -> T): T = withContext(Dispatchers.IO) { txBlocking(block) }

    /**
     * Runs [block] in a READ ONLY transaction that is always rolled back: Postgres refuses any write in it, so a
     * caller (the previews) can't change data even by mistake.
     */
    suspend fun <T> readTx(block: Tx.() -> T): T = withContext(Dispatchers.IO) {
        dataSource.connection.use { conn ->
            conn.autoCommit = false
            try {
                conn.createStatement().use { it.execute("SET TRANSACTION READ ONLY") }
                Tx(conn).block()
            } finally {
                conn.rollback()
            }
        }
    }

    fun <T> txBlocking(block: Tx.() -> T): T =
        dataSource.connection.use { conn ->
            conn.autoCommit = false
            try {
                val result = Tx(conn).block()
                conn.commit()
                result
            } catch (e: Throwable) {
                conn.rollback()
                throw e
            }
        }

    companion object {
        fun connect(url: String, user: String, password: String, maxPool: Int = 10): Db {
            val config = HikariConfig().apply {
                jdbcUrl = url
                username = user
                this.password = password
                maximumPoolSize = maxPool
                isAutoCommit = false
            }
            return Db(HikariDataSource(config))
        }

        fun migrate(dataSource: DataSource, clean: Boolean = false) {
            val flyway = Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .cleanDisabled(!clean)
                .load()
            if (clean) flyway.clean()
            flyway.migrate()
        }
    }
}

class Tx(val conn: Connection) {

    fun update(sql: String, vararg params: Any?): Int =
        conn.prepareStatement(sql).use { st ->
            bind(st, params)
            st.executeUpdate()
        }

    fun <T> query(sql: String, vararg params: Any?, map: (ResultSet) -> T): List<T> =
        conn.prepareStatement(sql).use { st ->
            bind(st, params)
            st.executeQuery().use { rs ->
                val out = ArrayList<T>()
                while (rs.next()) out += map(rs)
                out
            }
        }

    fun <T> one(sql: String, vararg params: Any?, map: (ResultSet) -> T): T? = query(sql, *params, map = map).firstOrNull()

    fun exists(sql: String, vararg params: Any?): Boolean = one(sql, *params) { true } ?: false

    /** A SQL uuid[] array for `= ANY(?)` filters. */
    fun uuids(ids: Collection<UUID>): java.sql.Array = conn.createArrayOf("uuid", ids.toTypedArray())

    /** A SQL text[] array for `= ANY(?)` filters and `unnest`. */
    fun texts(values: Collection<String>): java.sql.Array = conn.createArrayOf("text", values.toTypedArray())

    /** A SQL int4[] array for `unnest`. */
    fun ints(values: Collection<Int>): java.sql.Array = conn.createArrayOf("int4", values.toTypedArray())

    /** Runs [sql] once per entry of [rows] as one JDBC batch (one round trip). Returns each row's update count. */
    fun batch(sql: String, rows: List<List<Any?>>): IntArray {
        if (rows.isEmpty()) return IntArray(0)
        return conn.prepareStatement(sql).use { st ->
            rows.forEach { row ->
                bind(st, row.toTypedArray())
                st.addBatch()
            }
            st.executeBatch()
        }
    }

    private fun bind(st: PreparedStatement, params: Array<out Any?>) {
        params.forEachIndexed { i, p ->
            val idx = i + 1
            when (p) {
                null -> st.setNull(idx, java.sql.Types.NULL)
                is LocalDate -> st.setObject(idx, p)
                is Instant -> st.setTimestamp(idx, Timestamp.from(p))
                is ByteArray -> st.setBytes(idx, p)
                is java.sql.Array -> st.setArray(idx, p)
                else -> st.setObject(idx, p)
            }
        }
    }
}

fun ResultSet.uuid(col: String): UUID = getObject(col, UUID::class.java)
fun ResultSet.uuidOrNull(col: String): UUID? = getObject(col, UUID::class.java)
fun ResultSet.longOrNull(col: String): Long? = getLong(col).takeUnless { wasNull() }
fun ResultSet.date(col: String): LocalDate = getObject(col, LocalDate::class.java)
fun ResultSet.instantOrNull(col: String): Instant? = getTimestamp(col)?.toInstant()
