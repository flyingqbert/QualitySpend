package com.qualityspend.app

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.ViewCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import com.qualityspend.app.core.applock.AppLockController
import com.qualityspend.app.core.applock.AppLockHost
import com.qualityspend.app.core.applock.AppLockWindows
import com.qualityspend.app.core.applock.LocalAppLockWindows
import com.qualityspend.app.core.applock.ScreenLockPrompt
import com.qualityspend.app.core.applock.ScreenLockPrompts
import com.qualityspend.app.core.auth.AuthManager
import com.qualityspend.app.core.family.FamilyJoinRequests
import com.qualityspend.app.core.images.BankLogoLoader
import com.qualityspend.app.core.push.NotificationIntents
import com.qualityspend.app.core.push.NotificationOpens
import com.qualityspend.app.feature.applock.AppLockRoute
import com.qualityspend.app.navigation.AppRoot
import com.qualityspend.app.ui.designsystem.components.LocalBankLogos
import com.qualityspend.app.ui.designsystem.theme.DarkQsColors
import com.qualityspend.app.ui.designsystem.theme.LightQsColors
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.display.AppLock
import com.qualityspend.shared.display.AppLockAsk
import com.qualityspend.shared.display.AppLockText
import com.qualityspend.shared.display.AppLockView
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * The only Activity: edge-to-edge, Compose all the way down. Two ComposeViews: the app, and App lock's screen over it
 * (design/app-lock/mobile.md §6.2). A FragmentActivity because the system prompt's library needs one.
 */
class MainActivity : FragmentActivity(), AppLockHost {

    private val auth: AuthManager by inject()
    private val joinRequests: FamilyJoinRequests by inject()
    private val bankLogos: BankLogoLoader by inject()
    private val notificationOpens: NotificationOpens by inject()
    private val lock: AppLockController by inject()
    private val prompts: ScreenLockPrompts by inject()

    private lateinit var appView: ComposeView
    private lateinit var lockView: ComposeView
    private lateinit var lockWindows: AppLockWindows
    private lateinit var prompt: ScreenLockPrompt
    private var recentsHidden: Boolean? = null

    /** Back on the lock screen leaves the app. An overlay handler, so it wins over the hidden screens' own. */
    private val lockBack = object : NavigationEventHandler<NavigationEventInfo>(NavigationEventInfo.None, isBackEnabled = false) {
        override fun onBackCompleted() {
            moveTaskToBack(true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        prompt = prompts.create(this, lock::answered)
        navigationEventDispatcher.addHandler(lockBack, NavigationEventDispatcher.PRIORITY_OVERLAY)
        appView = ComposeView(this).apply { id = R.id.app_content }
        lockView = ComposeView(this).apply { id = R.id.app_lock }
        lockWindows = AppLockWindows(appView)
        lock.attach(this)
        appView.setContent {
            val dark = isSystemInDarkTheme()
            // Status/navigation bar icons follow our theme, not just the system's.
            DisposableEffect(dark) {
                val ground = (if (dark) DarkQsColors else LightQsColors).ground.toArgb()
                val style = if (dark) SystemBarStyle.dark(ground) else SystemBarStyle.light(ground, ground)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            QualitySpendTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalBankLogos provides bankLogos, LocalAppLockWindows provides lockWindows) { AppRoot() }
            }
        }
        lockView.setContent { QualitySpendTheme { AppLockRoute() } }
        setContentView(FrameLayout(this).apply {
            addView(appView)
            addView(lockView)
        })
        handleDeepLink(intent, restored = savedInstanceState != null)
    }

    override fun onDestroy() {
        lock.detach(this)
        super.onDestroy()
    }

    override fun render(lock: AppLock) {
        val locked = lock.view == AppLockView.Locked
        lockWindows.render(lock)
        lockView.visibility = if (locked || lock.view == AppLockView.Covered) View.VISIBLE else View.GONE
        lockBack.isBackEnabled = locked
        // TalkBack skips what repeats the window's title, so it lands on Unlock when the system prompt closes.
        val name = if (locked) AppLockText.SPOKEN else getString(R.string.app_name)
        if (title?.toString() != name) title = name
        hideFromRecents(lock.on == true)
    }

    override fun showPrompt(askId: Int, ask: AppLockAsk) = prompt.show(askId, ask)

    /** The app switcher shows no picture of the app. Before API 33 that also blocks screenshots. */
    private fun hideFromRecents(hide: Boolean) {
        if (recentsHidden == hide) return
        recentsHidden = hide
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(!hide)
        } else {
            window.setFlags(if (hide) WindowManager.LayoutParams.FLAG_SECURE else 0, WindowManager.LayoutParams.FLAG_SECURE)
        }
        // TalkBack: named only with App lock on, so that unlocking announces the app and moves into it.
        ViewCompat.setAccessibilityPaneTitle(appView, if (hide) getString(R.string.app_name) else null)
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
