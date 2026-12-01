package com.qualityspend.app.feature.categories

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.FeatureSheet
import com.qualityspend.app.feature.common.MessageEffect
import com.qualityspend.app.feature.common.FeatureIcons
import com.qualityspend.app.feature.common.asString
import com.qualityspend.app.ui.designsystem.components.ErrorState
import com.qualityspend.app.ui.designsystem.components.HelperText
import com.qualityspend.app.ui.designsystem.components.InfoNote
import com.qualityspend.app.ui.designsystem.components.InlineErrorBanner
import com.qualityspend.app.ui.designsystem.components.QsConfirmDialog
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.QsPrimaryButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.QsTopBar
import com.qualityspend.app.ui.designsystem.components.SectionHeader
import com.qualityspend.app.ui.designsystem.components.SkeletonList
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.QualitySpendTheme
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Category

@Composable
fun ManageCategoriesRoute(
    onBack: () -> Unit,
    onNewCategory: () -> Unit,
    openCategoryId: String? = null,
    onCategoryOpened: () -> Unit = {},
    vm: ManageCategoriesViewModel = org.koin.compose.viewmodel.koinViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    // Back from New category's "Use Groceries": open that category's editor.
    LaunchedEffect(openCategoryId) {
        openCategoryId?.let { vm.onAction(ManageCategoriesAction.Edit(it)); onCategoryOpened() }
    }
    MessageEffect(
        state.message,
        onShown = { vm.onAction(ManageCategoriesAction.MessageShown) },
        onUndo = { vm.onAction(ManageCategoriesAction.Undo(it)) },
    )
    ManageCategoriesScreen(state, vm::onAction, onBack, onNewCategory)
    state.editing?.let { EditCategorySheet(it, vm::onAction) }
    state.mergePicker?.let { MergePickerSheet(it, vm::onAction) }
    state.confirmMerge?.let { m ->
        QsConfirmDialog(
            title = stringResource(R.string.categories_merge_confirm_title, m.sourceName, m.targetName),
            body = stringResource(R.string.categories_merge_confirm_body, m.sourceName, m.targetName),
            confirmLabel = stringResource(R.string.categories_merge_confirm),
            onConfirm = { vm.onAction(ManageCategoriesAction.ConfirmMerge) },
            onDismiss = { vm.onAction(ManageCategoriesAction.DismissMerge) },
            dismissLabel = stringResource(R.string.common_cancel),
        )
    }
}

