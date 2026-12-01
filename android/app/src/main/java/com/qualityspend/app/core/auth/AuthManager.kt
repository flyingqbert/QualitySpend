package com.qualityspend.app.core.auth

import android.app.Activity
import com.qualityspend.app.BuildConfig
import com.qualityspend.app.core.settings.AppPreferences
import com.qualityspend.shared.auth.AuthProvider
import com.qualityspend.shared.auth.DevAuthProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class SignInMethod { Google, Apple, Email, Dev }

sealed interface AuthState {
    /** Reading persisted state at launch (a frame or two). */
    data object Unknown : AuthState
    /** [message] explains why, when we were signed out by the server ("This device was signed out…"). */
    data class SignedOut(val message: String? = null) : AuthState
    data class SignedIn(val method: SignInMethod, val displayName: String?) : AuthState
}

/**
 * The app's single source of truth for "who is signed in", and the [AuthProvider] the shared API
 * client asks for a bearer token on every request:
 * - Firebase (Google / Apple / email link) when `google-services.json` is configured;
 * - debug only: "Continue as dev user" → `Bearer dev-<name>` (backend `DEV_AUTH_ENABLED`).
 *
 * Signing out of the *server session* (devices list, cache clear) is [SessionController]'s job;
 * this class only owns credentials.
 */
class AuthManager(
    private val prefs: AppPreferences,
    private val firebase: FirebaseAuthGateway?,
    scope: CoroutineScope,
) : AuthProvider {

    private val _state = MutableStateFlow<AuthState>(AuthState.Unknown)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    @Volatile private var devProvider: DevAuthProvider? = null

    val firebaseConfigured: Boolean get() = firebase != null
    val devAuthEnabled: Boolean get() = BuildConfig.DEV_AUTH_ENABLED

    init {
        scope.launch {
            val dev = if (devAuthEnabled) prefs.devUserNow() else null
            _state.value = when {
                dev != null -> {
                    devProvider = DevAuthProvider(dev)
                    AuthState.SignedIn(SignInMethod.Dev, dev)
                }
                firebase?.isSignedIn == true -> AuthState.SignedIn(SignInMethod.Google, firebase.displayName)
                else -> AuthState.SignedOut()
            }
        }
    }

    override suspend fun token(forceRefresh: Boolean): String? =
        devProvider?.token(forceRefresh) ?: firebase?.idToken(forceRefresh)

    suspend fun signInAsDev(name: String) {
        check(devAuthEnabled) { "Dev sign-in is debug-only" }
        val clean = name.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "-").ifEmpty { "matt" }
        prefs.setDevUser(clean)
        devProvider = DevAuthProvider(clean)
        _state.value = AuthState.SignedIn(SignInMethod.Dev, clean)
    }

    /** @throws SignInFailure */
    suspend fun signInWithGoogle(activity: Activity) {
        val fb = firebase ?: throw SignInFailure.NotConfigured("Google")
        fb.signInWithGoogle(activity)
        _state.value = AuthState.SignedIn(SignInMethod.Google, fb.displayName)
    }

    /** @throws SignInFailure */
    suspend fun signInWithApple(activity: Activity) {
        val fb = firebase ?: throw SignInFailure.NotConfigured("Apple")
        fb.signInWithApple(activity)
        _state.value = AuthState.SignedIn(SignInMethod.Apple, fb.displayName)
    }

    /** @throws SignInFailure */
    suspend fun sendEmailLink(email: String) {
        val fb = firebase ?: throw SignInFailure.NotConfigured("Email")
        fb.sendEmailLink(email)
        prefs.setPendingEmail(email)
    }

    /**
     * Called with every deep link the activity receives. Returns true when it was an email
     * sign-in link (handled, successfully or not).
     */
    suspend fun handleEmailLink(link: String): Boolean {
        val fb = firebase ?: return false
        if (!fb.isEmailLink(link)) return false
        val email = prefs.pendingEmail()
        if (email == null) {
            _state.value = AuthState.SignedOut("Open the sign-in link on the phone you requested it from.")
            return true
        }
        try {
            fb.completeEmailLink(email, link)
            prefs.setPendingEmail(null)
            _state.value = AuthState.SignedIn(SignInMethod.Email, fb.displayName)
        } catch (e: SignInFailure) {
            _state.value = AuthState.SignedOut("That sign-in link has expired. Send a new one.")
        }
        return true
    }

    /** Delete account, after the server deleted our data: removes the Firebase user too (best effort). */
    suspend fun deleteFirebaseUser() {
        firebase?.deleteCurrentUser()
    }

    /** Drops local credentials. [message] is shown on the sign-in screen. */
    suspend fun signOutLocally(message: String? = null) {
        devProvider = null
        prefs.setDevUser(null)
        firebase?.signOut()
        _state.value = AuthState.SignedOut(message)
    }
}
