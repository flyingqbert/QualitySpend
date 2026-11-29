package com.qualityspend.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.lifecycleScope
import com.qualityspend.app.core.auth.AuthManager
import com.qualityspend.app.navigation.AppRoot
import com.qualityspend.app.ui.designsystem.theme.DarkQsColors
import com.qualityspend.app.ui.designsystem.theme.LightQsColors
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/** The only Activity: edge-to-edge, Compose all the way down. */
class MainActivity : ComponentActivity() {

    private val auth: AuthManager by inject()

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
            QualitySpendTheme(darkTheme = dark) { AppRoot() }
        }
        handleDeepLink(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleDeepLink(intent)
    }

    /** Firebase email sign-in links come back here. */
    private fun handleDeepLink(intent: Intent?) {
        val link = intent?.data?.toString() ?: return
        lifecycleScope.launch { auth.handleEmailLink(link) }
    }
}
