package com.qualityspend.app.snapshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.qualityspend.app.feature.accounts.NeedsScreenLockDialog
import com.qualityspend.app.feature.accounts.SettingsCard
import com.qualityspend.app.feature.accounts.SignOutConfirmDialog
import com.qualityspend.app.feature.accounts.SignOutTarget
import com.qualityspend.app.feature.accounts.accountsUiState
import com.qualityspend.app.feature.applock.AppLockScreen
import com.qualityspend.app.feature.applock.appLockUiState
import com.qualityspend.app.ui.designsystem.components.QsSnackbarContent
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.display.AppLock
import com.qualityspend.shared.display.AppLockAnswer
import com.qualityspend.shared.display.AppLockAsk
import com.qualityspend.shared.display.AppLockMethod
import com.qualityspend.shared.display.AppLockText
import com.qualityspend.shared.fake.FakeQualitySpendData
import org.junit.Rule
import org.junit.Test

/** App lock (design/app-lock/mobile.md §2): the lock screen's states, its cover, and the switch on Accounts. */
class AppLockSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    private val locked = AppLock.Start.loaded(true).next.auth(true, true, AppLockMethod.Android).next.active()
    private fun after(answer: AppLockAnswer) = locked.ask(AppLockAsk.Unlock).let { it.answered(it.askId, answer).next }

    private fun lock(name: String, lock: AppLock, over: @Composable () -> Unit = {}) {
        for (look in Look.entries) paparazzi.snap(name, look) {
            AppLockScreen(appLockUiState(lock), {})
            over()
        }
    }

    @Composable
    private fun Dialog(content: @Composable () -> Unit) =
        Box(Modifier.fillMaxSize().background(QsTheme.colors.scrim).padding(24.dp), contentAlignment = Alignment.Center) { content() }

    @Test fun locked() = lock("app_lock_locked", locked)
    @Test fun lockout() = lock("app_lock_lockout", after(AppLockAnswer.LockedOut))
    @Test fun failed() = lock("app_lock_failed", after(AppLockAnswer.Failed))
    @Test fun noScreenLock() = lock("app_lock_no_screen_lock", after(AppLockAnswer.NoScreenLock))
    @Test fun signOutConfirm() = lock("app_lock_sign_out_confirm", after(AppLockAnswer.NoScreenLock)) {
        Dialog { SignOutConfirmDialog(SignOutTarget.ThisDevice, {}, inline = true) }
    }
    @Test fun cover() = lock("app_lock_cover", locked.left(0))

    private val data = FakeQualitySpendData()
    private val accounts = accountsUiState(
        Loadable(data.connections), Loadable(data.devices), Loadable(data.rules), Loadable(data.categories), data.now, hideBalances = false,
    )

    @Composable
    private fun Settings(on: Boolean) = Column(Modifier.padding(16.dp)) { SettingsCard(accounts, {}, {}, {}, {}, appLock = on) }

    @Test fun accountsOn() {
        for (look in Look.entries) paparazzi.snap("accounts_app_lock_on", look) { Settings(on = true) }
    }

    @Test fun switchError() {
        for (look in Look.entries) paparazzi.snap("accounts_app_lock_error", look) {
            Settings(on = false)
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { QsSnackbarContent(AppLockText.switchFailed(AppLockAsk.TurnOn)) }
        }
    }

    @Test fun needsScreenLock() {
        for (look in Look.entries) paparazzi.snap("app_lock_needs_screen_lock_dialog", look) {
            Settings(on = false)
            Dialog { NeedsScreenLockDialog({}, {}, inline = true) }
        }
    }
}
