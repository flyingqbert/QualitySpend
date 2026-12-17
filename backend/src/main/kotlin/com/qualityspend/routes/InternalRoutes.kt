package com.qualityspend.routes

import com.qualityspend.Services
import com.qualityspend.cloud.AUTH_INTERNAL
import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import org.slf4j.LoggerFactory
import java.util.UUID

/**
 * Background work in Google Cloud, called only by Cloud Tasks and Cloud Scheduler (see [com.qualityspend.cloud.InternalAuth]).
 * Registered only when the cloud settings are present; locally these paths are 404 and the same work runs in-process.
 *
 * A 2xx tells Cloud Tasks the work is done; anything else makes it retry with backoff, so a bank that's gone answers 204.
 */
fun Route.internalRoutes(s: Services) {
    val log = LoggerFactory.getLogger("Internal")
    authenticate(AUTH_INTERNAL) {
        post("/internal/sync/{itemId}") {
            val itemId = call.parameters["itemId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            if (itemId == null) {
                call.respond(HttpStatusCode.BadRequest)
                return@post
            }
            if (!s.sync.exists(itemId)) {
                log.info("Skipping sync of item {}: it's gone", itemId)
                call.respond(HttpStatusCode.NoContent)
                return@post
            }
            s.sync.sync(itemId)
            call.respond(HttpStatusCode.NoContent)
        }
        post("/internal/plaid/webhooks") {
            val updated = s.connections.pointWebhooksHere()
            log.info("Plaid webhooks pointed here: {} items", updated)
            call.respond(HttpStatusCode.NoContent)
        }
        // Cloud Scheduler, every 5 minutes: releases, retries and the daily notification runs. 204 even when sends failed
        // (that's the rows' business); a crash of the pass itself is a 500.
        post("/internal/notifications/tick") {
            s.push?.tick?.run()
            call.respond(HttpStatusCode.NoContent)
        }
        // Cloud Scheduler, daily at 06:00 Central: banks holding a linked retirement account that haven't synced in 20
        // hours get the same sync task a webhook queues (one task each, so one failing doesn't stop the rest).
        // An item may already have a webhook's task queued; a second one is harmless: SyncService.sync serializes per
        // item (an in-process Mutex plus a Postgres advisory lock) and re-reads the stored cursor under the lock, so the
        // later run fetches from where the first left off (usually an empty page) and nothing is applied twice.
        post("/internal/retirement/refresh") {
            val items = s.retirement.itemsToRefresh()
            var enqueued = 0
            for (itemId in items) {
                runCatching { s.scheduler.schedule(itemId) }
                    .onSuccess { enqueued++ }
                    .onFailure { log.warn("Couldn't queue the retirement refresh of item {}: {}", itemId, it.message) }
            }
            log.info("Retirement refresh: selected={} enqueued={}", items.size, enqueued)
            call.respond(HttpStatusCode.NoContent)
        }
        post("/internal/savings/run") {
            val goals = s.savingsJob.runAll()
            log.info("Savings run: {} goals", goals)
            call.respond(HttpStatusCode.NoContent)
        }
    }
}
