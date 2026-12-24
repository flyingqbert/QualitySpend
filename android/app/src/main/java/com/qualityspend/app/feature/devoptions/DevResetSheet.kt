package com.qualityspend.app.feature.devoptions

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
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsLabeledSwitch
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/** Debug builds only (Developer options): start over from a clean sync. */
@Composable
internal fun DevToolsSection(onOpen: () -> Unit) {
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionHeader(stringResource(R.string.accounts_debug_build))
        QsSecondaryButton(stringResource(R.string.accounts_dev_reset_open), onOpen, Modifier.fillMaxWidth(), icon = QsIcons.Trash)
        HelperText(stringResource(R.string.accounts_dev_reset_help))
    }
}

/** The reset's choices; [running] while the server deletes and re-syncs. */
data class DevResetForm(val removeRules: Boolean = false, val removeLabels: Boolean = false, val running: Boolean = false)

/**
 * Debug builds only: delete every transaction (optionally every rule and label) and re-sync.
 * [asSheet] = false renders the inside inline for snapshots.
 */
@Composable
fun DevResetSheet(form: DevResetForm, onAction: (DevOptionsAction) -> Unit, asSheet: Boolean = true) {
    val c = QsTheme.colors
    FeatureSheet(
        title = stringResource(R.string.accounts_dev_reset_title),
        onDismiss = { onAction(DevOptionsAction.CloseDevReset) },
        subtitle = stringResource(R.string.accounts_dev_reset_subtitle),
        asSheet = asSheet,
        footer = {
            QsPrimaryButton(
                stringResource(R.string.accounts_dev_reset_confirm),
                { onAction(DevOptionsAction.ConfirmDevReset) },
                Modifier.fillMaxWidth(),
                icon = QsIcons.Trash,
                loading = form.running,
                loadingText = stringResource(R.string.accounts_dev_reset_loading),
                size = QsButtonSize.Medium,
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.accounts_dev_reset_body),
                style = QsTheme.type.small,
                color = c.ink,
            )
            QsListCard {
                QsLabeledSwitch(
                    label = stringResource(R.string.accounts_dev_reset_rules),
                    checked = form.removeRules,
                    onCheckedChange = { onAction(DevOptionsAction.EditDevReset(form.copy(removeRules = it))) },
                    description = stringResource(R.string.accounts_dev_reset_rules_desc),
                    enabled = !form.running,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
                QsDivider()
                QsLabeledSwitch(
                    label = stringResource(R.string.accounts_dev_reset_labels),
                    checked = form.removeLabels,
                    onCheckedChange = { onAction(DevOptionsAction.EditDevReset(form.copy(removeLabels = it))) },
                    description = stringResource(R.string.accounts_dev_reset_labels_desc),
                    enabled = !form.running,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
        }
    }
}
