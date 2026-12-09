package com.qualityspend.app.feature.categories

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiMessage
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.shared.core.ApiResult
import com.qualityspend.shared.model.Category
import com.qualityspend.shared.repo.CategoriesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.qualityspend.shared.display.categoryOptions

/** Manage categories: reorder, rename / budget / rollover, archive (undoable), merge into… (confirmed). */
class ManageCategoriesViewModel(private val categories: CategoriesRepository) : ViewModel() {

    private val local = MutableStateFlow(ManageCategoriesUiState())

    val state: StateFlow<ManageCategoriesUiState> = combine(categories.allCategories, local) { all, l -> manageCategoriesUiState(all, l) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), manageCategoriesUiState(categories.allCategories.value))

    init {
        viewModelScope.launch { categories.refresh() }
    }

    private fun find(id: String): Category? = categories.allCategories.value.value?.firstOrNull { it.id == id }

    fun onAction(action: ManageCategoriesAction) {
        when (action) {
            ManageCategoriesAction.Retry -> viewModelScope.launch { categories.refresh() }
            ManageCategoriesAction.ToggleReorder -> local.update { it.copy(reordering = !it.reordering) }
            is ManageCategoriesAction.Move -> move(action.id, action.delta)
            is ManageCategoriesAction.Edit -> find(action.id)?.let { c ->
                local.update { it.copy(editing = EditCategoryState(c.id, c.name, CategoryForm.from(c))) }
            }
            is ManageCategoriesAction.EditForm -> local.update { s -> s.copy(editing = s.editing?.copy(form = action.form)) }
            ManageCategoriesAction.SaveEdit -> saveEdit()
            ManageCategoriesAction.DismissEdit -> local.update { it.copy(editing = null) }
            ManageCategoriesAction.ArchiveEditing -> archiveEditing()
            is ManageCategoriesAction.Restore -> setArchived(action.id, false)
            ManageCategoriesAction.StartMerge -> startMerge()
            is ManageCategoriesAction.PickMergeTarget -> {
                val picker = local.value.mergePicker ?: return
                val target = find(action.targetId) ?: return
                local.update { it.copy(mergePicker = null, confirmMerge = MergeConfirmState(picker.sourceId, picker.sourceName, target.id, target.name)) }
            }
            ManageCategoriesAction.ConfirmMerge -> confirmMerge()
            ManageCategoriesAction.DismissMerge -> local.update { it.copy(mergePicker = null, confirmMerge = null) }
            ManageCategoriesAction.MessageShown -> local.update { it.copy(message = null) }
            is ManageCategoriesAction.Undo -> (action.token as? UndoArchive)?.let { setArchived(it.id, false, announce = false) }
        }
    }

    private fun move(id: String, delta: Int) {
        val ids = state.value.active.map { it.id }.toMutableList()
        val from = ids.indexOf(id)
        val to = from + delta
        if (from < 0 || to !in ids.indices) return
        ids.add(to, ids.removeAt(from))
        viewModelScope.launch {
            val r = categories.reorder(ids)
            if (r is ApiResult.Err) local.update { it.copy(message = UiMessage.writeFailed(r.error)) }
        }
    }

    private fun saveEdit() {
        val edit = local.value.editing ?: return
        if (edit.form.saving) return
        val original = find(edit.id) ?: return
        val (checked, input) = edit.form.validate()
        local.update { it.copy(editing = edit.copy(form = checked)) }
        input ?: return
        local.update { s -> s.copy(editing = s.editing?.copy(form = checked.copy(saving = true))) }
        viewModelScope.launch {
            val steps = buildList<suspend () -> ApiResult<Category>> {
                if (input.name != original.name) add { categories.rename(original.id, input.name) }
                if (input.monthlyBudget != original.monthlyBudget) add { categories.setBudget(original.id, input.monthlyBudget) }
                if (input.rollover != original.rollover) add { categories.setRollover(original.id, input.rollover) }
            }
            for (step in steps) {
                val r = step()
                if (r is ApiResult.Err) {
                    local.update { s ->
                        s.copy(
                            editing = s.editing?.copy(form = s.editing.form.copy(saving = false, nameError = r.error.nameErrorOrNull())),
                            message = r.error.messageUnlessName(),
                        )
                    }
                    return@launch
                }
            }
            local.update { it.copy(editing = null, message = UiMessage(UiText.res(R.string.categories_saved, input.name))) }
        }
    }

    private fun archiveEditing() {
        val edit = local.value.editing ?: return
        local.update { it.copy(editing = null) }
        setArchived(edit.id, true)
    }

    private fun setArchived(id: String, archived: Boolean, announce: Boolean = true) {
        val name = find(id)?.name ?: return
        viewModelScope.launch {
            when (val r = categories.setArchived(id, archived)) {
                is ApiResult.Err -> local.update { it.copy(message = UiMessage.writeFailed(r.error)) }
                is ApiResult.Ok -> if (announce) local.update {
                    it.copy(
                        message = if (archived) UiMessage(UiText.res(R.string.categories_archived_msg, name), undo = UndoArchive(id))
                        else UiMessage(UiText.res(R.string.categories_restored, name)),
                    )
                }
            }
        }
    }

    private fun startMerge() {
        val edit = local.value.editing ?: return
        val options = categoryOptions(categories.allCategories.value.value.orEmpty(), selectedId = null).filter { it.id != edit.id }
        local.update { it.copy(editing = null, mergePicker = MergePickerState(edit.id, edit.originalName, options)) }
    }

    private fun confirmMerge() {
        val m = local.value.confirmMerge ?: return
        local.update { it.copy(confirmMerge = null) }
        viewModelScope.launch {
            when (val r = categories.merge(m.sourceId, m.targetId)) {
                is ApiResult.Err -> local.update { it.copy(message = UiMessage.writeFailed(r.error)) }
                is ApiResult.Ok -> local.update { it.copy(message = UiMessage(UiText.res(R.string.categories_merged, m.sourceName, m.targetName))) }
            }
        }
    }
}
