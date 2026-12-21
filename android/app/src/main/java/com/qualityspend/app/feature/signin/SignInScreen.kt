package com.qualityspend.app.feature.signin

import com.qualityspend.app.R
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.core.auth.SignInMethod
import com.qualityspend.app.ui.designsystem.components.IconTile
import com.qualityspend.app.ui.designsystem.components.QsBottomSheet
import com.qualityspend.app.ui.designsystem.components.QsInkButton
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.components.InfoNote
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import org.koin.compose.viewmodel.koinViewModel

/** Stateful entry point: wires the ViewModel. */
@Composable
fun SignInRoute(signedOutMessage: String?, vm: SignInViewModel = koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val activity = LocalContext.current as? Activity
    LaunchedEffect(signedOutMessage) { vm.showSignedOutMessage(signedOutMessage) }
    SignInScreen(
        state = state,
        onApple = { activity?.let(vm::signInWithApple) },
        onGoogle = { activity?.let(vm::signInWithGoogle) },
        onAction = vm::onAction,
    )
    val context = LocalContext.current
    val onSheetAction: (SignInAction) -> Unit = { action ->
        if (action == SignInAction.OpenEmailApp) openEmailApp(context) else vm.onAction(action)
    }
    state.email?.let { EmailSignInSheet(it, onSheetAction) }
    state.dev?.let { DevSignInSheet(it, busy = state.busy == SignInMethod.Dev, onAction = vm::onAction) }
}

/** m-signin. Stateless: previews and Paparazzi render this directly. */
@Composable
fun SignInScreen(
    state: SignInUiState,
    onApple: () -> Unit,
    onGoogle: () -> Unit,
    onAction: (SignInAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = QsTheme.colors
    // Brand block at the top, sign-in buttons at the bottom; scrolls when the font is large.
    BoxWithConstraints(modifier.fillMaxSize().background(c.ground).safeDrawingPadding()) {
        val minHeight = maxHeight
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(
                Modifier
                    .heightIn(min = minHeight)
                    .padding(horizontal = 24.dp, vertical = 40.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.padding(top = 56.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    LogoTile()
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("QualitySpend", style = QsTheme.type.brand, color = c.ink, modifier = Modifier.semantics { heading() })
                        Text(
                            stringResource(R.string.signin_tagline),
                            style = QsTheme.type.lead,
                            color = c.muted,
                        )
                    }
                }
                Column { SignInButtons(state, onApple, onGoogle, onAction) }
            }
        }
    }
}

@Composable
private fun ColumnScope.SignInButtons(
    state: SignInUiState,
    onApple: () -> Unit,
    onGoogle: () -> Unit,
    onAction: (SignInAction) -> Unit,
) {
    val c = QsTheme.colors
    val idle = state.busy == null
    if (state.message != null) {
        // Information, not an error: plain note, announced politely.
        Row(
            Modifier.fillMaxWidth().padding(bottom = 16.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(QsIcons.SignOut, contentDescription = null, tint = c.ink, modifier = Modifier.padding(top = 1.dp).size(18.dp))
            Text(state.message, style = QsTheme.type.small, color = c.ink)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Apple's and Google's official marks, from their sign-in kits (res/drawable*/logo_*; never redrawn).
        QsInkButton(
            stringResource(R.string.signin_apple), onApple, Modifier.fillMaxWidth(), icon = ImageVector.vectorResource(R.drawable.logo_apple),
            enabled = idle || state.busy == SignInMethod.Apple, loading = state.busy == SignInMethod.Apple,
        )
        QsSecondaryButton(
            stringResource(R.string.signin_google), onGoogle, Modifier.fillMaxWidth(), size = QsButtonSize.Large,
            logo = painterResource(R.drawable.logo_google),
            enabled = idle || state.busy == SignInMethod.Google, loading = state.busy == SignInMethod.Google,
        )
        QsSecondaryButton(
            stringResource(R.string.signin_email), { onAction(SignInAction.OpenEmail) }, Modifier.fillMaxWidth(),
            size = QsButtonSize.Large, enabled = idle, icon = QsIcons.Mail,
        )
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(QsIcons.Devices, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.signin_same_account), style = QsTheme.type.label, color = c.ink)
    }
    val legal = com.qualityspend.shared.core.Legal
    if (legal.showAgreement) {
        val uris = LocalUriHandler.current
        Text(
            stringResource(R.string.signin_terms),
            style = QsTheme.type.caption,
            color = c.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        )
        // Two links of their own (not spans in the sentence), so each gets a 48dp target and a TalkBack stop.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            QsTextButton(stringResource(R.string.signin_terms_link), { legal.termsUrl?.let(uris::openUri) })
            QsTextButton(stringResource(R.string.signin_privacy_link), { legal.privacyUrl?.let(uris::openUri) })
        }
    }
    if (state.showDevOption) {
        QsTextButton(
            stringResource(R.string.signin_dev),
            { onAction(SignInAction.OpenDev) },
            Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp),
            enabled = idle,
        )
    }
}

