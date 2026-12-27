package com.qualityspend.plaid

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * The handful of Plaid endpoints QualitySpend uses. Only the backend talks to Plaid's API;
 * the apps only open Plaid Link with a link_token the backend hands them.
 */
interface PlaidApi {
    suspend fun createLinkToken(req: LinkTokenCreate): LinkTokenCreated
    suspend fun exchangePublicToken(publicToken: String): PublicTokenExchanged
    suspend fun getAccounts(accessToken: String): AccountsResponse
    suspend fun syncTransactions(accessToken: String, cursor: String?, count: Int = 500): TransactionsSyncResponse
    suspend fun removeItem(accessToken: String)
    /** `/item/webhook/update`: where Plaid sends this item's webhooks from now on (it's fixed at link time otherwise). */
    suspend fun updateItemWebhook(accessToken: String, webhook: String)
    suspend fun getWebhookVerificationKey(keyId: String): JwkKey
    /** `/institutions/get_by_id` with optional metadata (logo, primary color). Client id/secret only, no access token. */
    suspend fun getInstitution(institutionId: String): InstitutionResponse
    /** `/item/get`: the item's status, including when Plaid last pulled transactions from the bank. */
    suspend fun getItem(accessToken: String): ItemGetResponse
    /**
     * `/transactions/refresh`: asks Plaid to pull from the bank now instead of on its own schedule (about once a day
     * for some banks). Plaid answers at once and sends SYNC_UPDATES_AVAILABLE when new data lands. A paid add-on:
     * refused with INVALID_PRODUCT where it isn't enabled.
     */
    suspend fun refreshTransactions(accessToken: String)
}

/** An error response from Plaid, e.g. ITEM_LOGIN_REQUIRED. */
class PlaidException(
    val httpStatus: Int,
    val errorType: String?,
    val errorCode: String?,
    message: String,
) : RuntimeException("Plaid $httpStatus $errorType/$errorCode: $message")

/** Plaid sends money as dollars in JSON doubles; this turns them into exact integer cents (64.19 → 6419). */
fun plaidDollarsToCents(amount: Double): Long =
    BigDecimal(amount.toString()).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact()

// ---------- requests / responses (field names are Plaid's) ----------

@Serializable
data class LinkTokenCreate(
    @SerialName("client_name") val clientName: String = "QualitySpend",
    val language: String = "en",
    @SerialName("country_codes") val countryCodes: List<String> = listOf("US"),
    val user: LinkUser,
    /** Omitted in update mode (when [accessToken] is set). */
    val products: List<String>? = listOf("transactions"),
    val webhook: String? = null,
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("android_package_name") val androidPackageName: String? = null,
    /** Web OAuth return page; always one of the server's PLAID_WEB_REDIRECT_URIS. */
    @SerialName("redirect_uri") val redirectUri: String? = null,
    val transactions: LinkTransactionsOptions? = LinkTransactionsOptions(),
)

@Serializable
data class LinkUser(@SerialName("client_user_id") val clientUserId: String)

@Serializable
data class LinkTransactionsOptions(@SerialName("days_requested") val daysRequested: Int = 730)

@Serializable
data class LinkTokenCreated(
    @SerialName("link_token") val linkToken: String,
    val expiration: String,
)

@Serializable
data class PublicTokenExchanged(
    @SerialName("access_token") val accessToken: String,
    @SerialName("item_id") val itemId: String,
)

@Serializable
data class AccountsResponse(val accounts: List<PlaidAccount>, val item: PlaidItemInfo)

@Serializable
data class ItemGetResponse(val status: ItemStatusInfo? = null)

@Serializable
data class ItemStatusInfo(val transactions: ItemProductStatus? = null)

/** [lastSuccessfulUpdate]: ISO-8601, when Plaid last pulled this item's transactions from the bank. */
@Serializable
data class ItemProductStatus(@SerialName("last_successful_update") val lastSuccessfulUpdate: String? = null)

@Serializable
data class PlaidItemInfo(
    @SerialName("item_id") val itemId: String,
    @SerialName("institution_id") val institutionId: String? = null,
    @SerialName("institution_name") val institutionName: String? = null,
)

