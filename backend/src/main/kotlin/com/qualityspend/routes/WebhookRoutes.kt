package com.qualityspend.routes

import com.qualityspend.Services
import com.qualityspend.plaid.HttpPlaidApi
import com.qualityspend.plaid.PlaidWebhook
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import org.slf4j.LoggerFactory

/** Plaid calls this when there are new transactions or a connection needs attention. */
fun Route.webhookRoutes(s: Services) {
    val log = LoggerFactory.getLogger("PlaidWebhook")

    post("/webhooks/plaid") {
        val body = call.receive<ByteArray>()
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
