package com.qualityspend.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.lifecycleScope
import com.qualityspend.app.core.auth.AuthManager
import com.qualityspend.app.core.family.FamilyJoinRequests
import com.qualityspend.app.core.images.BankLogoLoader
import com.qualityspend.app.core.push.NotificationIntents
import com.qualityspend.app.core.push.NotificationOpens
import com.qualityspend.app.navigation.AppRoot
import com.qualityspend.app.ui.designsystem.components.LocalBankLogos
import com.qualityspend.app.ui.designsystem.theme.DarkQsColors
import com.qualityspend.app.ui.designsystem.theme.LightQsColors
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/** The only Activity: edge-to-edge, Compose all the way down. */
class MainActivity : ComponentActivity() {

    private val auth: AuthManager by inject()
    private val joinRequests: FamilyJoinRequests by inject()
    private val bankLogos: BankLogoLoader by inject()
    private val notificationOpens: NotificationOpens by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val dark = isSystemInDarkTheme()
            // Status/navigation bar icons follow our theme, not just the system's.
            DisposableEffect(dark) {
                val ground = (if (dark) DarkQsColors else LightQsColors).ground.toArgb()
                val style = if (dark) SystemBarStyle.dark(ground) else SystemBarStyle.light(ground, ground)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            QualitySpendTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalBankLogos provides bankLogos) { AppRoot() }
            }
        }
        handleDeepLink(intent, restored = savedInstanceState != null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleDeepLink(intent)
    }

    /**
     * Family invite links (`https://qualityspend.web.app/join?code=…`) open the Join a family sheet, prefilled; it
     * waits for sign-in if needed. A [restored] Activity (rotation) doesn't reopen it. Firebase email sign-in links
     * come back here too, and so do notification taps (extras `qs.notification.*`).
     */
    private fun handleDeepLink(intent: Intent?, restored: Boolean = false) {
        // A notification tap (or Fix connection): the shell opens its screen once. Not again on a restored Activity
        // or a launch from Recents, which replay the original intent.
        NotificationIntents.route(intent?.extras)?.let { route ->
            if (!restored && intent?.flags?.and(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) notificationOpens.open(route)
            return
        }
        val link = intent?.data?.toString() ?: return
        if (FamilyJoinRequests.isJoinLink(link)) {
            if (!restored) joinRequests.openLink(link)
            return
        }
        lifecycleScope.launch { auth.handleEmailLink(link) }
    }
}
