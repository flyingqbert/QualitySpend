package com.qualityspend.auth

import java.time.ZoneOffset
import java.time.ZoneId
import com.auth0.jwk.JwkProviderBuilder
import com.qualityspend.cloud.internalJwt
import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import io.ktor.http.auth.HttpAuthHeader
import java.security.interfaces.RSAPublicKey
import com.qualityspend.ApiException
import com.qualityspend.ClientPlatform
import com.qualityspend.service.UserService
import com.qualityspend.shared.api.ErrorResponse
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.AuthenticationChecked
import io.ktor.server.auth.bearer
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.auth.principal
import io.ktor.server.response.respond
import io.ktor.util.AttributeKey
import java.net.URI
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Who signed in, according to their Firebase ID token (or the local dev shortcut). */
data class AuthUser(
    val firebaseUid: String,
    val email: String?,
    val name: String?,
    /**
     * When the person last actually signed in (refreshing a token doesn't change it): admits a new device, and
     * re-admits one after it was signed out.
     */
    val authTime: Instant?,
    /** The local "Bearer dev-<id>" shortcut, not a Firebase account. */
    val isDevUser: Boolean = false,
    /** Firebase's `email_verified`: the provider (Google, Apple) vouches for [email]. Invite checks need it. */
    val emailVerified: Boolean = false,
)

/** A family member's part: [Owner] of their own data (also everyone not in a family), or [Member] of someone's. */
enum class FamilyRole(val wire: String) { Owner("owner"), Member("member") }

/**
 * The signed-in person and the device they are calling from, resolved once per request.
 *
 * [userId] is the **data owner**: the person themselves, or for a family member the family's owner, so every
 * user-owned query reads and writes the family's data unchanged. [personId] is who actually signed in: devices,
 * time zone, sign-out and Delete account are per person. [zone] is the caller's time zone (X-Time-Zone), for
 * anything that depends on "which month" it is.
 */
data class UserContext(
    val userId: UUID,
    val deviceId: UUID,
    val auth: AuthUser,
    val zone: ZoneId = ZoneOffset.UTC,
    val personId: UUID = userId,
    val role: FamilyRole = FamilyRole.Owner,
) {
    /** Owner-only routes (Plaid links, account flags, family management): a member gets 403 `owner_only`. */
    fun requireOwner() {
        if (role != FamilyRole.Owner) {
            throw ApiException(HttpStatusCode.Forbidden, "owner_only", "Only the family's owner can do this")
        }
    }
}

const val AUTH_FIREBASE = "firebase"
const val AUTH_DEV = "dev"

private const val FIREBASE_JWKS =
    "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com"

fun Application.installAuth(firebaseProjectId: String, devAuthEnabled: Boolean, internal: com.qualityspend.cloud.InternalAuth? = null) {
    val jwkProvider = JwkProviderBuilder(URI(FIREBASE_JWKS).toURL())
        .cached(10, 12, TimeUnit.HOURS)
        .rateLimited(10, 1, TimeUnit.MINUTES)
        .build()

    install(Authentication) {
        // Firebase ID tokens: signed by Google, issuer and audience tied to our Firebase project.
        jwt(AUTH_FIREBASE) {
            // Pick Google's signing key by the token's key id. An unknown or malformed token gets no
            // verifier, which means a plain 401 rather than an error.
            verifier { header ->
                val token = (header as? HttpAuthHeader.Single)?.blob ?: return@verifier null
                val keyId = runCatching { JWT.decode(token).keyId }.getOrNull() ?: return@verifier null
                val key = runCatching { jwkProvider.get(keyId).publicKey as RSAPublicKey }.getOrNull() ?: return@verifier null
                JWT.require(Algorithm.RSA256(key, null))
                    .withIssuer("https://securetoken.google.com/$firebaseProjectId")
                    .withAudience(firebaseProjectId)
                    .acceptLeeway(30)
                    .build()
            }
            validate { credential ->
                val payload = credential.payload
                val uid = payload.subject?.takeIf { it.isNotBlank() } ?: return@validate null
                AuthUser(
                    firebaseUid = uid,
                    email = payload.getClaim("email").asString(),
                    name = payload.getClaim("name").asString(),
                    authTime = payload.getClaim("auth_time").asLong()?.let(Instant::ofEpochSecond),
                    emailVerified = payload.getClaim("email_verified").asBoolean() == true,
                )
            }
            challenge { _, _ ->
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("unauthorized", "Sign in again"))
            }
        }
        if (internal != null) internalJwt(internal)
        if (devAuthEnabled) {
            // Local development only: "Authorization: Bearer dev-<any-id>" signs in as that user.
            bearer(AUTH_DEV) {
                authenticate { token ->
                    val id = token.token.removePrefix("dev-").takeIf { token.token.startsWith("dev-") && it.isNotBlank() }
                    id?.let { AuthUser("dev-$it", "$it@example.dev", it, authTime = null, isDevUser = true, emailVerified = true) }
                }
            }
        }
    }
}

