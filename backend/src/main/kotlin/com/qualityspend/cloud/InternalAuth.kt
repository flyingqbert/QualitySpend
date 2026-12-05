package com.qualityspend.cloud

import com.auth0.jwk.JwkProvider
import com.auth0.jwk.JwkProviderBuilder
import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import io.ktor.http.HttpStatusCode
import io.ktor.http.auth.HttpAuthHeader
import io.ktor.server.auth.AuthenticationConfig
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.response.respond
import java.net.URI
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.TimeUnit

const val AUTH_INTERNAL = "internal"

/**
 * Who may call `/internal/`: Google-signed OIDC tokens (what Cloud Tasks and Cloud Scheduler attach) whose audience is
 * this service's URL and whose email is the [invoker] service account. Firebase ID tokens fail here (wrong issuer and
 * audience), and these tokens fail the Firebase check, so neither door opens the other.
 */
class InternalAuth(val audience: String, val invoker: String, val keys: JwkProvider = googleOidcKeys()) {
    companion object {
        const val GOOGLE_OIDC_JWKS = "https://www.googleapis.com/oauth2/v3/certs"
        val ISSUERS = arrayOf("https://accounts.google.com", "accounts.google.com")

        fun googleOidcKeys(): JwkProvider = JwkProviderBuilder(URI(GOOGLE_OIDC_JWKS).toURL())
            .cached(10, 12, TimeUnit.HOURS)
            .rateLimited(10, 1, TimeUnit.MINUTES)
            .build()
    }
}

fun AuthenticationConfig.internalJwt(auth: InternalAuth) {
    jwt(AUTH_INTERNAL) {
        verifier { header ->
            val token = (header as? HttpAuthHeader.Single)?.blob ?: return@verifier null
            val keyId = runCatching { JWT.decode(token).keyId }.getOrNull() ?: return@verifier null
            val key = runCatching { auth.keys.get(keyId).publicKey as RSAPublicKey }.getOrNull() ?: return@verifier null
            JWT.require(Algorithm.RSA256(key, null))
                .withIssuer(*InternalAuth.ISSUERS)
                .withAudience(auth.audience)
                .acceptLeeway(30)
                .build()
        }
        validate { credential ->
            val p = credential.payload
            val ok = p.getClaim("email").asString() == auth.invoker && p.getClaim("email_verified").asBoolean() == true
            if (ok) JWTPrincipal(p) else null
        }
        challenge { _, _ -> call.respond(HttpStatusCode.Unauthorized) }
    }
}
