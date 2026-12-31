package com.qualityspend.app.core.applock

import android.app.Activity
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.qualityspend.shared.display.AppLockAnswer
import com.qualityspend.shared.display.AppLockAsk
import com.qualityspend.shared.display.AppLockText

/** The phone has a PIN, pattern or password. */
fun hasScreenLock(context: Context): Boolean = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

/** Opens the phone's screen for setting a screen lock, or its security settings where there is none. */
fun openScreenLockSettings(context: Context) {
    for (action in listOf(DevicePolicyManager.ACTION_SET_NEW_PASSWORD, Settings.ACTION_SECURITY_SETTINGS, Settings.ACTION_SETTINGS)) {
        try {
            context.startActivity(Intent(action))
            return
        } catch (_: ActivityNotFoundException) {
            // Try the next one.
        }
    }
}

/** How a [BiometricPrompt] error ended the ask. Only the system closing it counts as interrupted. */
fun appLockAnswer(error: Int): AppLockAnswer = when (error) {
    BiometricPrompt.ERROR_CANCELED -> AppLockAnswer.Interrupted
    BiometricPrompt.ERROR_USER_CANCELED, BiometricPrompt.ERROR_NEGATIVE_BUTTON, BiometricPrompt.ERROR_TIMEOUT -> AppLockAnswer.Cancelled
    BiometricPrompt.ERROR_LOCKOUT, BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> AppLockAnswer.LockedOut
    BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL -> AppLockAnswer.NoScreenLock
    else -> AppLockAnswer.Failed
}

/** The real prompts. The queue sits in the Activity's ViewModel store: it survives rotation and ends with the Activity. */
class SystemScreenLockPrompts(private val credentialAsk: CredentialAsk) : ScreenLockPrompts {
    private class Holder(credentialAsk: CredentialAsk) : ViewModel() {
        val prompt = SystemScreenLockPrompt(viewModelScope, credentialAsk)
    }

    override fun create(activity: FragmentActivity, report: (Int, AppLockAnswer) -> Unit): ScreenLockPrompt {
        val factory = viewModelFactory { initializer { Holder(credentialAsk) } }
        val prompt = ViewModelProvider(activity, factory)[Holder::class.java].prompt
        prompt.bind(
            // On 26-27 the library draws an AppCompat dialog, which crashes under our theme.
            library = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) BiometricLibrary(activity, prompt::libraryAnswered) else null,
            credential = PinScreen(activity, prompt::credentialAnswered),
            report = report,
        )
        return prompt
    }
}

private class BiometricLibrary(private val activity: FragmentActivity, onAnswer: (AppLockAnswer) -> Unit) : PromptLibrary {
    private val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onAnswer(AppLockAnswer.Verified)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onAnswer(appLockAnswer(errorCode))
        },
    )

    override fun authenticate(ask: AppLockAsk): Boolean {
        if (activity.supportFragmentManager.isStateSaved) return false
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(AppLockText.prompt(ask))
                // Weak is enough (no key is involved), and Strong with a PIN isn't supported on API 28-29.
                .setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
                .setConfirmationRequired(false)
                .build(),
        )
        return true
    }

    override fun cancel() = prompt.cancelAuthentication()
}

private class PinScreen(private val activity: FragmentActivity, onAnswer: (AppLockAnswer) -> Unit) : CredentialScreen {
    private val launcher = activity.registerForActivityResult(StartActivityForResult()) {
        onAnswer(if (it.resultCode == Activity.RESULT_OK) AppLockAnswer.Verified else AppLockAnswer.Cancelled)
    }

    @Suppress("DEPRECATION") // The library is what replaces it, and this is for where the library can't be used.
    override fun open(ask: AppLockAsk): AppLockAnswer? {
        if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return null
        val intent = activity.getSystemService(KeyguardManager::class.java)
            ?.createConfirmDeviceCredentialIntent(AppLockText.prompt(ask), null) ?: return AppLockAnswer.NoScreenLock
        return try {
            launcher.launch(intent)
            null
        } catch (_: ActivityNotFoundException) {
            AppLockAnswer.Failed
        }
    }
}
