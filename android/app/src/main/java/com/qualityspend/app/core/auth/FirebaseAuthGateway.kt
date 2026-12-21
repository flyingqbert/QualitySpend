package com.qualityspend.app.core.auth

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.gms.tasks.Task
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.ActionCodeSettings
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
import com.qualityspend.app.BuildConfig
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Why a sign-in attempt didn't finish. [Cancelled] is silent; the others show a message. */
sealed class SignInFailure(message: String) : Exception(message) {
    class Cancelled : SignInFailure("Cancelled")
    class NotConfigured(what: String) : SignInFailure("$what sign-in isn't set up in this build yet.")
    class Failed(message: String) : SignInFailure(message)
}

/**
 * Thin wrapper over Firebase Auth. Only created when Firebase is configured
 * (`google-services.json` present → [FirebaseApp] initialized), see [create].
 */
class FirebaseAuthGateway private constructor(private val context: Context, private val auth: FirebaseAuth) {

    val isSignedIn: Boolean get() = auth.currentUser != null
    val displayName: String? get() = auth.currentUser?.let { it.displayName ?: it.email }

    suspend fun idToken(forceRefresh: Boolean): String? = auth.currentUser?.getIdToken(forceRefresh)?.await()?.token

    /** "Continue with Google": Credential Manager's Sign in with Google sheet → Firebase credential. */
    suspend fun signInWithGoogle(activity: Activity) {
        val clientId = webClientId() ?: throw SignInFailure.NotConfigured("Google")
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(GetSignInWithGoogleOption.Builder(clientId).build())
            .build()
        val credential = try {
            CredentialManager.create(activity).getCredential(activity, request).credential
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "Google sign-in cancelled: ${e.errorMessage}")
            throw if (isGoogleRejection(e.errorMessage)) SignInFailure.Failed(GOOGLE_REJECTED) else SignInFailure.Cancelled()
        } catch (e: GetCredentialException) {
            Log.w(TAG, "Google sign-in failed: ${e.type} ${e.errorMessage}")
            throw SignInFailure.Failed("Couldn't sign in with Google. Try again.")
        }
        if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            throw SignInFailure.Failed("Couldn't sign in with Google. Try again.")
        }
        val idToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
        firebase { auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await() }
    }

    /** "Continue with Apple": Firebase's web-based OAuth flow (Custom Tab), provider "apple.com". */
    suspend fun signInWithApple(activity: Activity) {
        val provider = OAuthProvider.newBuilder("apple.com").setScopes(listOf("email", "name")).build()
        firebase {
            val pending = auth.pendingAuthResult
            if (pending != null) pending.await() else auth.startActivityForSignInWithProvider(activity, provider).await()
        }
    }

    /** Email link sign-in, step 1: Firebase emails a one-time link that opens this app. */
    suspend fun sendEmailLink(email: String) {
        val settings = ActionCodeSettings.newBuilder()
            .setUrl("https://${BuildConfig.EMAIL_LINK_DOMAIN}/finish-sign-in")
            .setHandleCodeInApp(true)
            .setLinkDomain(BuildConfig.EMAIL_LINK_DOMAIN)
            .setAndroidPackageName(context.packageName, true, null)
            .build()
        firebase { auth.sendSignInLinkToEmail(email, settings).await() }
    }

    fun isEmailLink(link: String): Boolean = auth.isSignInWithEmailLink(link)

    /** Email link sign-in, step 2: the link arrived back in the app. */
    suspend fun completeEmailLink(email: String, link: String) {
        firebase { auth.signInWithEmailLink(email, link).await() }
    }

    fun signOut() = auth.signOut()

    /**
     * Deletes the Firebase user (after Delete account removed our data). Firebase only allows this
     * shortly after a sign-in; when it refuses, the server's deleted-account marker still signs out
     * every device holding an older token, so the failure is ignored.
     */
    suspend fun deleteCurrentUser() {
        runCatching { auth.currentUser?.delete()?.await() }
    }

    private fun webClientId(): String? {
        // Generated by the google-services plugin from google-services.json; looked up by name so
        // the app still compiles without it.
        val id = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
        return if (id == 0) null else context.getString(id)
    }

    private inline fun <T> firebase(block: () -> T): T = try {
        block()
    } catch (e: FirebaseAuthException) {
        throw SignInFailure.Failed(e.localizedMessage ?: "Couldn't sign in. Try again.")
    }

    companion object {
        private const val TAG = "QsAuth"
        const val GOOGLE_REJECTED = "Google sign-in isn't available right now. Try again later, or continue with email."

        /**
         * Google reports some refusals as a cancel: "[16] Account reauth failed." comes back when it doesn't accept
         * this app's signing key (a key missing from Firebase, or one just added and not live yet). A real cancel
         * (back, or tapping outside the sheet) carries no status code, so it stays silent.
         */
        fun isGoogleRejection(message: CharSequence?): Boolean =
            message != null && (message.contains("[16]") || message.contains("reauth", ignoreCase = true))

        fun create(context: Context): FirebaseAuthGateway? {
            if (!BuildConfig.FIREBASE_CONFIGURED) return null
            val app = FirebaseApp.getApps(context).firstOrNull() ?: FirebaseApp.initializeApp(context) ?: return null
            return FirebaseAuthGateway(context.applicationContext, FirebaseAuth.getInstance(app))
        }
    }
}

/** Await a Play Services [Task] without pulling in kotlinx-coroutines-play-services. */
suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { task ->
        val e = task.exception
        when {
            e != null -> cont.resumeWithException(e)
            task.isCanceled -> cont.cancel()
            else -> cont.resume(task.result)
        }
    }
}
