package com.qualityspend.support

import com.qualityspend.Services
import com.qualityspend.apiJson
import com.qualityspend.crypto.AesGcmTokenCipher
import com.qualityspend.db.Db
import com.qualityspend.module
import com.qualityspend.plaid.AccountsResponse
import com.qualityspend.plaid.InstitutionResponse
import com.qualityspend.plaid.ItemGetResponse
import com.qualityspend.plaid.ItemProductStatus
import com.qualityspend.plaid.ItemStatusInfo
import com.qualityspend.plaid.JwkKey
import com.qualityspend.plaid.LinkTokenCreate
import com.qualityspend.plaid.LinkTokenCreated
import com.qualityspend.plaid.PersonalFinanceCategory
import com.qualityspend.plaid.PlaidAccount
import com.qualityspend.plaid.PlaidApi
import com.qualityspend.plaid.PlaidException
import com.qualityspend.plaid.PlaidItemInfo
import com.qualityspend.plaid.PlaidTransaction
import com.qualityspend.plaid.PublicTokenExchanged
import com.qualityspend.plaid.RemovedTransaction
import com.qualityspend.plaid.TransactionsSyncResponse
import com.qualityspend.service.SavingsJob
import com.qualityspend.service.SyncScheduler
import io.ktor.client.HttpClient
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.util.UUID

/** One shared test database, wiped and re-migrated before each test. */
object TestDb {
    val db: Db by lazy {
        Db.connect(
            System.getenv("TEST_DATABASE_URL") ?: "jdbc:postgresql://localhost:5432/qualityspend_test",
            System.getenv("TEST_DATABASE_USER") ?: "qualityspend",
            System.getenv("TEST_DATABASE_PASSWORD") ?: "qualityspend",
            maxPool = 4,
        )
    }

    fun reset() = Db.migrate(db.dataSource, clean = true)
}

/** Plays Plaid's part. Tests queue up /transactions/sync pages and inspect what was asked for. */
class FakePlaid : PlaidApi {
    val linkRequests = mutableListOf<LinkTokenCreate>()
    val syncPages = ArrayDeque<TransactionsSyncResponse>()
    var syncError: PlaidException? = null
    val removedTokens = mutableListOf<String>()
    var accounts = listOf(PlaidAccount("acc-bcu", "BCU Visa Signature", null, "4417", "credit", "credit card"))
    var webhookKey: JwkKey? = null
    private var counter = 0

    override suspend fun createLinkToken(req: LinkTokenCreate): LinkTokenCreated {
        linkRequests += req
        return LinkTokenCreated("link-sandbox-${++counter}", "2026-11-29T12:00:00Z")
    }

    override suspend fun exchangePublicToken(publicToken: String) =
        PublicTokenExchanged(accessToken = "access-sandbox-$publicToken", itemId = "item-$publicToken")

    /** The institution every linked item reports ("ins_bcu" isn't Plaid-shaped, so no logo is ever fetched for it). */
    var institutionId: String? = "ins_bcu"

    /** Accounts per public token ("pub1"), for tests with several banks; others get [accounts]. */
    val accountsByToken = mutableMapOf<String, List<PlaidAccount>>()

    override suspend fun getAccounts(accessToken: String) =
        AccountsResponse(
            accountsByToken[accessToken.removePrefix("access-sandbox-")] ?: accounts,
            PlaidItemInfo(accessToken.removePrefix("access-sandbox-"), institutionId),
        )

    /** Every /institutions/get_by_id call, by institution id. */
    val institutionCalls = mutableListOf<String>()
    /** Answers /institutions/get_by_id; by default Plaid doesn't know the institution. */
    var institution: suspend (String) -> InstitutionResponse = { throw PlaidException(400, "INVALID_INPUT", "INSTITUTION_NOT_FOUND", "unknown") }

    override suspend fun getInstitution(institutionId: String): InstitutionResponse {
        synchronized(institutionCalls) { institutionCalls += institutionId }
        return institution(institutionId)
    }

    /** The cursor each sync call sent (null = from the beginning). */
    val syncCursors = mutableListOf<String?>()

    override suspend fun syncTransactions(accessToken: String, cursor: String?, count: Int): TransactionsSyncResponse {
        syncCursors += cursor
        syncError?.let { throw it }
        return syncPages.removeFirstOrNull() ?: TransactionsSyncResponse(emptyList(), emptyList(), emptyList(), cursor ?: "c0", false)
    }

    override suspend fun removeItem(accessToken: String) {
        removedTokens += accessToken
    }

    val webhookUpdates = mutableListOf<Pair<String, String>>()
    var failWebhookUpdateFor: String? = null
    override suspend fun updateItemWebhook(accessToken: String, webhook: String) {
        if (accessToken == failWebhookUpdateFor) throw PlaidException(400, "INVALID_INPUT", "ITEM_NOT_FOUND", "gone")
        webhookUpdates += accessToken to webhook
    }

