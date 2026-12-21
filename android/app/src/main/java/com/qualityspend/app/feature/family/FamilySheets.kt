package com.qualityspend.app.feature.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.asString
import com.qualityspend.app.ui.designsystem.components.FieldError
import com.qualityspend.app.ui.designsystem.components.FieldLabel
import com.qualityspend.app.ui.designsystem.components.QrCodeImage
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTextField
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.shared.display.InviteCodes

/** TalkBack reads a code one character at a time ("K 7 M P 2 Q X R"), not as a word. */
private fun spelled(code: String) = code.filter { it != '-' }.toList().joinToString(" ")

/**
 * Invite someone: their email, then the code (large), its QR (the join link) and Share. The code is shown only here,
 * once; inviting the same email again makes a new one. [asSheet] = false renders it inline for snapshots.
 */
@Composable
fun InviteSheet(
    form: InviteForm,
    onAction: (FamilyAction) -> Unit,
    onShare: (CreatedInviteModel) -> Unit,
    asSheet: Boolean = true,
) {
    val created = form.created
    FeatureSheet(
        title = stringResource(if (created == null) R.string.family_invite_title else R.string.family_invite_ready_title),
        subtitle = created?.let { stringResource(R.string.family_invite_ready_subtitle, it.email) },
        onDismiss = { onAction(FamilyAction.CloseInvite) },
        asSheet = asSheet,
        footer = {
            if (created == null) {
                QsPrimaryButton(
                    stringResource(R.string.family_invite_create), { onAction(FamilyAction.CreateInvite) }, Modifier.fillMaxWidth(),
                    loading = form.creating, loadingText = stringResource(R.string.family_invite_creating), size = QsButtonSize.Medium,
                )
            } else {
                QsPrimaryButton(stringResource(R.string.family_invite_share), { onShare(created) }, Modifier.fillMaxWidth(), icon = QsIcons.Share, size = QsButtonSize.Medium)
                QsSecondaryButton(stringResource(R.string.family_invite_done), { onAction(FamilyAction.CloseInvite) }, Modifier.fillMaxWidth())
            }
        },
    ) {
        val c = QsTheme.colors
        if (created == null) {
            Text(stringResource(R.string.family_invite_body), style = QsTheme.type.small, color = c.muted)
            QsTextField(
                value = form.email,
                onValueChange = { onAction(FamilyAction.EditInviteEmail(it)) },
                label = stringResource(R.string.family_invite_email),
                placeholder = stringResource(R.string.family_invite_email_placeholder),
                error = form.error?.asString(),
                keyboardType = KeyboardType.Email,
                contentType = ContentType.EmailAddress,
                capitalization = KeyboardCapitalization.None,
                autoCorrect = false,
                imeAction = ImeAction.Done,
                onImeAction = { onAction(FamilyAction.CreateInvite) },
                autoFocus = true,
            )
        } else {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val codeA11y = stringResource(R.string.family_invite_code_a11y, spelled(created.code))
                Column(
                    Modifier.clearAndSetSemantics { contentDescription = codeA11y },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    FieldLabel(stringResource(R.string.family_invite_code_label))
                    Text(created.code, style = QsTheme.type.heroAmount.copy(letterSpacing = 0.08.em), color = c.ink, textAlign = TextAlign.Center)
                }
                QrCodeImage(created.joinUrl, stringResource(R.string.family_invite_qr_a11y))
                Text(created.expiry, style = QsTheme.type.captionMedium, color = c.ink)
                Text(stringResource(R.string.family_invite_how), style = QsTheme.type.caption, color = c.muted, textAlign = TextAlign.Center)
            }
        }
    }
}

/**
 * Join a family (the shell's sheet): type the code (formatted as you type) or scan the QR, then confirm that this
 * account's data is replaced. [onScan] opens Google's code scanner. [asSheet] = false renders it inline for snapshots.
 */
@Composable
fun JoinFamilySheet(
    state: JoinFamilyUiState,
    onAction: (JoinFamilyAction) -> Unit,
    onScan: () -> Unit,
    asSheet: Boolean = true,
) {
    val c = QsTheme.colors
    val confirm = state.step == JoinStep.Confirm
    FeatureSheet(
        title = stringResource(if (confirm) R.string.family_join_confirm_title else R.string.family_join_title),
        subtitle = if (confirm) stringResource(R.string.family_join_confirm_code, state.code) else null,
        onDismiss = { onAction(JoinFamilyAction.Close) },
        asSheet = asSheet,
        footer = {
            if (confirm) {
                state.error?.let { FieldError(it.asString(), Modifier.padding(bottom = 6.dp)) }
                QsPrimaryButton(
                    stringResource(R.string.family_join_confirm), { onAction(JoinFamilyAction.Join) }, Modifier.fillMaxWidth(),
                    loading = state.joining, loadingText = stringResource(R.string.family_join_joining), size = QsButtonSize.Medium,
                )
                QsTextButton(stringResource(R.string.family_join_back), { onAction(JoinFamilyAction.Back) }, Modifier.fillMaxWidth(), muted = true, enabled = !state.joining)
            } else {
                QsPrimaryButton(
                    stringResource(R.string.family_join_continue), { onAction(JoinFamilyAction.Continue) }, Modifier.fillMaxWidth(),
                    enabled = state.codeComplete, size = QsButtonSize.Medium,
                )
                QsSecondaryButton(stringResource(R.string.family_join_scan), onScan, Modifier.fillMaxWidth(), icon = QsIcons.QrCode)
            }
        },
    ) {
        if (confirm) {
            Text(stringResource(R.string.family_join_confirm_body), style = QsTheme.type.small, color = c.ink)
        } else {
            Text(stringResource(R.string.family_join_body), style = QsTheme.type.small, color = c.muted)
            QsTextField(
                value = state.code,
                onValueChange = { onAction(JoinFamilyAction.EditCode(it)) },
                clean = InviteCodes::typed,
                label = stringResource(R.string.family_join_code),
                placeholder = "ABCD-EFGH",
                error = state.error?.asString(),
                keyboardType = KeyboardType.Ascii,
                capitalization = KeyboardCapitalization.Characters,
                autoCorrect = false,
                imeAction = ImeAction.Done,
                onImeAction = { onAction(JoinFamilyAction.Continue) },
                // Typing is the point of this step, unless a link already filled it in.
                autoFocus = state.code.isEmpty(),
            )
        }
    }
}
