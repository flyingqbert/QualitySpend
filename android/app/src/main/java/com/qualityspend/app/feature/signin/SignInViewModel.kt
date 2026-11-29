package com.qualityspend.app.feature.signin

import android.app.Activity
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.BuildConfig
import com.qualityspend.app.core.auth.AuthManager
import com.qualityspend.app.core.auth.SignInFailure
import com.qualityspend.app.core.auth.SignInMethod
import com.qualityspend.app.core.settings.AppPreferences
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class SignInUiState(
    /** The method currently signing in (its button shows a spinner; the others are disabled). */
    val busy: SignInMethod? = null,
    /** Inline message under the buttons (errors, "signed out on another device"). */
    val message: String? = null,
    /** Debug builds: show "Continue as dev user". */
    val showDevOption: Boolean = false,
    val email: EmailSheetState? = null,
    val dev: DevSheetState? = null,
)

@Immutable
data class EmailSheetState(
    val address: String = "",
    val sending: Boolean = false,
    /** Set once the link is sent: the sheet switches to "Check your email". */
    val sentTo: String? = null,
    val error: String? = null,
    /** Seconds until "Resend link" is enabled again (30s cooldown after each send). */
    val resendInSeconds: Int = 0,
) {
    val canSend: Boolean get() = !sending && EMAIL.matches(address.trim())

    private companion object {
        val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    }
}

@Immutable
data class DevSheetState(val name: String = "matt", val serverUrl: String = "")

sealed interface SignInAction {
    data object OpenEmail : SignInAction
    data class EmailChanged(val value: String) : SignInAction
    data object SendEmailLink : SignInAction
    data object ResendEmailLink : SignInAction
    /** Handled by the Route (starts an Activity). */
    data object OpenEmailApp : SignInAction
    data object DismissEmail : SignInAction
    data object OpenDev : SignInAction
    data class DevNameChanged(val value: String) : SignInAction
    data class DevUrlChanged(val value: String) : SignInAction
    data object ContinueAsDev : SignInAction
    data object DismissDev : SignInAction
}

private const val RESEND_COOLDOWN_S = 30

class SignInViewModel(
    private val auth: AuthManager,
    private val prefs: AppPreferences,
) : ViewModel() {

    private val _state = MutableStateFlow(SignInUiState(showDevOption = auth.devAuthEnabled))
    val state: StateFlow<SignInUiState> = _state.asStateFlow()

    /** Shown once when we land here because the server signed us out. */
    fun showSignedOutMessage(message: String?) {
        if (message != null) _state.update { it.copy(message = message) }
    }

    // Google and Apple need the Activity for their system UI; it's used for the call only, never stored.
    fun signInWithGoogle(activity: Activity) = attempt(SignInMethod.Google) { auth.signInWithGoogle(activity) }
    fun signInWithApple(activity: Activity) = attempt(SignInMethod.Apple) { auth.signInWithApple(activity) }

    fun onAction(action: SignInAction) {
        when (action) {
            SignInAction.OpenEmail -> {
                cooldown?.cancel()
                _state.update { it.copy(email = EmailSheetState(), message = null) }
            }
            is SignInAction.EmailChanged -> _state.update { s -> s.copy(email = s.email?.copy(address = action.value, error = null)) }
            SignInAction.DismissEmail -> _state.update { it.copy(email = null) }
            SignInAction.SendEmailLink -> sendEmailLink()
            SignInAction.ResendEmailLink -> resendEmailLink()
            SignInAction.OpenEmailApp -> Unit
            SignInAction.OpenDev -> viewModelScope.launch {
                val url = prefs.baseUrlOverride() ?: BuildConfig.API_BASE_URL
                _state.update { it.copy(dev = DevSheetState(serverUrl = url), message = null) }
            }
            is SignInAction.DevNameChanged -> _state.update { s -> s.copy(dev = s.dev?.copy(name = action.value)) }
            is SignInAction.DevUrlChanged -> _state.update { s -> s.copy(dev = s.dev?.copy(serverUrl = action.value)) }
            SignInAction.DismissDev -> _state.update { it.copy(dev = null) }
            SignInAction.ContinueAsDev -> {
                val dev = _state.value.dev ?: return
                attempt(SignInMethod.Dev) {
                    val url = dev.serverUrl.trim()
                    prefs.setBaseUrlOverride(if (url == BuildConfig.API_BASE_URL) null else url)
                    auth.signInAsDev(dev.name)
                }
            }
        }
    }

    private var cooldown: Job? = null

    private fun startCooldown() {
        cooldown?.cancel()
        cooldown = viewModelScope.launch {
            for (left in RESEND_COOLDOWN_S downTo 0) {
                _state.update { s -> s.copy(email = s.email?.copy(resendInSeconds = left)) }
                if (left > 0) delay(1_000)
            }
        }
    }

    private fun resendEmailLink() {
        val email = _state.value.email ?: return
        val address = email.sentTo ?: return
        if (email.resendInSeconds > 0 || email.sending) return
        _state.update { it.copy(email = email.copy(sending = true)) }
        viewModelScope.launch {
            val error = try {
                auth.sendEmailLink(address); null
            } catch (e: SignInFailure) {
                e.message
            }
            _state.update { s -> s.copy(email = s.email?.copy(sending = false, error = error)) }
            if (error == null) startCooldown()
        }
    }

    private fun sendEmailLink() {
        val email = _state.value.email ?: return
        if (!email.canSend) return
        _state.update { it.copy(email = email.copy(sending = true, error = null)) }
        viewModelScope.launch {
            val address = email.address.trim()
            val next = try {
                auth.sendEmailLink(address)
                email.copy(sending = false, sentTo = address)
            } catch (e: SignInFailure) {
                email.copy(sending = false, error = e.message)
            }
            _state.update { it.copy(email = next) }
            if (next.sentTo != null) startCooldown()
        }
    }

    private fun attempt(method: SignInMethod, block: suspend () -> Unit) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = method, message = null) }
        viewModelScope.launch {
            val message = try {
                block()
                null
            } catch (e: SignInFailure.Cancelled) {
                null
            } catch (e: SignInFailure) {
                e.message
            }
            // On success AuthManager flips to SignedIn and this screen leaves composition.
            _state.update { it.copy(busy = null, message = message, dev = if (message == null) null else it.dev) }
        }
    }
}
