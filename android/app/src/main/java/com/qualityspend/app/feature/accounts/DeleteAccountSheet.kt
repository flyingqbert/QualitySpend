package com.qualityspend.app.feature.accounts

import com.qualityspend.app.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/** Last on the screen, in its own card so it isn't hit while reaching for "Sign out of this device". */
@Composable
internal fun DeleteAccountCard(onOpen: () -> Unit) {
    QsListCard(Modifier.padding(top = 12.dp)) {
        NavigationRow(stringResource(R.string.accounts_delete_account), onOpen, icon = QsIcons.Trash, showChevron = false, destructive = true)
    }
}

/**
 * Delete account: what goes, that it can't be undone, one danger-colored button.
 * [asSheet] = false renders it inline for snapshots.
 */
@Composable
fun DeleteAccountSheet(form: DeleteAccountForm, onAction: (AccountsAction) -> Unit, asSheet: Boolean = true) {
    val c = QsTheme.colors
    FeatureSheet(
        title = stringResource(R.string.accounts_delete_title),
        onDismiss = { onAction(AccountsAction.CloseDeleteAccount) },
        asSheet = asSheet,
        footer = {
            QsPrimaryButton(
                stringResource(R.string.accounts_delete_confirm),
                { onAction(AccountsAction.ConfirmDeleteAccount) },
                Modifier.fillMaxWidth(),
                icon = QsIcons.Trash,
                loading = form.deleting,
                loadingText = stringResource(R.string.accounts_delete_loading),
                size = QsButtonSize.Medium,
                destructive = true,
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val body = when {
                form.memberOf.isNullOrEmpty().not() -> stringResource(R.string.family_delete_body_member, form.memberOf!!)
                form.memberOf != null -> stringResource(R.string.family_delete_body_member_generic)
                form.deletesFamilyData -> stringResource(R.string.family_delete_body_owner)
                else -> stringResource(R.string.accounts_delete_body)
            }
            Text(body, style = QsTheme.type.small, color = c.ink)
            Text(stringResource(R.string.accounts_delete_after), style = QsTheme.type.small, color = c.muted)
        }
    }
}
