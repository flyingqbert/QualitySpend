package com.qualityspend.app.snapshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.qualityspend.app.feature.signin.DevSheetBody
import com.qualityspend.app.feature.signin.DevSheetState
import com.qualityspend.app.feature.signin.EmailSheetBody
import com.qualityspend.app.feature.signin.EmailSheetState
import com.qualityspend.app.feature.signin.SignInScreen
import com.qualityspend.app.feature.signin.SignInUiState
import com.qualityspend.app.ui.designsystem.components.QsSheetContent
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import org.junit.Rule
import org.junit.Test

class SignInSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    @Test fun signIn() {
        for (look in Look.entries) {
            paparazzi.snap("signin", look) { SignInScreen(SignInUiState(showDevOption = true), {}, {}, {}) }
        }
    }

    @Test fun notInvited() = paparazzi.snap("signin_not_invited") {
        SignInScreen(SignInUiState(message = com.qualityspend.shared.core.AppError.NotInvited.message), {}, {}, {})
    }

    @Test fun signedOutElsewhere() = paparazzi.snap("signin_signed_out_message") {
        SignInScreen(SignInUiState(message = "This device was signed out. Sign in again."), {}, {}, {})
    }

    @Test fun emailSheet() {
        for (look in Look.entries) {
            paparazzi.snap("signin_email_sheet", look) { Sheet("Continue with email") { EmailSheetBody(EmailSheetState("matt@example.com"), {}) } }
            paparazzi.snap("signin_email_sent", look) {
                Sheet("Check your email") {
                    EmailSheetBody(EmailSheetState("matt@example.com", sentTo = "matt@example.com", resendInSeconds = 24), {})
                }
            }
        }
    }

    @Test fun devSheet() {
        for (look in listOf(Look.Light, Look.LargeFont)) {
            paparazzi.snap("signin_dev_sheet", look) {
                Sheet("Continue as dev user") { DevSheetBody(DevSheetState(serverUrl = "http://10.0.2.2:8080"), busy = false, onAction = {}) }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun Sheet(title: String, body: @androidx.compose.runtime.Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
        Column(Modifier.fillMaxSize().background(QsTheme.colors.scrim)) {
            Column(Modifier.weight(1f)) {}
            QsSheetContent(title = title, onClose = {}, content = body)
        }
    }
}
