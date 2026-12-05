package com.qualityspend.cloud

import com.qualityspend.service.SyncScheduler
import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * Where background work goes in Google Cloud (deploy/PLAN.md). Set together, from CLOUD_TASKS_QUEUE, INTERNAL_BASE_URL
 * and INTERNAL_INVOKER; unset locally, where syncs and the savings run stay in-process.
 *
 * [queue]: "projects/<project>/locations/<region>/queues/<name>". [baseUrl]: this service's own Cloud Run URL, which
 * Cloud Tasks calls and which is the OIDC audience. [invoker]: the service account Cloud Tasks and Cloud Scheduler sign
 * their calls as; `/internal/` accepts no one else.
 */
data class CloudSettings(val queue: String, val baseUrl: String, val invoker: String) {
    init {
        require(Regex("projects/[^/]+/locations/[^/]+/queues/[^/]+").matches(queue)) {
            "CLOUD_TASKS_QUEUE must look like projects/<project>/locations/<region>/queues/<name>"
        }
        require(baseUrl.startsWith("https://") && !baseUrl.endsWith("/")) { "INTERNAL_BASE_URL must be https:// with no trailing slash" }
        require(invoker.endsWith(".gserviceaccount.com")) { "INTERNAL_INVOKER must be a service account email" }
    }
}

/**
 * Background syncs in Cloud Run: each one is a Cloud Task that calls `POST /internal/sync/{itemId}` with an OIDC token,
 * so it runs as its own request (Cloud Run throttles CPU after a response, which would stall an in-process coroutine)
 * and Cloud Tasks retries a failed one with backoff.
 *
 * [schedule] returns once Cloud Tasks has the task, before the caller responds. A failure to enqueue is logged, not
 * thrown: the link or webhook that asked for the sync has already succeeded, and the next webhook or "Sync now" catches up.
 */
class CloudTasksSyncScheduler(
    private val http: HttpClient,
    private val settings: CloudSettings,
    private val accessToken: suspend () -> String,
) : SyncScheduler {
    private val log = LoggerFactory.getLogger(CloudTasksSyncScheduler::class.java)

    override suspend fun schedule(itemId: UUID) {
        val task = buildJsonObject {
            putJsonObject("task") {
                putJsonObject("httpRequest") {
                    put("url", "${settings.baseUrl}/internal/sync/$itemId")
                    put("httpMethod", "POST")
                    putJsonObject("oidcToken") {
                        put("serviceAccountEmail", settings.invoker)
                        put("audience", settings.baseUrl)
                    }
                }
            }
        }
        runCatching {
            val response = http.post("$TASKS_API/${settings.queue}/tasks") {
                bearerAuth(accessToken())
                contentType(ContentType.Application.Json)
                setBody(task.toString())
            }
            check(response.status.isSuccess()) { "Cloud Tasks answered ${response.status.value}: ${response.bodyAsText().take(300)}" }
        }.onFailure { log.error("Couldn't queue a sync of item {}: {}", itemId, it.message) }
    }

    companion object {
        const val TASKS_API = "https://cloudtasks.googleapis.com/v2"
    }
}

/**
 * OAuth access tokens for this service's own service account, from the Cloud Run metadata server. Cached until a minute
 * before they expire (they last about an hour).
 */
class MetadataAccessTokens(private val http: HttpClient, private val clock: Clock = Clock.systemUTC()) {
    private val mutex = Mutex()
    private var cached: Pair<String, Instant>? = null

    suspend fun get(): String = mutex.withLock {
        cached?.takeIf { clock.instant().isBefore(it.second.minusSeconds(60)) }?.let { return it.first }
        val response = http.get(TOKEN_URL) { header("Metadata-Flavor", "Google") }
        check(response.status.isSuccess()) { "Metadata server answered ${response.status.value}" }
        val token = json.decodeFromString<TokenResponse>(response.bodyAsText())
        cached = token.accessToken to clock.instant().plusSeconds(token.expiresIn)
        token.accessToken
    }

    @Serializable
    private data class TokenResponse(@SerialName("access_token") val accessToken: String, @SerialName("expires_in") val expiresIn: Long)

    private companion object {
        const val TOKEN_URL = "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token"
        val json = Json { ignoreUnknownKeys = true }
    }
}
