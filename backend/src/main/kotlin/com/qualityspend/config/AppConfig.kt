package com.qualityspend.config

import java.io.File
import java.util.Base64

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
    val firebaseProjectId: String,
    val devAuthEnabled: Boolean,
    val plaidClientId: String,
    val plaidSecret: String,
    val plaidEnv: PlaidEnv,
    val plaidWebhookUrl: String?,
    val plaidWebhookVerify: Boolean,
    val tokenEncryptionKey: ByteArray,
    /** MIN_CLIENT_VERSION_ANDROID: older Android apps get 426 upgrade_required. Unset = no check. */
    val minClientVersions: Map<String, String> = emptyMap(),
) {
    companion object {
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
            fun local(key: String, default: String) = if (isLocal) opt(key) ?: default else req(key)
            val keyB64 = opt("TOKEN_ENCRYPTION_KEY") ?: throw IllegalStateException(
                "Missing TOKEN_ENCRYPTION_KEY. Generate one with: openssl rand -base64 32",
            )
            val key = Base64.getDecoder().decode(keyB64)
            require(key.size == 32) { "TOKEN_ENCRYPTION_KEY must be 32 bytes (base64 of 32 random bytes)" }

            return AppConfig(
                port = opt("PORT")?.toInt() ?: 8080,
                isLocal = isLocal,
                corsOrigins = opt("CORS_ORIGINS")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
                databaseUrl = local("DATABASE_URL", "jdbc:postgresql://localhost:5432/qualityspend"),
                databaseUser = local("DATABASE_USER", "qualityspend"),
                databasePassword = local("DATABASE_PASSWORD", "qualityspend"),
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
                minClientVersions = buildMap { opt("MIN_CLIENT_VERSION_ANDROID")?.let { put("android", it) } },
            )
        }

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