/** Opens the default email app's inbox (not a compose screen). */
private fun openEmailApp(context: Context) {
    val intent = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // No email app: nothing sensible to open; the sheet still explains what to do.
    }
}

/** The app mark: ink tile with the pie glyph (same as web). */
@Composable
fun LogoTile(size: Dp = 56.dp) {
    val c = QsTheme.colors
    IconTile(size = size, shape = QsTheme.shapes.card, background = c.inverse, border = null) {
        Icon(QsIcons.Budgets, contentDescription = null, tint = c.onInverse, modifier = Modifier.size(size * 30 / 56))
    }
}

@Composable
private fun EmailSignInSheet(state: EmailSheetState, onAction: (SignInAction) -> Unit) {
    QsBottomSheet(
        title = if (state.sentTo == null) stringResource(R.string.signin_email) else stringResource(R.string.signin_check_email),
        onDismiss = { onAction(SignInAction.DismissEmail) },
    ) { EmailSheetBody(state, onAction) }
}

@Composable
fun EmailSheetBody(state: EmailSheetState, onAction: (SignInAction) -> Unit) {
    val c = QsTheme.colors
    if (state.sentTo == null) {
        Text(stringResource(R.string.signin_email_intro), style = QsTheme.type.small, color = c.muted)
        QsTextField(
            value = state.address,
            onValueChange = { onAction(SignInAction.EmailChanged(it)) },
            label = stringResource(R.string.signin_email_label),
            placeholder = "you@example.com",
            error = state.error,
            imeAction = ImeAction.Send,
            onImeAction = { onAction(SignInAction.SendEmailLink) },
            keyboardType = KeyboardType.Email,
            capitalization = KeyboardCapitalization.None,
            autoCorrect = false,
            contentType = ContentType.EmailAddress,
        )
        QsPrimaryButton(
            stringResource(R.string.signin_send_link), { onAction(SignInAction.SendEmailLink) }, Modifier.fillMaxWidth(),
            enabled = state.canSend || state.sending, loading = state.sending, loadingText = stringResource(R.string.signin_sending),
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.signin_sent, state.sentTo.orEmpty()),
                style = QsTheme.type.body,
                color = c.ink,
            )
            InfoNote(stringResource(R.string.signin_link_note), QsIcons.Clock)
            if (state.error != null) InfoNote(state.error, QsIcons.Warning)
        }
        QsPrimaryButton(stringResource(R.string.signin_open_email_app), { onAction(SignInAction.OpenEmailApp) }, Modifier.fillMaxWidth(), icon = QsIcons.Mail)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            val wait = state.resendInSeconds
            QsTextButton(
                if (wait > 0) stringResource(R.string.signin_resend_in, wait) else if (state.sending) stringResource(R.string.signin_sending) else stringResource(R.string.signin_resend),
                { onAction(SignInAction.ResendEmailLink) },
                enabled = wait == 0 && !state.sending,
                // The countdown is information: readable muted text while waiting, accent once it can be tapped.
                mutedWhenDisabled = true,
            )
            QsTextButton(stringResource(R.string.signin_different_email), { onAction(SignInAction.OpenEmail) }, muted = true)
        }
    }
}

@Composable
private fun DevSignInSheet(state: DevSheetState, busy: Boolean, onAction: (SignInAction) -> Unit) {
    QsBottomSheet(
        title = stringResource(R.string.signin_dev),
        subtitle = stringResource(R.string.signin_dev_subtitle),
        onDismiss = { onAction(SignInAction.DismissDev) },
    ) { DevSheetBody(state, busy, onAction) }
}

@Composable
fun DevSheetBody(state: DevSheetState, busy: Boolean, onAction: (SignInAction) -> Unit) {
    QsTextField(
        state.name, { onAction(SignInAction.DevNameChanged(it)) }, label = stringResource(R.string.signin_dev_user), placeholder = "matt",
        capitalization = KeyboardCapitalization.None, autoCorrect = false, imeAction = ImeAction.Next,
    )
    QsTextField(
        state.serverUrl, { onAction(SignInAction.DevUrlChanged(it)) }, label = stringResource(R.string.signin_dev_server),
        placeholder = "http://10.0.2.2:8080",
        keyboardType = KeyboardType.Uri, capitalization = KeyboardCapitalization.None, autoCorrect = false,
    )
    InfoNote(stringResource(R.string.signin_dev_note, state.name.ifBlank { "matt" }), QsIcons.Devices)
    QsPrimaryButton(stringResource(R.string.signin_continue), { onAction(SignInAction.ContinueAsDev) }, Modifier.fillMaxWidth(), loading = busy)
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun SignInPreview() {
    QualitySpendTheme { SignInScreen(SignInUiState(showDevOption = true), {}, {}, {}) }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SignInDarkPreview() {
    QualitySpendTheme(darkTheme = true) { SignInScreen(SignInUiState(message = "This device was signed out. Sign in again."), {}, {}, {}) }
}
