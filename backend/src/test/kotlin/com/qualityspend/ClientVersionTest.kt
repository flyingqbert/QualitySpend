package com.qualityspend

import com.qualityspend.config.AppConfig
import com.qualityspend.shared.api.ErrorResponse
import com.qualityspend.support.apiTest
import com.qualityspend.support.clientFor
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
import io.ktor.serialization.kotlinx.json.json
import io.ktor.http.HttpStatusCode
import java.io.File
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClientVersionTest {

    @Test fun `versions compare number by number`() {
        assertTrue(isOlderVersion("1.9.2", "1.10.0"))
        assertFalse(isOlderVersion("1.10.0", "1.9.2"))
        assertFalse(isOlderVersion("1.4", "1.4.0"))
        assertTrue(isOlderVersion("1.3.9-debug", "1.4.0"))
        assertFalse(isOlderVersion("1.4.0-debug", "1.4.0"))
        assertTrue(isOlderVersion("dev", "0.1.0"))
    }

    @Test fun `MIN_CLIENT_VERSION_ANDROID is read from the environment, unset means no check`() {
        val base = mapOf(
            "APP_ENV" to "local", "FIREBASE_PROJECT_ID" to "p", "PLAID_CLIENT_ID" to "c", "PLAID_SECRET" to "s",
            "TOKEN_ENCRYPTION_KEY" to Base64.getEncoder().encodeToString(ByteArray(32)),
        )
        val none = File("does-not-exist.env")
        assertEquals(emptyMap(), AppConfig.load(base, none).minClientVersions)
        assertEquals(mapOf("android" to "1.4.0"), AppConfig.load(base + ("MIN_CLIENT_VERSION_ANDROID" to " 1.4.0 "), none).minClientVersions)
    }

    @Test fun `an Android build older than the minimum gets 426 upgrade_required`() =
        apiTest(minClientVersions = mapOf("android" to "1.4.0")) { _ ->
            val matt = clientFor("matt") // sends X-Device-Platform: ios
            val android = createClient {
                install(ContentNegotiation) { json(apiJson) }
                defaultRequest {
                    header("Authorization", "Bearer dev-matt")
                    header("X-Device-Id", "matt-pixel-0001")
                    header("X-Device-Platform", "android")
                }
            }
            suspend fun me(version: String?, platform: String?, devicePlatform: String = "android") =
                (if (devicePlatform == "android") android else matt).get("/v1/me") {
                version?.let { header("X-Client-Version", it) }
                platform?.let { header("X-Client-Platform", it) }
            }

            val old = me("1.3.0", "android")
            assertEquals(HttpStatusCode.UpgradeRequired, old.status)
            assertEquals("upgrade_required", old.body<ErrorResponse>().code)
            // A build from before the header: too old once a minimum is set.
            assertEquals(HttpStatusCode.UpgradeRequired, me(null, null).status)
            assertEquals(HttpStatusCode.OK, me("1.4.0", "android").status)
            assertEquals(HttpStatusCode.OK, me("2.0", null).status)
            // Other platforms have no minimum here.
            assertEquals(HttpStatusCode.OK, me("0.1.0", "ios", devicePlatform = "ios").status)
            assertEquals(HttpStatusCode.OK, matt.get("/v1/me").status)
            // Not the API: never checked.
            assertEquals(HttpStatusCode.OK, matt.get("/health") { header("X-Client-Platform", "android") }.status)
        }

    @Test fun `without a minimum nothing is checked`() = apiTest { _ ->
        val r = clientFor("matt").get("/v1/me") { header("X-Client-Platform", "android"); header("X-Client-Version", "0.0.1") }
        assertEquals(HttpStatusCode.OK, r.status)
    }
}
