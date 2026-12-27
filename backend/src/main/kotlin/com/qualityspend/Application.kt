package com.qualityspend

import com.qualityspend.service.BillsService
import com.qualityspend.auth.installAuth
import com.qualityspend.config.AppConfig
import com.qualityspend.crypto.AesGcmTokenCipher
import com.qualityspend.crypto.TokenCipher
import com.qualityspend.db.Db
import com.qualityspend.plaid.HttpPlaidApi
import com.qualityspend.plaid.PlaidApi
import com.qualityspend.plaid.WebhookVerifier
import com.qualityspend.routes.apiRoutes
import com.qualityspend.routes.webhookRoutes
import com.qualityspend.routes.institutionRoutes
import com.qualityspend.service.BudgetService
import com.qualityspend.service.Categorizer
import com.qualityspend.service.CategoryService
import com.qualityspend.service.DevService
import com.qualityspend.service.InProcessSyncScheduler
import com.qualityspend.service.AccountDeletionService
import com.qualityspend.service.ConnectionService
import com.qualityspend.service.LabelService
import com.qualityspend.service.OverviewService
import com.qualityspend.service.RuleService
import com.qualityspend.service.RetirementService
import com.qualityspend.service.SavingsJob
import com.qualityspend.service.SavingsService
import com.qualityspend.service.SavingsTicker
import com.qualityspend.service.SyncScheduler
import com.qualityspend.routes.internalRoutes
import com.qualityspend.service.SyncService
import com.qualityspend.service.TransactionService
import com.qualityspend.service.UpcomingService
import com.qualityspend.service.UserService
import com.qualityspend.service.rekeyRecurringDismissalsOnStart
import com.qualityspend.shared.api.ErrorResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopping
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import org.slf4j.event.Level

/** Everything the HTTP layer needs. Tests build one with a fake Plaid client. */
class Services(
    val db: Db,
    val plaid: PlaidApi,
    cipher: TokenCipher,
    plaidWebhookUrl: String?,
    val verifyWebhooks: Boolean,
    val firebaseProjectId: String,
    val devAuthEnabled: Boolean,
    val corsOrigins: List<String>,
    /** Oldest app version each platform may call with ("android" → "1.4.0"); a platform not in it isn't checked. */
    val minClientVersions: Map<String, String> = emptyMap(),
    /** PLAID_WEB_REDIRECT_URIS: the web OAuth redirect URIs this environment may hand to Plaid. */
    plaidWebRedirectUris: List<String> = emptyList(),
    schedulerFactory: (SyncService) -> SyncScheduler = ::InProcessSyncScheduler,
    /** "Today" for savings goals; tests pin it. */
    val clock: java.time.Clock = java.time.Clock.systemUTC(),
    savingsJobFactory: (Db, java.time.Clock) -> SavingsJob = ::SavingsJob,
    /** The hourly savings run in-process; off in tests (they run the job directly) and in Google Cloud (Cloud Scheduler). */
    val runSavingsTicker: Boolean = false,
    /** Google Cloud only: who may call `/internal/` (Cloud Tasks, Cloud Scheduler). Null: those routes don't exist. */
    val internalAuth: com.qualityspend.cloud.InternalAuth? = null,
    /** ALLOWED_EMAILS: who may create an account (see [UserService]); empty means anyone. */
    allowedEmails: Set<String> = emptySet(),
    /** How long a link or sync waits on Plaid for a bank's logo before giving up (tests shorten it). */
    logoFetchTimeout: kotlin.time.Duration = kotlin.time.Duration.parse("3s"),
    /** More listeners on push notifications' triggers, besides the pipeline (tests record them). */
    extraNotificationHooks: com.qualityspend.service.NotificationHooks = com.qualityspend.service.NotificationHooks.None,
    /** Where notifications go (PUSH_SENDER); null: push is off, so nothing is evaluated or sent. */
    pushSender: com.qualityspend.service.notify.PushSender? = null,
    /** Push delivery's timeouts and backoff (tests shorten them). */
    pushTimings: com.qualityspend.service.notify.PushTimings = com.qualityspend.service.notify.PushTimings(),
    /** The notification tick every minute in-process; off in tests (they run it directly) and in Google Cloud (Cloud Scheduler). */
    val runNotificationTicker: Boolean = false,
    /** Firebase sign-in records, removed on Delete account; null (locally) leaves them. */
    authUsers: com.qualityspend.cloud.AuthUsers? = null,
) {
    val budgets = BudgetService(db, clock)
    val upcoming = UpcomingService(db, clock)
    /** Push notifications' evaluator, sender and tick (design/push-notifications); null when push is off. */
    val push: com.qualityspend.service.notify.NotificationPipeline? =
        pushSender?.let { com.qualityspend.service.notify.NotificationPipeline(db, clock, budgets, upcoming, it, pushTimings) }
    /** Every data change's notification triggers, called after commit. */
    val notificationHooks: com.qualityspend.service.NotificationHooks =
        listOfNotNull(push, extraNotificationHooks.takeIf { it !== com.qualityspend.service.NotificationHooks.None }).let {
            when (it.size) {
                0 -> com.qualityspend.service.NotificationHooks.None
                1 -> it.single()
                else -> com.qualityspend.service.NotificationHooks.All(it)
            }
        }
    val institutions = com.qualityspend.service.InstitutionService(db, plaid, clock, logoFetchTimeout)
    val categorizer = Categorizer()
    val users = UserService(db, allowedEmails, clock)
    val family = com.qualityspend.service.FamilyService(db, clock, notificationHooks)
    val categories = CategoryService(db)
    val labels = LabelService(db)
    val rules = RuleService(db, categorizer, notificationHooks)
    val transactions = TransactionService(db, categorizer, notificationHooks)
    val bills = BillsService(db, clock)
    val savingsJob = savingsJobFactory(db, clock)
    val savings = SavingsService(db, savingsJob, clock)
    val retirement = RetirementService(db, clock)
    val sync = SyncService(db, plaid, cipher, categorizer, savingsJob, institutions = institutions, notifications = notificationHooks)
    val savingsTicker = SavingsTicker(savingsJob)
    val scheduler = schedulerFactory(sync)
    val connections = ConnectionService(db, plaid, cipher, scheduler, sync, plaidWebhookUrl, clock, plaidWebRedirectUris, institutions, notificationHooks)
    val overview = OverviewService(db, budgets, transactions, connections, savings)
    val dev = DevService(db, sync)
    val accountDeletion = AccountDeletionService(db, plaid, cipher, authUsers)
    val notifications = com.qualityspend.service.NotificationService(db, clock, upcoming, notificationHooks)
    val webhookVerifier = WebhookVerifier(plaid)
    /** POST /v1/goals/preview and /v1/retirement/preview, together: about 10 a second per user. */
    val previewLimiter = com.qualityspend.routes.RateLimiter(PREVIEWS_PER_SECOND, clock)
    /** POST /v1/family/join: a few tries a second per person, so a code can't be guessed by brute force. */
    val joinLimiter = com.qualityspend.routes.RateLimiter(JOINS_PER_SECOND, clock)
    /** POST and DELETE /v1/devices/push-token: an app registers on start and on token refresh, so a few a second is plenty. */
    val pushTokenLimiter = com.qualityspend.routes.RateLimiter(PUSH_TOKENS_PER_SECOND, clock)

    companion object {
        const val PREVIEWS_PER_SECOND = 10
        const val JOINS_PER_SECOND = 3
        const val PUSH_TOKENS_PER_SECOND = 3
    }
}

val apiJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = true
    encodeDefaults = true
}

fun main() {
    val config = AppConfig.load()
    val db = Db.connect(config.databaseUrl, config.databaseUser, config.databasePassword, config.databasePoolSize)
    Db.migrate(db.dataSource)
    // Upcoming's hidden merchants follow RecurringDetector.merchantKey: re-key them after its normalization changes.
    db.txBlocking { rekeyRecurringDismissalsOnStart(this) }
    val cloud = config.cloud
    // Google Cloud: background syncs become Cloud Tasks, authorized with this service's own service account.
    // Google Cloud: Delete account also removes the person's Firebase sign-in record.
    val googleApis = cloud?.let { io.ktor.client.HttpClient(io.ktor.client.engine.cio.CIO) }
    val tokens = googleApis?.let { com.qualityspend.cloud.MetadataAccessTokens(it) }
    val schedulerFactory: (SyncService) -> SyncScheduler = if (cloud != null && googleApis != null && tokens != null) {
        val cloudTasks: (SyncService) -> SyncScheduler = { com.qualityspend.cloud.CloudTasksSyncScheduler(googleApis, cloud, tokens::get) }
        cloudTasks
    } else {
        ::InProcessSyncScheduler
    }
    val authUsers = if (googleApis != null && tokens != null) {
        com.qualityspend.cloud.FirebaseAuthUsers(googleApis, config.firebaseProjectId, tokens::get)
    } else {
        null
    }

    val services = Services(
        db = db,
        plaid = HttpPlaidApi(config.plaidEnv.baseUrl, config.plaidClientId, config.plaidSecret),
        cipher = AesGcmTokenCipher(config.tokenEncryptionKey),
        plaidWebhookUrl = config.plaidWebhookUrl,
        verifyWebhooks = config.plaidWebhookVerify,
        firebaseProjectId = config.firebaseProjectId,
        devAuthEnabled = config.devAuthEnabled,
        corsOrigins = config.corsOrigins,
        minClientVersions = config.minClientVersions,
        plaidWebRedirectUris = config.plaidWebRedirectUris,
        schedulerFactory = schedulerFactory,
        runSavingsTicker = cloud == null,
        internalAuth = cloud?.let { com.qualityspend.cloud.InternalAuth(audience = it.baseUrl, invoker = it.invoker) },
        allowedEmails = config.allowedEmails,
        pushSender = when (config.pushSender) {
            com.qualityspend.config.PushSenderKind.Fcm -> fcmPushSender(config, googleApis, tokens)
            com.qualityspend.config.PushSenderKind.Log -> com.qualityspend.service.notify.LogPushSender()
            com.qualityspend.config.PushSenderKind.Off -> null
        },
        runNotificationTicker = cloud == null,
        authUsers = authUsers,
    )
    val log = LoggerFactory.getLogger("QualitySpend")
    log.info(
        "Starting on port {} (Plaid {}, dev sign-in {}, background work {}, push {})",
        config.port, config.plaidEnv, if (config.devAuthEnabled) "ON" else "off", if (cloud != null) "Cloud Tasks" else "in-process",
        config.pushSender.name.lowercase(),
    )
    embeddedServer(Netty, port = config.port) { module(services) }.start(wait = true)
}