    /** /item/get's last_successful_update (null = Plaid doesn't say); [itemGetError] makes the call fail. */
    var bankCheckedAt: String? = null
    var itemGetError: Exception? = null
    override suspend fun getItem(accessToken: String): ItemGetResponse {
        itemGetError?.let { throw it }
        return ItemGetResponse(ItemStatusInfo(ItemProductStatus(bankCheckedAt)))
    }

    /** /transactions/refresh calls. Refused like the Trial plan (INVALID_PRODUCT) unless [refreshError] is set to null. */
    val refreshCalls = mutableListOf<String>()
    var refreshError: PlaidException? = PlaidException(400, "INVALID_PRODUCT", "INVALID_PRODUCT", "not enabled")
    override suspend fun refreshTransactions(accessToken: String) {
        refreshCalls += accessToken
        refreshError?.let { throw it }
    }

    var webhookKeyFetches = 0

    override suspend fun getWebhookVerificationKey(keyId: String): JwkKey {
        webhookKeyFetches++
        return webhookKey ?: error("no key")
    }

    fun page(
        added: List<PlaidTransaction> = emptyList(),
        modified: List<PlaidTransaction> = emptyList(),
        removed: List<String> = emptyList(),
        cursor: String = "c${++counter}",
        hasMore: Boolean = false,
        status: String? = null,
    ) {
        syncPages += TransactionsSyncResponse(added, modified, removed.map(::RemovedTransaction), cursor, hasMore, status)
    }
}

fun txn(
    id: String,
    merchant: String,
    amount: Double,
    date: String = "2026-11-20",
    primary: String? = "GENERAL_MERCHANDISE",
    detailed: String? = "${primary}_OTHER",
    pending: Boolean = false,
    pendingId: String? = null,
    account: String = "acc-bcu",
    authorized: String? = null,
) = PlaidTransaction(
    transactionId = id,
    accountId = account,
    amount = amount,
    date = date,
    authorizedDate = authorized,
    name = merchant.uppercase(),
    merchantName = merchant,
    pending = pending,
    pendingTransactionId = pendingId,
    personalFinanceCategory = primary?.let { PersonalFinanceCategory(it, detailed ?: it) },
)

/** Records scheduled syncs instead of running them, so tests control timing with "Sync now". */
class RecordingScheduler : SyncScheduler {
    val scheduled = mutableListOf<UUID>()

    /** Items whose enqueue throws (a Cloud Tasks outage for that one call). */
    val failFor = mutableSetOf<UUID>()
    override suspend fun schedule(itemId: UUID) {
        if (itemId in failFor) error("queue unavailable")
        scheduled += itemId
    }
}

val testKey = ByteArray(32) { it.toByte() }

/** A clock tests move by hand ("today" for savings goals). */
class TestClock(var now: java.time.Instant = java.time.Instant.parse("2026-11-28T18:00:00Z")) : java.time.Clock() {
    override fun getZone(): java.time.ZoneId = java.time.ZoneOffset.UTC
    override fun withZone(zone: java.time.ZoneId?): java.time.Clock = this
    override fun instant(): java.time.Instant = now
    fun set(iso: String) { now = java.time.Instant.parse(iso) }
}

fun testServices(
    plaid: FakePlaid,
    verifyWebhooks: Boolean = false,
    clock: java.time.Clock = java.time.Clock.systemUTC(),
    savingsJobFactory: (com.qualityspend.db.Db, java.time.Clock) -> com.qualityspend.service.SavingsJob = ::SavingsJob,
    minClientVersions: Map<String, String> = emptyMap(),
    plaidWebRedirectUris: List<String> = emptyList(),
    corsOrigins: List<String> = emptyList(),
    internalAuth: com.qualityspend.cloud.InternalAuth? = null,
    allowedEmails: Set<String> = emptySet(),
    logoFetchTimeout: kotlin.time.Duration = kotlin.time.Duration.parse("3s"),
    notificationHooks: com.qualityspend.service.NotificationHooks = com.qualityspend.service.NotificationHooks.None,
    pushSender: com.qualityspend.service.notify.PushSender? = null,
    pushTimings: com.qualityspend.service.notify.PushTimings = com.qualityspend.service.notify.PushTimings(),
    authUsers: com.qualityspend.cloud.AuthUsers? = null,
) = Services(
    db = TestDb.db,
    plaid = plaid,
    cipher = AesGcmTokenCipher(testKey),
    plaidWebhookUrl = "https://example.test/webhooks/plaid",
    verifyWebhooks = verifyWebhooks,
    firebaseProjectId = "qualityspend-test",
    devAuthEnabled = true,
    corsOrigins = corsOrigins,
    minClientVersions = minClientVersions,
    plaidWebRedirectUris = plaidWebRedirectUris,
    schedulerFactory = { RecordingScheduler() },
    clock = clock,
    savingsJobFactory = savingsJobFactory,
    internalAuth = internalAuth,
    allowedEmails = allowedEmails,
    logoFetchTimeout = logoFetchTimeout,
    extraNotificationHooks = notificationHooks,
    pushSender = pushSender,
    pushTimings = pushTimings,
    authUsers = authUsers,
)