@Serializable
data class PlaidAccount(
    @SerialName("account_id") val accountId: String,
    val name: String,
    @SerialName("official_name") val officialName: String? = null,
    val mask: String? = null,
    val type: String,
    val subtype: String? = null,
    val balances: PlaidBalances? = null,
)

/** Dollars as Plaid sends them. Credit: current = owed, available = credit left, limit = the credit limit. */
@Serializable
data class PlaidBalances(
    val current: Double? = null,
    val available: Double? = null,
    val limit: Double? = null,
    /** When the institution last updated the balance (ISO-8601), for some institutions only; null otherwise. */
    @SerialName("last_updated_datetime") val lastUpdatedDatetime: String? = null,
    /** ISO-4217 ("USD"); null when Plaid sends an unofficial code instead (or none). Balance alerts are USD only. */
    @SerialName("iso_currency_code") val isoCurrencyCode: String? = null,
    /** Plaid's code for a currency without an ISO one (crypto); stored in place of [isoCurrencyCode] so it never counts as USD. */
    @SerialName("unofficial_currency_code") val unofficialCurrencyCode: String? = null,
)

@Serializable
data class TransactionsSyncResponse(
    val added: List<PlaidTransaction>,
    val modified: List<PlaidTransaction>,
    val removed: List<RemovedTransaction>,
    @SerialName("next_cursor") val nextCursor: String,
    @SerialName("has_more") val hasMore: Boolean,
    /** `HISTORICAL_UPDATE_COMPLETE` once Plaid has the item's whole history (also when it has none to give). */
    @SerialName("transactions_update_status") val transactionsUpdateStatus: String? = null,
) {
    val historyComplete: Boolean get() = transactionsUpdateStatus == "HISTORICAL_UPDATE_COMPLETE"
}

@Serializable
data class RemovedTransaction(@SerialName("transaction_id") val transactionId: String)

@Serializable
data class PlaidTransaction(
    @SerialName("transaction_id") val transactionId: String,
    @SerialName("account_id") val accountId: String,
    /** Positive = money out (a purchase); negative = money in (refund, payment). */
    val amount: Double,
    /** The day it posted (for a pending charge, the day of the purchase). */
    val date: String,
    /** The day of the purchase, when the bank reports it: what its own list shows. */
    @SerialName("authorized_date") val authorizedDate: String? = null,
    val name: String,
    @SerialName("merchant_name") val merchantName: String? = null,
    val pending: Boolean,
    @SerialName("pending_transaction_id") val pendingTransactionId: String? = null,
    @SerialName("personal_finance_category") val personalFinanceCategory: PersonalFinanceCategory? = null,
)

@Serializable
data class PersonalFinanceCategory(val primary: String, val detailed: String)

@Serializable
data class JwkKey(
    val alg: String,
    val crv: String,
    val kid: String,
    val kty: String,
    val x: String,
    val y: String,
    @SerialName("expired_at") val expiredAt: Long? = null,
)

@Serializable
data class InstitutionResponse(val institution: PlaidInstitution)

/** The parts of Plaid's institution QualitySpend uses. [logo] is a base64 PNG; both are optional metadata. */
@Serializable
data class PlaidInstitution(
    @SerialName("institution_id") val institutionId: String,
    val name: String? = null,
    val logo: String? = null,
    @SerialName("primary_color") val primaryColor: String? = null,
)

@Serializable
internal data class WebhookKeyResponse(val key: JwkKey)

@Serializable
internal data class PlaidErrorBody(
    @SerialName("error_type") val errorType: String? = null,
    @SerialName("error_code") val errorCode: String? = null,
    @SerialName("error_message") val errorMessage: String? = null,
)

/** The parts of a Plaid webhook body QualitySpend reacts to. */
@Serializable
data class PlaidWebhook(
    @SerialName("webhook_type") val webhookType: String,
    @SerialName("webhook_code") val webhookCode: String,
    @SerialName("item_id") val itemId: String? = null,
    @SerialName("historical_update_complete") val historicalUpdateComplete: Boolean? = null,
    val error: JsonObject? = null,
)