/**
 * `PUSH_SENDER=fcm` (delivery.md §2.2): on Google Cloud, as the service account (the shared metadata tokens); locally,
 * opt-in, as the developer's `gcloud` login, billed to our project.
 */
private fun fcmPushSender(
    config: com.qualityspend.config.AppConfig,
    googleApis: io.ktor.client.HttpClient?,
    tokens: com.qualityspend.cloud.MetadataAccessTokens?,
): com.qualityspend.service.notify.PushSender {
    val http = googleApis ?: io.ktor.client.HttpClient(io.ktor.client.engine.cio.CIO)
    return when (config.fcmTokenSource) {
        com.qualityspend.config.FcmTokenSource.Gcloud -> {
            val gcloud = com.qualityspend.cloud.GcloudAccessTokens()
            com.qualityspend.cloud.FcmPushSender(http, config.firebaseProjectId, gcloud::get, quotaProject = config.firebaseProjectId)
        }
        else -> {
            val metadata = tokens ?: com.qualityspend.cloud.MetadataAccessTokens(http)
            com.qualityspend.cloud.FcmPushSender(http, config.firebaseProjectId, metadata::get)
        }
    }
}

fun Application.module(services: Services) {
    val log = LoggerFactory.getLogger("QualitySpend")

    install(ContentNegotiation) { json(apiJson) }
    install(CallLogging) {
        level = Level.INFO
        disableDefaultColors() // terminal color codes show up as "[31m" in Cloud Logging
        // Never log webhook bodies or auth headers; paths only.
        filter { it.request.path() != "/health" }
        // Ties each request's log lines together in Cloud Logging (CloudLoggingLayout); absent locally.
        mdc(com.qualityspend.logging.CloudLoggingLayout.TRACE_MDC) {
            com.qualityspend.logging.CloudLoggingLayout.traceId(it.request.headers["X-Cloud-Trace-Context"])
        }
    }
    if (services.corsOrigins.isNotEmpty()) {
        install(CORS) {
            services.corsOrigins.forEach { origin ->
                val uri = java.net.URI(origin)
                allowHost(uri.authority, schemes = listOf(uri.scheme))
            }
            listOf(HttpMethod.Get, HttpMethod.Post, HttpMethod.Put, HttpMethod.Patch, HttpMethod.Delete).forEach(::allowMethod)
            allowHeader(HttpHeaders.Authorization)
            allowHeader(HttpHeaders.ContentType)
            allowHeader("X-Device-Id")
            allowHeader("X-Device-Name")
            allowHeader("X-Device-Platform")
            allowHeader("X-Time-Zone")
            allowHeader(CLIENT_VERSION_HEADER)
            allowHeader(CLIENT_PLATFORM_HEADER)
        }
    }
    install(StatusPages) {
        exception<ApiException> { call, e -> call.respond(e.status, ErrorResponse(e.code, e.message, e.field)) }
        exception<BadRequestException> { call, e ->
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("bad_request", e.cause?.message ?: e.message ?: "Bad request"))
        }
        exception<com.qualityspend.plaid.PlaidException> { call, e ->
            log.warn("Plaid error on {}: {}", call.request.path(), e.message)
            call.respond(HttpStatusCode.BadGateway, ErrorResponse("plaid_error", e.errorCode ?: "Plaid request failed"))
        }
        exception<Throwable> { call, e ->
            log.error("Unhandled error on {}", call.request.path(), e)
            call.respond(HttpStatusCode.InternalServerError, ErrorResponse("internal", "Something went wrong"))
        }
    }
    installMinClientVersion(services.minClientVersions)
    installAuth(services.firebaseProjectId, services.devAuthEnabled, services.internalAuth)
    // Monthly savings contributions, hourly; launched in the Application's scope, so it stops with the server.
    if (services.runSavingsTicker) services.savingsTicker.start(this)
    // Push notifications' tick, every minute (deferred releases, retries, the daily Upcoming and digest runs).
    if (services.runNotificationTicker) services.push?.let { com.qualityspend.service.notify.NotificationTicker(it.tick).start(this) }
    // Background syncs live in their own scope; cancel it when the server stops.
    monitor.subscribe(ApplicationStopping) { services.scheduler.close() }

    routing {
        get("/health") {
            services.db.tx { one("SELECT 1 AS ok") { it.getInt("ok") } }
            call.respond(mapOf("status" to "ok"))
        }
        webhookRoutes(services)
        institutionRoutes(services)
        if (services.internalAuth != null) internalRoutes(services)
        apiRoutes(services)
    }
}
