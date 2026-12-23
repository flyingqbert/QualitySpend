package com.qualityspend.cloud

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The sign-in records Firebase Authentication keeps (email, provider, uid), outside our database. */
fun interface AuthUsers {
    /** Removes the Firebase user [firebaseUid]; one that's already gone counts as removed. Throws on any other failure. */
    suspend fun delete(firebaseUid: String)
}

/**
 * [AuthUsers] through the Identity Toolkit API (`projects.accounts.delete`), as this service's own service account,
 * which `deploy/setup.sh` gives `firebaseauth.users.delete` and nothing more on Firebase Auth.
 */
class FirebaseAuthUsers(
    private val http: HttpClient,
    private val projectId: String,
    private val accessToken: suspend () -> String,
) : AuthUsers {
    override suspend fun delete(firebaseUid: String) {
        val response = http.post("$API/projects/$projectId/accounts:delete") {
            bearerAuth(accessToken())
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("localId", firebaseUid) }.toString())
        }
        if (response.status.isSuccess()) return
        val body = response.bodyAsText()
        if (response.status == HttpStatusCode.BadRequest && "USER_NOT_FOUND" in body) return
        error("Identity Toolkit answered ${response.status.value}: ${body.take(300)}")
    }

    private companion object {
        const val API = "https://identitytoolkit.googleapis.com/v1"
    }
}