/** Runs [block] against the real app with a fake Plaid. */
fun apiTest(
    plaid: FakePlaid = FakePlaid(),
    clock: java.time.Clock = java.time.Clock.systemUTC(),
    savingsJobFactory: (com.qualityspend.db.Db, java.time.Clock) -> com.qualityspend.service.SavingsJob = ::SavingsJob,
    minClientVersions: Map<String, String> = emptyMap(),
    plaidWebRedirectUris: List<String> = emptyList(),
    corsOrigins: List<String> = emptyList(),
    internalAuth: com.qualityspend.cloud.InternalAuth? = null,
    allowedEmails: Set<String> = emptySet(),
    logoFetchTimeout: kotlin.time.Duration = kotlin.time.Duration.parse("3s"),
    notificationHooks: com.qualityspend.service.NotificationHooks = com.qualityspend.service.NotificationHooks.None,
    pushSender: com.qualityspend.service.notify.PushSender? = null,
    pushTimings: com.qualityspend.service.notify.PushTimings = com.qualityspend.service.notify.PushTimings(),
    block: suspend ApplicationTestBuilder.(Services) -> Unit,
) {
    TestDb.reset()
    val services = testServices(
        plaid, clock = clock, savingsJobFactory = savingsJobFactory, minClientVersions = minClientVersions,
        plaidWebRedirectUris = plaidWebRedirectUris, corsOrigins = corsOrigins, internalAuth = internalAuth,
        allowedEmails = allowedEmails, logoFetchTimeout = logoFetchTimeout, notificationHooks = notificationHooks,
        pushSender = pushSender, pushTimings = pushTimings,
    )
    testApplication {
        application { module(services) }
        block(services)
    }
}

/** A client signed in (via the dev shortcut) as [user] on [device]. */
fun ApplicationTestBuilder.clientFor(user: String, device: String = "$user-phone-0001"): HttpClient = createClient {
    install(ContentNegotiation) { json(apiJson) }
    defaultRequest {
        header("Authorization", "Bearer dev-$user")
        header("X-Device-Id", device)
        header("X-Device-Name", "$user's phone")
        header("X-Device-Platform", "ios")
        contentType(ContentType.Application.Json)
    }
}

/** Records every [com.qualityspend.service.NotificationHooks] call, in order ("event:id"). */
class RecordingHooks : com.qualityspend.service.NotificationHooks {
    val calls: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    override suspend fun firstDeviceRegistered(personId: UUID) { calls += "firstDevice:$personId" }
    override suspend fun reauthStarted(itemId: UUID) { calls += "reauth:$itemId" }
    override suspend fun joinedFamily(personId: UUID) { calls += "joined:$personId" }
    override suspend fun settingsEnabled(personId: UUID, events: Set<String>) { calls += "enabled:${events.sorted().joinToString(",")}" }
}

/**
 * The test [com.qualityspend.service.notify.PushSender] (delivery.md §5): records every send and answers with a
 * scripted outcome per token ([outcomes], else [default]); [delayMs] makes each call slow (for the timeout tests).
 */
class RecordingPushSender(
    var default: com.qualityspend.service.notify.SendOutcome = com.qualityspend.service.notify.SendOutcome.Accepted,
) : com.qualityspend.service.notify.PushSender {
    data class Sent(val deviceId: UUID, val token: String, val message: com.qualityspend.service.notify.PushMessage) {
        val payload get() = message.payload
    }
    val sent: MutableList<Sent> = java.util.Collections.synchronizedList(mutableListOf())
    /** Per token: the outcomes of its next calls, in order (the last one repeats). */
    val outcomes: MutableMap<String, ArrayDeque<com.qualityspend.service.notify.SendOutcome>> = java.util.concurrent.ConcurrentHashMap()
    @Volatile var delayMs: Long = 0

    fun script(token: String, vararg next: com.qualityspend.service.notify.SendOutcome) { outcomes[token] = ArrayDeque(next.toList()) }

    override suspend fun send(device: com.qualityspend.service.notify.PushDevice, message: com.qualityspend.service.notify.PushMessage): com.qualityspend.service.notify.SendOutcome {
        sent += Sent(device.id, device.token, message)
        if (delayMs > 0) kotlinx.coroutines.delay(delayMs)
        val queue = outcomes[device.token] ?: return default
        return if (queue.size > 1) queue.removeFirst() else queue.firstOrNull() ?: default
    }

    fun titles(): List<String> = sent.map { it.payload.title }
    fun clear() = sent.clear()
}
