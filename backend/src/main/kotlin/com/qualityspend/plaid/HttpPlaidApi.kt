package com.qualityspend.plaid

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json

/** Calls Plaid's REST API. Credentials go in headers so they never end up in a logged body. */
class HttpPlaidApi(
    private val baseUrl: String,
    private val clientId: String,
    private val secret: String,
    private val client: HttpClient = defaultClient(),
) : PlaidApi {

    override suspend fun createLinkToken(req: LinkTokenCreate): LinkTokenCreated = call("/link/token/create", req)

    override suspend fun exchangePublicToken(publicToken: String): PublicTokenExchanged =
        call("/item/public_token/exchange", PublicTokenBody(publicToken))

    override suspend fun getAccounts(accessToken: String): AccountsResponse =
        call("/accounts/get", AccessTokenBody(accessToken))

    override suspend fun syncTransactions(accessToken: String, cursor: String?, count: Int): TransactionsSyncResponse =
        call("/transactions/sync", SyncBody(accessToken, cursor, count))

    override suspend fun removeItem(accessToken: String) {
        call<AccessTokenBody, Ignored>("/item/remove", AccessTokenBody(accessToken))
    }

    override suspend fun updateItemWebhook(accessToken: String, webhook: String) {
        call<WebhookUpdateBody, Ignored>("/item/webhook/update", WebhookUpdateBody(accessToken, webhook))
    }

    override suspend fun getWebhookVerificationKey(keyId: String): JwkKey =
        call<KeyIdBody, WebhookKeyResponse>("/webhook_verification_key/get", KeyIdBody(keyId)).key

    override suspend fun getInstitution(institutionId: String): InstitutionResponse =
        call("/institutions/get_by_id", InstitutionBody(institutionId))

    override suspend fun getItem(accessToken: String): ItemGetResponse = call("/item/get", AccessTokenBody(accessToken))

    override suspend fun refreshTransactions(accessToken: String) {
        call<AccessTokenBody, Ignored>("/transactions/refresh", AccessTokenBody(accessToken))
    }

    private suspend inline fun <reified Req : Any, reified Res> call(path: String, body: Req): Res {
        val response: HttpResponse = client.post(baseUrl + path) {
            contentType(ContentType.Application.Json)
            header("PLAID-CLIENT-ID", clientId)
            header("PLAID-SECRET", secret)
            setBody(body)
        }
        if (!response.status.isSuccess()) {
            val text = response.bodyAsText()
            val err = runCatching { json.decodeFromString<PlaidErrorBody>(text) }.getOrNull()
            throw PlaidException(response.status.value, err?.errorType, err?.errorCode, err?.errorMessage ?: text.take(300))
        }
        return response.body()
    }

    @Serializable private data class PublicTokenBody(@SerialName("public_token") val publicToken: String)
    @Serializable private data class AccessTokenBody(@SerialName("access_token") val accessToken: String)
    @Serializable private data class WebhookUpdateBody(
        @SerialName("access_token") val accessToken: String,
        val webhook: String,
    )
    @Serializable private data class KeyIdBody(@SerialName("key_id") val keyId: String)
    @Serializable private data class SyncBody(
        @SerialName("access_token") val accessToken: String,
        val cursor: String?,
        val count: Int,
    )
    @Serializable private data class InstitutionBody(
        @SerialName("institution_id") val institutionId: String,
        @SerialName("country_codes") val countryCodes: List<String> = listOf("US"),
        val options: InstitutionOptions = InstitutionOptions(),
    )
    @Serializable private data class InstitutionOptions(
        @SerialName("include_optional_metadata") val includeOptionalMetadata: Boolean = true,
    )
    @Serializable private class Ignored

    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true
        }

        fun defaultClient() = HttpClient(CIO) {
            install(ContentNegotiation) { json(json) }
            expectSuccess = false
        }
    }
}
