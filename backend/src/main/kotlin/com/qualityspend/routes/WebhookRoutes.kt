package com.qualityspend.routes

import com.qualityspend.Services
import com.qualityspend.plaid.HttpPlaidApi
import com.qualityspend.plaid.PlaidWebhook
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receiveChannel
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import org.slf4j.LoggerFactory

/** Plaid calls this when there are new transactions or a connection needs attention. */
fun Route.webhookRoutes(s: Services) {
    val log = LoggerFactory.getLogger("PlaidWebhook")

    post("/webhooks/plaid") {
        // Unauthenticated endpoint: read at most MAX_WEBHOOK_BYTES before verifying anything.
        if ((call.request.headers["Content-Length"]?.toLongOrNull() ?: 0) > MAX_WEBHOOK_BYTES) {
            call.respond(HttpStatusCode.PayloadTooLarge)
            return@post
        }
        val body = call.receiveChannel().readRemaining(MAX_WEBHOOK_BYTES + 1L).readByteArray()
        if (body.size > MAX_WEBHOOK_BYTES) {
            call.respond(HttpStatusCode.PayloadTooLarge)
            return@post
        }
        if (s.verifyWebhooks && !s.webhookVerifier.verify(call.request.headers["Plaid-Verification"], body)) {
            log.warn("Rejected a webhook that failed signature verification")
            call.respond(HttpStatusCode.Unauthorized)
            return@post
        }
        val webhook = runCatching { HttpPlaidApi.json.decodeFromString<PlaidWebhook>(body.decodeToString()) }.getOrNull()
        if (webhook == null) {
            call.respond(HttpStatusCode.BadRequest)
            return@post
        }
        // Answer quickly; the actual sync runs in the background.
        s.connections.handleWebhook(webhook)
        call.respond(HttpStatusCode.OK)
    }
}

/** Plaid webhooks are a few hundred bytes; anything far bigger isn't from Plaid. */
private const val MAX_WEBHOOK_BYTES = 64 * 1024
