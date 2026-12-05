package com.qualityspend

import com.qualityspend.auth.AuthUser
import com.qualityspend.service.UserService
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.support.TestDb
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** ALLOWED_EMAILS: only invited, verified emails may create an account; existing accounts always get in. */
class InviteOnlyTest {
    @Test fun `an invited email signs up, anyone else gets not_invited`() = apiTest(allowedEmails = setOf("matt@example.dev")) { _ ->
        assertEquals(HttpStatusCode.OK, clientFor("matt").get("/v1/me").status)
        val stranger = clientFor("stranger").get("/v1/me")
        assertEquals(HttpStatusCode.Forbidden, stranger.status)
        assertEquals("not_invited", stranger.body<ErrorResponse>().code)
    }

    @Test fun `with no list anyone may sign up`() = apiTest { _ ->
        assertEquals(HttpStatusCode.OK, clientFor("anyone").get("/v1/me").status)
    }

    @Test fun `the email must be verified, matches in any case, and existing users are never turned away`() = runBlocking {
        TestDb.reset()
        val open = UserService(TestDb.db)
        val gated = UserService(TestDb.db, setOf("matt@example.com"))
        fun user(uid: String, email: String?, verified: Boolean) = AuthUser(uid, email, null, authTime = null, emailVerified = verified)

        assertFailsWith<ApiException> { gated.upsert(user("u1", "matt@example.com", verified = false)) }
        assertFailsWith<ApiException> { gated.upsert(user("u2", null, verified = true)) }
        gated.upsert(user("u3", " MATT@example.com", verified = true))

        val early = open.upsert(user("u4", "kim@example.com", verified = true)) // signed up before the list existed
        assertEquals(early, gated.upsert(user("u4", "kim@example.com", verified = true)))
    }
}
