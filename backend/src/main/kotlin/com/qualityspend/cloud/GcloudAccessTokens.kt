package com.qualityspend.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Local opt-in real pushes (`PUSH_SENDER=fcm` with `FCM_ACCESS_TOKEN_SOURCE=gcloud`, delivery.md §7, §11 decision 3):
 * an access token from the developer's own `gcloud` login, so no service-account key file exists anywhere. Tokens
 * last an hour; one is reused for [ttl] (50 minutes).
 */
class GcloudAccessTokens(
    private val clock: Clock = Clock.systemUTC(),
    private val ttl: Duration = Duration.ofMinutes(50),
    private val fetch: suspend () -> String = ::printAccessToken,
) {
    private val mutex = Mutex()
    private var cached: Pair<String, Instant>? = null

    suspend fun get(): String = mutex.withLock {
        cached?.takeIf { clock.instant().isBefore(it.second) }?.let { return it.first }
        val token = fetch().trim()
        check(token.isNotEmpty()) { "gcloud auth print-access-token printed nothing" }
        cached = token to clock.instant().plus(ttl)
        token
    }

    companion object {
        /** Runs `gcloud auth print-access-token` (the active account); throws when gcloud fails or takes over 20 s. */
        suspend fun printAccessToken(): String = withContext(Dispatchers.IO) {
            val process = ProcessBuilder("gcloud", "auth", "print-access-token").redirectErrorStream(false).start()
            val out = process.inputStream.bufferedReader().readText()
            val err = process.errorStream.bufferedReader().readText()
            check(process.waitFor(20, TimeUnit.SECONDS)) { process.destroyForcibly(); "gcloud auth print-access-token timed out" }
            check(process.exitValue() == 0) { "gcloud auth print-access-token failed: ${err.take(200)}" }
            out.trim()
        }
    }
}
