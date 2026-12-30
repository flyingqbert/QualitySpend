package com.qualityspend.app.feature.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.categories.CategoryPickerList
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.NewCategorySheet
import com.qualityspend.app.feature.common.NewLabelSheet
import com.qualityspend.app.ui.designsystem.components.NavigationRow
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.components.rememberQsHaptics
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.shared.display.BulkDisplay
import com.qualityspend.shared.repo.BulkChange

/** What's open over the list while selecting. A tap on a category or label applies it to every ticked row at once. */
@Composable
fun BulkSheetContent(state: TransactionsUiState, sheet: BulkSheet, onAction: (TransactionsAction) -> Unit, asSheet: Boolean = true) {
    val close = { onAction(TransactionsAction.CloseBulkSheet) }
    val haptics = rememberQsHaptics()
    val apply = { change: BulkChange ->
        haptics.tick()
        onAction(TransactionsAction.ApplyBulk(change))
    }
    when (sheet) {
        BulkSheet.Category -> FeatureSheet(
            title = BulkDisplay.SET_CATEGORY,
            subtitle = state.selecting?.categorySubtitle,
            onDismiss = close,
            asSheet = asSheet,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                CategoryPickerList(
                    options = state.bulkCategories,
                    onPick = { o -> o.id?.let { apply(BulkChange.SetCategory(it)) } },
                    onNewCategory = { onAction(TransactionsAction.OpenBulkSheet(BulkSheet.NewCategory())) },
                )
            }
        }
        BulkSheet.Labels -> LabelsSheet(state, apply, onNew = { onAction(TransactionsAction.OpenBulkSheet(BulkSheet.NewLabel())) }, close, asSheet)
        is BulkSheet.NewCategory -> NewCategorySheet(
            sheet.form,
            onChange = { onAction(TransactionsAction.EditNewCategory(it)) },
            onSave = { onAction(TransactionsAction.SaveNewCategory) },
            onDismiss = close,
            onUseExisting = { apply(BulkChange.SetCategory(it)) },
            asSheet = asSheet,
        )
        is BulkSheet.NewLabel -> NewLabelSheet(
            sheet.text,
            onText = { onAction(TransactionsAction.NewLabelText(it)) },
            onSave = { onAction(TransactionsAction.SaveNewLabel) },
            onDismiss = close,
            asSheet = asSheet,
            saving = sheet.saving,
        )
    }
}

/** Labels to add, then the ones the ticked rows carry, to remove. One label can be in both, so each row says which it is. */
@Composable
private fun LabelsSheet(state: TransactionsUiState, apply: (BulkChange) -> Unit, onNew: () -> Unit, onDismiss: () -> Unit, asSheet: Boolean) {
    val view = state.selecting
    FeatureSheet(title = BulkDisplay.LABELS, subtitle = view?.labelsSubtitle, onDismiss = onDismiss, asSheet = asSheet) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader(BulkDisplay.ADD_LABEL)
            QsListCard {
                view?.addLabels.orEmpty().forEach { l ->
                    NavigationRow(
                        l.name, { apply(BulkChange.AddLabel(l.id)) }, icon = QsIcons.Tag, showChevron = false,
                        accessibilityLabel = BulkDisplay.addLabelSpoken(l.name),
                    )
                    QsDivider()
                }
                NavigationRow(stringResource(R.string.detail_new_label), onNew, icon = QsIcons.Plus, showChevron = false)
            }
            val remove = view?.removeLabels.orEmpty()
            if (remove.isNotEmpty()) {
                SectionHeader(BulkDisplay.REMOVE_LABEL)
                QsListCard(remove) { l ->
                    NavigationRow(
                        l.name, { apply(BulkChange.RemoveLabel(l.id)) }, icon = QsIcons.Close, showChevron = false,
                        accessibilityLabel = BulkDisplay.removeLabelSpoken(l.name),
                    )
                }
            }
        }
    }
}
