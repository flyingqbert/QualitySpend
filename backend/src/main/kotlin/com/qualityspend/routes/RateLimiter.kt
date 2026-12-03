package com.qualityspend.routes

import java.time.Clock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * A per-user token bucket: up to [perSecond] calls at once, refilled at [perSecond] a second. The preview endpoints
 * use it (the web sends one while a slider moves, debounced), so a runaway client gets 429s instead of tying up the
 * database. In memory, per server instance.
 */
class RateLimiter(private val perSecond: Int, private val clock: Clock) {
    private class Bucket(var tokens: Double, var atMillis: Long)

    private val buckets = ConcurrentHashMap<UUID, Bucket>()

    /** Takes one call for [userId]; false when the bucket is empty (answer 429). */
    fun tryAcquire(userId: UUID): Boolean {
        val now = clock.millis()
        val bucket = buckets.computeIfAbsent(userId) { Bucket(perSecond.toDouble(), now) }
        synchronized(bucket) {
            val elapsed = (now - bucket.atMillis).coerceAtLeast(0)
            bucket.tokens = minOf(perSecond.toDouble(), bucket.tokens + elapsed * perSecond / 1000.0)
            bucket.atMillis = now
            if (bucket.tokens < 1.0) return false
            bucket.tokens -= 1.0
            return true
        }
    }
}