/** Manage categories (no wireframe; built in the m-rules / m-accounts language). */
@Composable
fun ManageCategoriesScreen(
    state: ManageCategoriesUiState,
    onAction: (ManageCategoriesAction) -> Unit,
    onBack: () -> Unit,
    onNewCategory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        QsTopBar(stringResource(R.string.categories_manage_title), onBack = onBack, backLabel = stringResource(R.string.common_back)) {
            if (state.active.size > 1) {
                QsTextButton(
                    stringResource(if (state.reordering) R.string.common_done else R.string.common_reorder),
                    onClick = { onAction(ManageCategoriesAction.ToggleReorder) },
                )
            }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HelperText(stringResource(if (state.reordering) R.string.categories_reorder_hint else R.string.categories_manage_intro))
            when {
                state.loading -> SkeletonList(rows = 6)
                state.error != null -> ErrorState(state.error, onRetry = { onAction(ManageCategoriesAction.Retry) })
                else -> {
                    state.staleError?.let { InlineErrorBanner(it, onRetry = { onAction(ManageCategoriesAction.Retry) }) }
                    SectionHeader(stringResource(R.string.categories_active))
                    QsListCard {
                        state.active.forEachIndexed { i, row ->
                            ActiveCategoryRow(row, state.reordering, onAction)
                            if (i < state.active.lastIndex) QsDivider()
                        }
                    }
                    QsSecondaryButton(
                        stringResource(R.string.categories_new),
                        onClick = onNewCategory,
                        icon = QsIcons.Plus,
                        emphasis = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (state.archived.isNotEmpty()) {
                        SectionHeader(stringResource(R.string.categories_archived), Modifier.padding(top = 8.dp))
                        QsListCard {
                            state.archived.forEachIndexed { i, row ->
                                ArchivedRow(row, onRestore = { onAction(ManageCategoriesAction.Restore(row.id)) })
                                if (i < state.archived.lastIndex) QsDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveCategoryRow(row: CategoryRowModel, reordering: Boolean, onAction: (ManageCategoriesAction) -> Unit) {
    val c = QsTheme.colors
    val up = stringResource(R.string.common_move_up_named, row.name)
    val down = stringResource(R.string.common_move_down_named, row.name)
    val editLabel = stringResource(R.string.categories_edit, row.name)
    val moveActions = buildList {
        if (row.canMoveUp) add(CustomAccessibilityAction(up) { onAction(ManageCategoriesAction.Move(row.id, -1)); true })
        if (row.canMoveDown) add(CustomAccessibilityAction(down) { onAction(ManageCategoriesAction.Move(row.id, 1)); true })
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (!reordering) Modifier.clickable(role = Role.Button, onClickLabel = editLabel) { onAction(ManageCategoriesAction.Edit(row.id)) } else Modifier)
            .semantics(mergeDescendants = !reordering) { customActions = moveActions }
            .padding(start = 16.dp, end = if (reordering) 4.dp else 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(row.name, style = QsTheme.type.bodyMedium, color = c.ink)
            Text(row.caption.asString(), style = QsTheme.type.caption, color = c.muted)
        }
        if (reordering) {
            QsIconButton(FeatureIcons.ChevronUp, up, { onAction(ManageCategoriesAction.Move(row.id, -1)) }, enabled = row.canMoveUp, tint = if (row.canMoveUp) c.ink else c.hairline)
            QsIconButton(QsIcons.ChevronDown, down, { onAction(ManageCategoriesAction.Move(row.id, 1)) }, enabled = row.canMoveDown, tint = if (row.canMoveDown) c.ink else c.hairline)
        } else {
            Icon(QsIcons.ChevronRight, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun ArchivedRow(row: CategoryRowModel, onRestore: () -> Unit) {
    val c = QsTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(row.name, style = QsTheme.type.bodyMedium, color = c.muted)
            Text(row.caption.asString(), style = QsTheme.type.caption, color = c.muted)
        }
        QsTextButton(
            stringResource(R.string.categories_restore),
            onClick = onRestore,
            accessibilityLabel = stringResource(R.string.categories_restore_named, row.name),
        )
    }
}

/** Edit sheet: same fields as New category, plus Archive and Merge into…. */
@Composable
fun EditCategorySheet(edit: EditCategoryState, onAction: (ManageCategoriesAction) -> Unit, asSheet: Boolean = true) {
    FeatureSheet(
        title = stringResource(R.string.categories_edit_title),
        subtitle = edit.originalName,
        onDismiss = { onAction(ManageCategoriesAction.DismissEdit) },
        asSheet = asSheet,
        footer = {
            QsPrimaryButton(
                stringResource(R.string.categories_save),
                onClick = { onAction(ManageCategoriesAction.SaveEdit) },
                loading = edit.form.saving,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CategoryFormFields(
                form = edit.form,
                onChange = { onAction(ManageCategoriesAction.EditForm(it)) },
                onSubmit = { onAction(ManageCategoriesAction.SaveEdit) },
            )
            QsDivider()
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                QsTextButton(stringResource(R.string.categories_archive), { onAction(ManageCategoriesAction.ArchiveEditing) }, icon = FeatureIcons.Archive)
                InfoNote(stringResource(R.string.categories_archive_note), QsIcons.Clock, Modifier.padding(start = 12.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                QsTextButton(stringResource(R.string.categories_merge), { onAction(ManageCategoriesAction.StartMerge) }, icon = FeatureIcons.Merge)
                InfoNote(stringResource(R.string.categories_merge_note), QsIcons.Split, Modifier.padding(start = 12.dp))
            }
        }
    }
}

@Composable
fun MergePickerSheet(picker: MergePickerState, onAction: (ManageCategoriesAction) -> Unit, asSheet: Boolean = true) {
    FeatureSheet(
        title = stringResource(R.string.categories_merge_pick_title, picker.sourceName),
        onDismiss = { onAction(ManageCategoriesAction.DismissMerge) },
        asSheet = asSheet,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            CategoryPickerList(picker.options, onPick = { o -> o.id?.let { onAction(ManageCategoriesAction.PickMergeTarget(it)) } })
        }
    }
}

fun previewManageCategoriesState(data: FakeQualitySpendData = FakeQualitySpendData()): ManageCategoriesUiState {
    val archived = Category("cat-gifts", "Gifts", 7, null, rollover = false, archived = true)
    return manageCategoriesUiState(Loadable(data.categories + archived))
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun ManageCategoriesPreview() {
    QualitySpendTheme { ManageCategoriesScreen(previewManageCategoriesState(), {}, {}, {}) }
}
