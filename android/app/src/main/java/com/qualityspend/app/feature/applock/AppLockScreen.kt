package com.qualityspend.app.feature.applock

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.core.applock.AppLockController
import com.qualityspend.app.core.applock.openScreenLockSettings
import com.qualityspend.app.core.auth.SignOutThisDevice
import com.qualityspend.app.di.AppScope
import com.qualityspend.app.feature.accounts.AccountsAction
import com.qualityspend.app.feature.accounts.SignOutConfirmDialog
import com.qualityspend.app.feature.accounts.SignOutTarget
import com.qualityspend.app.ui.designsystem.components.InfoNote
import com.qualityspend.app.ui.designsystem.components.LogoTile
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.display.AppLock
import com.qualityspend.shared.display.AppLockAnswer
import com.qualityspend.shared.display.AppLockMethod
import com.qualityspend.shared.display.AppLockText
import com.qualityspend.shared.display.AppLockView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** [locked] false: only the cover, the same screen without its words and button, so nothing jumps when it locks. */
data class AppLockUiState(val locked: Boolean, val note: String? = null, val noScreenLock: Boolean = false)

fun appLockUiState(lock: AppLock): AppLockUiState = if (lock.view != AppLockView.Locked) AppLockUiState(locked = false) else AppLockUiState(
    locked = true,
    note = AppLockText.note(lock.note, AppLockMethod.Android),
    noScreenLock = lock.note == AppLockAnswer.NoScreenLock,
)

sealed interface AppLockAction {
    data object Unlock : AppLockAction
    data object OpenSettings : AppLockAction
    data object SignOut : AppLockAction
}

/** The lock's own view in MainActivity, over the hidden app. Signing out asks first, over the lock (frame R). */
@Composable
fun AppLockRoute(
    lock: AppLockController = koinInject(),
    signOut: SignOutThisDevice = koinInject(),
    scope: CoroutineScope = koinInject(AppScope),
) {
    val state by lock.state.collectAsStateWithLifecycle()
    val ui = appLockUiState(state)
    val context = LocalContext.current
    var confirming by rememberSaveable { mutableStateOf(false) }
    // A screen lock was set, or the server signed this device out: the question is gone too.
    LaunchedEffect(ui.noScreenLock) { if (!ui.noScreenLock) confirming = false }
    AppLockScreen(ui, onAction = {
        when (it) {
            AppLockAction.Unlock -> lock.unlock()
            AppLockAction.OpenSettings -> openScreenLockSettings(context)
            AppLockAction.SignOut -> confirming = true
        }
    })
    if (confirming && ui.noScreenLock) {
        SignOutConfirmDialog(SignOutTarget.ThisDevice, {
            confirming = false
            // The app's scope: this view goes away with the session.
            if (it == AccountsAction.ConfirmSignOut) scope.launch { signOut.signOutThisDevice() }
        })
    }
}

/** Sign in's layout (design/app-lock/mobile.md §2.2). Stateless: previews and Paparazzi render this directly. */
@Composable
fun AppLockScreen(state: AppLockUiState, onAction: (AppLockAction) -> Unit, modifier: Modifier = Modifier) {
    val c = QsTheme.colors
    BoxWithConstraints(
        modifier.fillMaxSize().background(c.ground)
            .then(if (state.locked) Modifier.semantics { paneTitle = AppLockText.SPOKEN } else Modifier)
            .safeDrawingPadding(),
    ) {
        val minHeight = maxHeight
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(
                Modifier.heightIn(min = minHeight).padding(horizontal = 24.dp, vertical = 40.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.padding(top = 56.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    LogoTile()
                    // One stop that repeats the window's title (MainActivity), so TalkBack skips it and starts on Unlock.
                    Column(
                        if (state.locked) Modifier.clearAndSetSemantics { contentDescription = AppLockText.SPOKEN; heading() } else Modifier,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(AppLockText.APP_NAME, style = QsTheme.type.brand, color = c.ink)
                        if (state.locked) Text(AppLockText.LOCKED, style = QsTheme.type.lead, color = c.muted)
                    }
                }
                if (state.locked) Column(Modifier.fillMaxWidth().semantics { isTraversalGroup = true }, horizontalAlignment = Alignment.CenterHorizontally) {
                    state.note?.let {
                        InfoNote(
                            it, QsIcons.Info,
                            Modifier.fillMaxWidth().padding(bottom = 16.dp).semantics(mergeDescendants = true) {
                                liveRegion = LiveRegionMode.Polite
                                // After the button when a prompt has just closed: the note is announced, and Unlock comes first.
                                if (!state.noScreenLock) traversalIndex = 1f
                            },
                        )
                    }
                    if (state.noScreenLock) {
                        QsPrimaryButton(AppLockText.OPEN_SETTINGS, { onAction(AppLockAction.OpenSettings) }, Modifier.fillMaxWidth())
                        QsTextButton(AppLockText.SIGN_OUT, { onAction(AppLockAction.SignOut) }, Modifier.padding(top = 8.dp))
                    } else {
                        QsPrimaryButton(AppLockText.UNLOCK, { onAction(AppLockAction.Unlock) }, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun AppLockPreview() {
    QualitySpendTheme { AppLockScreen(AppLockUiState(locked = true), {}) }
}
