package com.qualityspend

import com.qualityspend.config.AppConfig
import com.qualityspend.config.FcmTokenSource
import com.qualityspend.config.PushSenderKind
import java.io.File
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppConfigTest {
    private val noFile = File("does-not-exist.env")
    private val base = mapOf(
        "FIREBASE_PROJECT_ID" to "p",
        "PLAID_CLIENT_ID" to "c",
        "PLAID_SECRET" to "s",
        "TOKEN_ENCRYPTION_KEY" to Base64.getEncoder().encodeToString(ByteArray(32)),
    )
    private val prodDb = mapOf("DATABASE_URL" to "jdbc:postgresql://db/x", "DATABASE_USER" to "u", "DATABASE_PASSWORD" to "pw")

    private fun load(vararg extra: Pair<String, String>) = AppConfig.load(base + extra, noFile)

    @Test fun `APP_ENV is required`() {
        assertFailsWith<IllegalStateException> { load() }
    }

    @Test fun `local shortcuts only work locally`() {
        val local = load("APP_ENV" to "local", "DEV_AUTH_ENABLED" to "true", "PLAID_WEBHOOK_VERIFY" to "false")
        assertTrue(local.devAuthEnabled)
        assertFalse(load("APP_ENV" to "local").devAuthEnabled) // local alone isn't enough
        assertFalse(load("APP_ENV" to "local", "DEV_AUTH_ENABLED" to "false").devAuthEnabled)
        assertFalse(local.plaidWebhookVerify)

        val prod = AppConfig.load(base + prodDb + mapOf("APP_ENV" to "production", "DEV_AUTH_ENABLED" to "true", "PLAID_WEBHOOK_VERIFY" to "false"), noFile)
        assertFalse(prod.devAuthEnabled)
        assertTrue(prod.plaidWebhookVerify)
    }

    @Test fun `CORS allows the web dev server locally unless CORS_ORIGINS says otherwise`() {
        assertEquals(listOf("http://localhost:3000"), load("APP_ENV" to "local").corsOrigins)
        assertEquals(
            listOf("http://localhost:3000", "https://app.example.test"),
            load("APP_ENV" to "local", "CORS_ORIGINS" to "http://localhost:3000, https://app.example.test").corsOrigins,
        )
        val prod = AppConfig.load(base + prodDb + mapOf("APP_ENV" to "production"), noFile)
        assertEquals(emptyList(), prod.corsOrigins)
    }

    @Test fun `production needs its own database login`() {
        assertFailsWith<IllegalStateException> { load("APP_ENV" to "production") }
    }

    @Test fun `APP_ENV=local is refused on Cloud Run`() {
        assertFailsWith<IllegalStateException> { load("APP_ENV" to "local", "K_SERVICE" to "api") }
    }

    @Test fun `ALLOWED_EMAILS is trimmed and lower-cased, and Cloud Run can't start without it`() {
        val prod = base + prodDb + mapOf("APP_ENV" to "production")
        assertEquals(setOf("matt@example.com", "kim@example.com"), AppConfig.load(prod + ("ALLOWED_EMAILS" to " Matt@Example.com,kim@example.com ,"), noFile).allowedEmails)
        assertEquals(emptySet(), AppConfig.load(prod, noFile).allowedEmails)
        val cloudRun = prod + mapOf(
            "K_SERVICE" to "api",
            "CLOUD_TASKS_QUEUE" to "projects/p/locations/l/queues/q",
            "INTERNAL_BASE_URL" to "https://api.example.test",
            "INTERNAL_INVOKER" to "tasks@p.iam.gserviceaccount.com",
        )
        val e = assertFailsWith<IllegalStateException> { AppConfig.load(cloudRun, noFile) }
        assertTrue("ALLOWED_EMAILS" in e.message.orEmpty())
        val push = mapOf("PUSH_SENDER" to "fcm", "NOTIFICATIONS_TICK_SCHEDULED" to "true")
        assertEquals(setOf("matt@example.com"), AppConfig.load(cloudRun + push + ("ALLOWED_EMAILS" to "matt@example.com"), noFile).allowedEmails)
    }

    @Test fun `PUSH_SENDER is log locally by default, off outside local unless set, and log only while dark-launched`() {
        val prod = base + prodDb + mapOf("APP_ENV" to "production")
        assertEquals(PushSenderKind.Log, load("APP_ENV" to "local").pushSender)
        assertEquals(PushSenderKind.Off, load("APP_ENV" to "local", "PUSH_SENDER" to "off").pushSender)
        assertEquals(PushSenderKind.Off, AppConfig.load(prod, noFile).pushSender)
        assertFailsWith<IllegalStateException> { AppConfig.load(prod + ("PUSH_SENDER" to "log"), noFile) }
        assertEquals(PushSenderKind.Log, AppConfig.load(prod + mapOf("PUSH_SENDER" to "log", "PUSH_DARK_LAUNCH" to "true"), noFile).pushSender)
        assertFailsWith<IllegalStateException> { load("APP_ENV" to "local", "PUSH_SENDER" to "apns") }
        assertEquals(null, load("APP_ENV" to "local").fcmTokenSource)
    }

    @Test fun `PUSH_SENDER=fcm locally needs the gcloud token source, and production takes fcm, the dark launch or off`() {
        // Locally: real sends are opt-in, with the developer's gcloud login (no metadata server off Google Cloud).
        val e = assertFailsWith<IllegalStateException> { load("APP_ENV" to "local", "PUSH_SENDER" to "fcm") }
        assertTrue("FCM_ACCESS_TOKEN_SOURCE=gcloud" in e.message.orEmpty())
        val local = load("APP_ENV" to "local", "PUSH_SENDER" to "fcm", "FCM_ACCESS_TOKEN_SOURCE" to "gcloud")
        assertEquals(PushSenderKind.Fcm, local.pushSender)
        assertEquals(FcmTokenSource.Gcloud, local.fcmTokenSource)
        assertFailsWith<IllegalStateException> { load("APP_ENV" to "local", "PUSH_SENDER" to "fcm", "FCM_ACCESS_TOKEN_SOURCE" to "keyfile") }

        val cloudRun = base + prodDb + mapOf(
            "APP_ENV" to "production",
            "K_SERVICE" to "api",
            "CLOUD_TASKS_QUEUE" to "projects/p/locations/l/queues/q",
            "INTERNAL_BASE_URL" to "https://api.example.test",
            "INTERNAL_INVOKER" to "tasks@p.iam.gserviceaccount.com",
            "ALLOWED_EMAILS" to "matt@example.com",
            "NOTIFICATIONS_TICK_SCHEDULED" to "true",
        )
        // Production, one combination at a time.
        val fcm = AppConfig.load(cloudRun + ("PUSH_SENDER" to "fcm"), noFile)
        assertEquals(PushSenderKind.Fcm, fcm.pushSender)
        assertEquals(FcmTokenSource.Metadata, fcm.fcmTokenSource)
        val dark = AppConfig.load(cloudRun + mapOf("PUSH_SENDER" to "log", "PUSH_DARK_LAUNCH" to "true"), noFile)
        assertEquals(PushSenderKind.Log, dark.pushSender)
        assertEquals(null, dark.fcmTokenSource)
        // The kill switch: an explicit off starts, and needs no tick job (nothing is evaluated or sent).
        val off = AppConfig.load(cloudRun - "NOTIFICATIONS_TICK_SCHEDULED" + ("PUSH_SENDER" to "off"), noFile)
        assertEquals(PushSenderKind.Off, off.pushSender)
        assertEquals(PushSenderKind.Off, AppConfig.load(cloudRun + ("PUSH_SENDER" to "off"), noFile).pushSender)
        // fcm and log still need the tick job.
        for (on in listOf(mapOf("PUSH_SENDER" to "fcm"), mapOf("PUSH_SENDER" to "log", "PUSH_DARK_LAUNCH" to "true"))) {
            val err = assertFailsWith<IllegalStateException> { AppConfig.load(cloudRun - "NOTIFICATIONS_TICK_SCHEDULED" + on, noFile) }
            assertTrue("NOTIFICATIONS_TICK_SCHEDULED" in err.message.orEmpty(), err.message)
        }
        // Refused: unset, unknown, log without the dark launch, and the local-only gcloud token source.
        for (bad in listOf(emptyMap(), mapOf("PUSH_SENDER" to "apns"), mapOf("PUSH_SENDER" to "log"))) {
            val err = assertFailsWith<IllegalStateException> { AppConfig.load(cloudRun + bad, noFile) }
            assertTrue("PUSH_SENDER" in err.message.orEmpty(), err.message)
        }
        assertFailsWith<IllegalStateException> {
            AppConfig.load(cloudRun + mapOf("PUSH_SENDER" to "fcm", "FCM_ACCESS_TOKEN_SOURCE" to "gcloud"), noFile)
        }
    }

    @Test fun `on Google Cloud, push other than off needs the notification tick scheduled`() {
        val cloud = base + prodDb + mapOf(
            "APP_ENV" to "production",
            "CLOUD_TASKS_QUEUE" to "projects/p/locations/l/queues/q",
            "INTERNAL_BASE_URL" to "https://api.example.test",
            "INTERNAL_INVOKER" to "tasks@p.iam.gserviceaccount.com",
        )
        val dark = cloud + mapOf("PUSH_SENDER" to "log", "PUSH_DARK_LAUNCH" to "true")
        assertEquals(PushSenderKind.Off, AppConfig.load(cloud, noFile).pushSender) // off needs no tick
        val e = assertFailsWith<IllegalStateException> { AppConfig.load(dark, noFile) }
        assertTrue("NOTIFICATIONS_TICK_SCHEDULED" in e.message.orEmpty())
        assertFailsWith<IllegalStateException> { AppConfig.load(dark + ("NOTIFICATIONS_TICK_SCHEDULED" to "false"), noFile) }
        assertEquals(PushSenderKind.Log, AppConfig.load(dark + ("NOTIFICATIONS_TICK_SCHEDULED" to "true"), noFile).pushSender)
        // Locally the in-process ticker runs it.
        assertEquals(PushSenderKind.Log, load("APP_ENV" to "local").pushSender)
    }
}
