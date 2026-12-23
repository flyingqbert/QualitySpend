package com.qualityspend.config

import java.io.File
import java.util.Base64

/**
 * PUSH_SENDER (design/push-notifications/delivery.md §7): `fcm` sends through FCM HTTP v1; `log` writes each push to
 * the log instead of sending it (the local default); `off` evaluates and sends nothing.
 */
enum class PushSenderKind { Fcm, Log, Off }

/**
 * Where `PUSH_SENDER=fcm` gets its access token: the Cloud Run service account (metadata server), or locally, opt-in,
 * the developer's `gcloud` login (`FCM_ACCESS_TOKEN_SOURCE=gcloud`; delivery.md §11 decision 3).
 */
enum class FcmTokenSource { Metadata, Gcloud }

enum class PlaidEnv(val baseUrl: String) {
    SANDBOX("https://sandbox.plaid.com"),
    PRODUCTION("https://production.plaid.com"),
}

data class AppConfig(
    val port: Int,
    val isLocal: Boolean,
    val corsOrigins: List<String>,
    val databaseUrl: String,
    val databaseUser: String,
    val databasePassword: String,
    /** DATABASE_POOL_SIZE: connections per instance (Cloud Run: 5, so 3 instances stay under the small Cloud SQL tier's limit). */
    val databasePoolSize: Int = 10,
    val firebaseProjectId: String,
    val devAuthEnabled: Boolean,
    val plaidClientId: String,
    val plaidSecret: String,
    val plaidEnv: PlaidEnv,
    val plaidWebhookUrl: String?,
    val plaidWebhookVerify: Boolean,
    val tokenEncryptionKey: ByteArray,
    /**
     * MIN_CLIENT_VERSION_ANDROID / _IOS / _WEB: older builds of that platform get 426 upgrade_required. Unset = no check.
     * Keyed by [com.qualityspend.ClientPlatform.wire].
     */
    val minClientVersions: Map<String, String> = emptyMap(),
    /**
     * PLAID_WEB_REDIRECT_URIS: this environment's allow-list of Plaid OAuth redirect URIs for the web app (comma-separated,
     * each registered in the Plaid dashboard). A web link token gets one of these, never a URI the client sent.
     */
    val plaidWebRedirectUris: List<String> = emptyList(),
    /**
     * ALLOWED_EMAILS: comma-separated emails that may create an account (invite-only); stored lower-case. Required on
     * Cloud Run so production can't open sign-up by accident; empty locally means anyone.
     */
    val allowedEmails: Set<String> = emptySet(),
    /**
     * CLOUD_TASKS_QUEUE, INTERNAL_BASE_URL, INTERNAL_INVOKER: set together on Cloud Run (background syncs go to Cloud
     * Tasks, the hourly savings run comes from Cloud Scheduler, both through `/internal/`). Unset locally.
     */
    val cloud: com.qualityspend.cloud.CloudSettings? = null,
    /** PUSH_SENDER: see [PushSenderKind]. */
    val pushSender: PushSenderKind = PushSenderKind.Off,
    /** FCM_ACCESS_TOKEN_SOURCE: set only when [pushSender] is [PushSenderKind.Fcm]. */
    val fcmTokenSource: FcmTokenSource? = null,
) {
    companion object {
        /** The web app's dev server (`pnpm dev` in web/), allowed by CORS when APP_ENV=local and CORS_ORIGINS is unset. */
        const val LOCAL_WEB_ORIGIN = "http://localhost:3000"

        /**
         * Reads settings from environment variables, falling back to a `.env` file in the
         * working directory (the repo root when started with `./gradlew :backend:run`).
         * Real environment variables win over the file.
         */
        fun load(env: Map<String, String> = System.getenv(), dotEnv: File = File(".env")): AppConfig {
            val values = readDotEnv(dotEnv) + env
            fun opt(key: String) = values[key]?.trim()?.takeIf { it.isNotEmpty() }
            fun req(key: String) = opt(key)
                ?: throw IllegalStateException("Missing setting $key. Copy .env.example to .env and fill it in.")

            // Fail closed: there is no default environment, so a deploy that forgets APP_ENV doesn't start
            // with local-only shortcuts (dev sign-in, webhook verification off, default DB password).
            val isLocal = req("APP_ENV") == "local"
            val onCloudRun = opt("K_SERVICE") != null
            check(!(isLocal && onCloudRun)) { "APP_ENV=local on Cloud Run (K_SERVICE is set). Set APP_ENV=production." }
            val cloudKeys = listOf("CLOUD_TASKS_QUEUE", "INTERNAL_BASE_URL", "INTERNAL_INVOKER").map(::opt)
            val cloud = when {
                cloudKeys.all { it == null } -> null
                cloudKeys.all { it != null } -> com.qualityspend.cloud.CloudSettings(cloudKeys[0]!!, cloudKeys[1]!!, cloudKeys[2]!!)
                else -> throw IllegalStateException("Set CLOUD_TASKS_QUEUE, INTERNAL_BASE_URL and INTERNAL_INVOKER together")
            }
            check(!onCloudRun || cloud != null) {
                "On Cloud Run, set CLOUD_TASKS_QUEUE, INTERNAL_BASE_URL and INTERNAL_INVOKER: background syncs and the savings run need them."
            }
            val allowedEmails = opt("ALLOWED_EMAILS")?.split(",")?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()
            check(!onCloudRun || allowedEmails.isNotEmpty()) { "On Cloud Run, set ALLOWED_EMAILS: sign-up is invite-only." }
            fun local(key: String, default: String) = if (isLocal) opt(key) ?: default else req(key)
            val keyB64 = opt("TOKEN_ENCRYPTION_KEY") ?: throw IllegalStateException(
                "Missing TOKEN_ENCRYPTION_KEY. Generate one with: openssl rand -base64 32",
            )
            val key = Base64.getDecoder().decode(keyB64)
            require(key.size == 32) { "TOKEN_ENCRYPTION_KEY must be 32 bytes (base64 of 32 random bytes)" }

            val pushSender = pushSender(opt("PUSH_SENDER"), isLocal, opt("PUSH_DARK_LAUNCH")?.toBoolean() == true, onCloudRun)
            val fcmTokenSource = fcmTokenSource(pushSender, opt("FCM_ACCESS_TOKEN_SOURCE"), cloud != null, onCloudRun)
            // In Google Cloud only Cloud Scheduler runs the notification tick (releases, retries, daily runs): without
            // it, deferred and failed sends would sit forever. N2's setup.sh creates the job and sets this flag with it.
            check(cloud == null || pushSender == PushSenderKind.Off || opt("NOTIFICATIONS_TICK_SCHEDULED")?.toBoolean() == true) {
                "PUSH_SENDER=${pushSender.name.lowercase()} on Google Cloud needs the notifications-tick Scheduler job: create it " +
                    "(deploy/setup.sh) and set NOTIFICATIONS_TICK_SCHEDULED=true"
            }

            return AppConfig(
                port = opt("PORT")?.toInt() ?: 8080,
                isLocal = isLocal,
                // Browser origins allowed to call the API. Locally the web dev server (`pnpm dev`) works without setting it.
                corsOrigins = opt("CORS_ORIGINS")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
                    ?: if (isLocal) listOf(LOCAL_WEB_ORIGIN) else emptyList(),
                databaseUrl = local("DATABASE_URL", "jdbc:postgresql://localhost:5432/qualityspend"),
                databaseUser = local("DATABASE_USER", "qualityspend"),
                databasePassword = local("DATABASE_PASSWORD", "qualityspend"),
                databasePoolSize = opt("DATABASE_POOL_SIZE")?.toInt() ?: 10,
                firebaseProjectId = req("FIREBASE_PROJECT_ID"),
                // The dev sign-in shortcut can never be switched on outside local development.
                devAuthEnabled = isLocal && opt("DEV_AUTH_ENABLED")?.toBoolean() == true,
                plaidClientId = req("PLAID_CLIENT_ID"),
                plaidSecret = req("PLAID_SECRET"),
                plaidEnv = PlaidEnv.valueOf((opt("PLAID_ENV") ?: "sandbox").uppercase()),
                plaidWebhookUrl = opt("PLAID_WEBHOOK_URL"),
                // Turning webhook verification off is a local-testing switch only.
                plaidWebhookVerify = !isLocal || opt("PLAID_WEBHOOK_VERIFY")?.toBoolean() != false,
                tokenEncryptionKey = key,
                minClientVersions = buildMap {
                    for (p in com.qualityspend.ClientPlatform.entries) {
                        if (p == com.qualityspend.ClientPlatform.Other) continue
                        opt("MIN_CLIENT_VERSION_${p.name.uppercase()}")?.let { put(p.wire, it) }
                    }
                },
                plaidWebRedirectUris = redirectUris(opt("PLAID_WEB_REDIRECT_URIS"), isLocal),
                allowedEmails = allowedEmails,
                cloud = cloud,
                pushSender = pushSender,
                fcmTokenSource = fcmTokenSource,
            )
        }

        /**
         * PUSH_SENDER: `log` (the local default), `fcm` or `off`. Outside local, `log` needs PUSH_DARK_LAUNCH=true (the N2
         * dark launch) and unset means `off`. In production (Cloud Run) it must be set: `fcm`, `log` while dark-launched
         * (decides and logs, sends nothing), or an explicit `off` (the kill switch: nothing evaluated or sent). A deploy
         * that forgets the setting fails instead of silently sending nothing (delivery.md §7).
         */
        internal fun pushSender(raw: String?, isLocal: Boolean, darkLaunch: Boolean, onCloudRun: Boolean = false): PushSenderKind {
            val kind = when (raw?.lowercase()) {
                null -> if (isLocal) PushSenderKind.Log else PushSenderKind.Off
                "off" -> PushSenderKind.Off
                "log" -> {
                    check(isLocal || darkLaunch) { "PUSH_SENDER=log outside local needs PUSH_DARK_LAUNCH=true (the dark launch)" }
                    PushSenderKind.Log
                }
                "fcm" -> PushSenderKind.Fcm
                else -> throw IllegalStateException("PUSH_SENDER must be fcm, log or off")
            }
            check(!onCloudRun || raw != null) {
                "In production set PUSH_SENDER: fcm, log with PUSH_DARK_LAUNCH=true, or off (the kill switch)"
            }
            return kind
        }

        /**
         * FCM_ACCESS_TOKEN_SOURCE, for `PUSH_SENDER=fcm` only: `metadata` (the default on Google Cloud) or `gcloud` (local
         * only, opt-in). Off Google Cloud there's no metadata server, so `fcm` there must say `gcloud`.
         */
        internal fun fcmTokenSource(push: PushSenderKind, raw: String?, onGoogleCloud: Boolean, onCloudRun: Boolean): FcmTokenSource? {
            if (push != PushSenderKind.Fcm) return null
            val source = when (raw?.lowercase()) {
                null -> if (onGoogleCloud) FcmTokenSource.Metadata else throw IllegalStateException(
                    "PUSH_SENDER=fcm off Google Cloud needs FCM_ACCESS_TOKEN_SOURCE=gcloud (your gcloud login; real pushes)",
                )
                "metadata" -> FcmTokenSource.Metadata
                "gcloud" -> FcmTokenSource.Gcloud
                else -> throw IllegalStateException("FCM_ACCESS_TOKEN_SOURCE must be metadata or gcloud")
            }
            check(!(onCloudRun && source == FcmTokenSource.Gcloud)) { "FCM_ACCESS_TOKEN_SOURCE=gcloud is for local development only" }
            return source
        }

        /**
         * Parses the comma-separated allow-list. Each entry must be an absolute https URL with no query or fragment
         * (http only for localhost, and only when local), so a typo fails at start-up instead of at Plaid.
         */
        internal fun redirectUris(raw: String?, isLocal: Boolean): List<String> =
            raw?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty().onEach { u ->
                val uri = runCatching { java.net.URI(u) }.getOrNull()
                val host = uri?.host
                val localHttp = isLocal && uri?.scheme == "http" && (host == "localhost" || host == "127.0.0.1")
                require(uri != null && host != null && (uri.scheme == "https" || localHttp) && uri.rawQuery == null && uri.rawFragment == null) {
                    "PLAID_WEB_REDIRECT_URIS: \"$u\" must be an https URL without a query (http only for localhost with APP_ENV=local)"
                }
            }.distinct()

        internal fun readDotEnv(file: File): Map<String, String> {
            if (!file.isFile) return emptyMap()
            return file.readLines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains('=') }
                .associate { line ->
                    val (k, v) = line.split('=', limit = 2)
                    k.trim() to v.trim().removeSurrounding("\"")
                }
        }
    }
}
