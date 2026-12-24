package com.qualityspend

import com.qualityspend.db.Db
import com.qualityspend.db.uuid
import com.qualityspend.shared.api.MeResponse
import com.qualityspend.support.FakePlaid
import com.qualityspend.support.TestDb
import com.qualityspend.support.clientFor
import com.qualityspend.support.testServices
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.put
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.parallel.Isolated
import org.postgresql.ds.PGSimpleDataSource
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * V33 (design/onboarding/plan.md §7): people who exist when it runs have seen Getting started (`welcome` and
 * `welcome_web`); people who sign up after have not. It takes the shared database back to V32, so nothing may run
 * beside it ([Isolated]).
 */
@Isolated
class PersonGuidesMigrationTest {

    private fun migrate(to: String, clean: Boolean = false) {
        val source = PGSimpleDataSource().apply {
            setURL(System.getenv("TEST_DATABASE_URL") ?: "jdbc:postgresql://localhost:5432/qualityspend_test")
            user = System.getenv("TEST_DATABASE_USER") ?: "qualityspend"
            password = System.getenv("TEST_DATABASE_PASSWORD") ?: "qualityspend"
        }
        val flyway = Flyway.configure().dataSource(source).locations("classpath:db/migration").target(to).cleanDisabled(false).load()
        if (clean) flyway.clean()
        flyway.migrate()
    }

    /** Whatever happened, the next class finds the latest schema. */
    @AfterTest fun latest() = TestDb.reset()

    @Test fun `people before V33 have seen Getting started, people after have not`() {
        migrate("32", clean = true)
        val db = TestDb.db
        db.txBlocking {
            val old = one("INSERT INTO users (firebase_uid, email, display_name) VALUES ('dev-old', 'old@example.dev', 'old') RETURNING id") { it.uuid("id") }!!
            update("INSERT INTO person_guides (person_id, guide) VALUES (?, 'bills')", old)
            // Already has one of them (can't happen in production, but the seed must not trip over it).
            val partial = one("INSERT INTO users (firebase_uid, email, display_name) VALUES ('dev-partial', 'partial@example.dev', 'partial') RETURNING id") { it.uuid("id") }!!
            update("INSERT INTO person_guides (person_id, guide) VALUES (?, 'welcome')", partial)
        }
        migrate("33")
        Db.migrate(db.dataSource) // any later ones

        testApplication {
            application { module(testServices(FakePlaid())) }
            val old = clientFor("old")
            assertEquals(listOf("bills", "welcome", "welcome_web"), old.get("/v1/me").body<MeResponse>().seenGuides)
            assertEquals(listOf("welcome", "welcome_web"), clientFor("partial").get("/v1/me").body<MeResponse>().seenGuides)

            val new = clientFor("new")
            assertEquals(emptyList(), new.get("/v1/me").body<MeResponse>().seenGuides)
            repeat(2) { assertEquals(HttpStatusCode.NoContent, new.put("/v1/me/guides/welcome_web").status) }
            assertEquals(listOf("welcome_web"), new.get("/v1/me").body<MeResponse>().seenGuides)
            assertEquals(HttpStatusCode.NoContent, new.put("/v1/me/guides/welcome").status)
            assertEquals(listOf("welcome", "welcome_web"), new.get("/v1/me").body<MeResponse>().seenGuides)
            assertEquals(HttpStatusCode.BadRequest, new.put("/v1/me/guides/nope").status)
            assertEquals(listOf("welcome", "welcome_web"), new.get("/v1/me").body<MeResponse>().seenGuides)
        }
    }
}