fun authProviders(devAuthEnabled: Boolean): Array<String> =
    if (devAuthEnabled) arrayOf(AUTH_FIREBASE, AUTH_DEV) else arrayOf(AUTH_FIREBASE)

private val UserContextKey = AttributeKey<UserContext>("UserContext")

/**
 * After sign-in is checked: find or create the user (and their family, if any), then record the calling device.
 * Clients send X-Device-Id (a random id made at install), X-Device-Name, X-Device-Platform and
 * X-Time-Zone (an IANA id such as America/Chicago; remembered on the user, so a request without it uses
 * the last one sent, else UTC).
 * A device that was signed out from another device, or that still holds a token from before the
 * account was deleted, is refused until the person signs in again. So is a device we've never seen, unless the
 * person has only just signed in ([UserService.touchDevice]).
 */
fun userContextPlugin(users: UserService) = createRouteScopedPlugin("UserContext") {
    val browserHeaders = BrowserHeaderLog()
    on(AuthenticationChecked) { call ->
        val auth = call.principal<AuthUser>() ?: return@on
        browserHeaders.note(call.request)
        val clientDeviceId = call.request.headers["X-Device-Id"]?.trim()?.takeIf { it.length in 8..128 }
            ?: throw ApiException(HttpStatusCode.BadRequest, "missing_device", "X-Device-Id header is required")
        val name = call.request.headers["X-Device-Name"]?.trim()?.take(80)?.ifEmpty { null } ?: "Unknown device"
        // One platform list (ClientPlatform); a missing or unknown value is stored as "web", as before.
        val platform = ClientPlatform.parse(call.request.headers["X-Device-Platform"])
            ?.takeIf { it != ClientPlatform.Other }?.wire ?: "web"
        val sentZone = call.request.headers["X-Time-Zone"]?.let { runCatching { ZoneId.of(it.trim()) }.getOrNull() }

        if (users.deletedSinceSignIn(auth)) {
            throw ApiException(HttpStatusCode.Unauthorized, "account_deleted", "This account was deleted. Sign in to start a new one.")
        }
        // The zone is remembered on the user (the savings job needs it); without the header, the stored one is used.
        val person = users.resolve(auth, sentZone?.id)
        val zone = person.zone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneOffset.UTC
        // Devices are the person's own, never the family owner's.
        val deviceId = users.touchDevice(person.personId, clientDeviceId, name, platform, auth.authTime, auth.isDevUser)
            ?: throw ApiException(HttpStatusCode.Unauthorized, "device_signed_out", "This device was signed out. Sign in again.")
        val role = if (person.familyOwnerId != null) FamilyRole.Member else FamilyRole.Owner
        call.attributes.put(
            UserContextKey,
            UserContext(person.familyOwnerId ?: person.personId, deviceId, auth, zone, person.personId, role),
        )
    }
}

val ApplicationCall.ctx: UserContext
    get() = attributes.getOrNull(UserContextKey)
        ?: throw ApiException(HttpStatusCode.Unauthorized, "unauthorized", "Sign in again")
