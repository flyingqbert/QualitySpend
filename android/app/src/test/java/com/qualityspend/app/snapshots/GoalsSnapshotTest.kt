package com.qualityspend.app.snapshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.goals.CompletedGoalsSheet
import com.qualityspend.app.feature.goals.GoalDetailSheet
import com.qualityspend.app.feature.goals.GoalEditorSheet
import com.qualityspend.app.feature.goals.GoalEditorState
import com.qualityspend.app.feature.goals.GoalEntrySheet
import com.qualityspend.app.feature.goals.GoalForm
import com.qualityspend.app.feature.goals.GoalMoneySheet
import com.qualityspend.app.feature.goals.GoalMoneyState
import com.qualityspend.app.feature.goals.GoalsLocal
import com.qualityspend.app.feature.goals.GoalsUiState
import com.qualityspend.app.feature.goals.EditorPreview
import com.qualityspend.app.feature.goals.IncreaseField
import com.qualityspend.app.feature.goals.PaycheckPickerSheet
import com.qualityspend.app.feature.goals.PaycheckPickerState
import com.qualityspend.app.feature.goals.SavingSection
import com.qualityspend.app.feature.goals.previewGoalsState
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_SAMPLE
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.GOAL_COUCH
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.GOAL_TRIP
import com.qualityspend.shared.model.GoalSchedule
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.IncreaseKind
import org.junit.Rule
import org.junit.Test

/** Savings goals (no wireframe yet): Budgets › Saving, the goal sheet, New / Edit goal, Add money / Take money out. */
class GoalsSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()
    private val data = FakeQualitySpendData()
    private val withCompleted = listOf(data.couch, data.trip, data.trip.copy(id = "goal-bike", name = "Bike", position = 2, status = GoalStatus.Completed))

    @Test fun saving() {
        for (look in Look.entries) {
            paparazzi.snap("goals_saving", look) {
                Column(Modifier.padding(16.dp)) { SavingSection(previewGoalsState(data, goals = withCompleted), {}) }
            }
        }
    }

    @Test fun savingEmpty() = paparazzi.snap("goals_saving_empty") {
        Column(Modifier.padding(16.dp)) { SavingSection(GoalsUiState(loaded = true), {}) }
    }

    @Test fun completed() = paparazzi.snap("goals_completed_sheet") {
        SheetFrame { CompletedGoalsSheet(previewGoalsState(data, goals = withCompleted).completed, {}, asSheet = false) }
    }

    /** Paused by the person: the note, a muted bar and "Resume saving"; the row says Paused. */
    @Test fun paused() {
        val goals = data.goals.map { if (it.id == GOAL_COUCH) it.copy(savingPaused = true) else it }
        for (look in listOf(Look.Light, Look.LargeFont)) {
            paparazzi.snap("goal_paused", look) {
                SheetFrame { GoalDetailSheet(previewGoalsState(data, GoalsLocal(detailGoalId = GOAL_COUCH), goals = goals).detail!!, {}, asSheet = false) }
            }
        }
        paparazzi.snap("goals_paused_row") { SavingSection(previewGoalsState(data, goals = goals), {}, androidx.compose.ui.Modifier.padding(16.dp)) }
    }

    @Test fun detail() {
        for (look in Look.entries) {
            paparazzi.snap("goal_detail", look) {
                SheetFrame { GoalDetailSheet(previewGoalsState(data, GoalsLocal(detailGoalId = GOAL_COUCH)).detail!!, {}, asSheet = false) }
            }
        }
    }

    @Test fun detailReached() {
        for (look in listOf(Look.Light, Look.LargeFont)) {
            paparazzi.snap("goal_detail_reached", look) {
                SheetFrame { GoalDetailSheet(previewGoalsState(data, GoalsLocal(detailGoalId = GOAL_TRIP)).detail!!, {}, asSheet = false) }
            }
        }
    }

    @Test fun detailNoAccount() = paparazzi.snap("goal_detail_no_account") {
        val orphan = listOf(data.couch.copy(accountId = null), data.trip)
        SheetFrame { GoalDetailSheet(previewGoalsState(data, GoalsLocal(detailGoalId = GOAL_COUCH), goals = orphan).detail!!, {}, asSheet = false) }
    }

    @Test fun entry() = paparazzi.snap("goal_entry_sheet") {
        val s = previewGoalsState(data, GoalsLocal(detailGoalId = GOAL_COUCH, entryId = data.couchEntries.first { it.note != null }.id))
        SheetFrame { GoalEntrySheet(s.entry!!, {}, asSheet = false) }
    }

    @Test fun newGoal() {
        val editor = GoalEditorState(null, null, GoalForm(name = "Bike", goalText = "1,200", accountId = ACCOUNT_SAMPLE, amountText = "100", dayText = "15"))
        val state = previewGoalsState(data, GoalsLocal(editor = editor))
        for (look in Look.entries) {
            paparazzi.snap("goal_new", look) { SheetFrame { GoalEditorSheet(state.editor!!, {}, asSheet = false) } }
        }
    }

    @Test fun newGoalAutoSaveOff() {
        val editor = GoalEditorState(null, null, GoalForm(name = "Bonus fund", goalText = "2,000", accountId = ACCOUNT_SAMPLE, autoSave = false))
        val state = previewGoalsState(data, GoalsLocal(editor = editor))
        for (look in Look.entries) {
            paparazzi.snap("goal_new_auto_save_off", look) { SheetFrame { GoalEditorSheet(state.editor!!, {}, asSheet = false) } }
        }
    }

    @Test fun newGoalNoAccounts() = paparazzi.snap("goal_new_no_accounts") {
        val noAccounts = FakeQualitySpendData(includeReauthExample = false)
        val state = previewGoalsState(noAccounts, GoalsLocal(editor = GoalEditorState(null, null, GoalForm())))
        SheetFrame { GoalEditorSheet(state.editor!!, {}, asSheet = false) }
    }

    @Test fun editGoalWithErrors() = paparazzi.snap("goal_edit_errors") {
        val form = GoalForm.from(data.couch).copy(
            goalText = "",
            goalError = UiText.res(R.string.goal_error_amount),
            dayText = "30",
            dayError = UiText.res(R.string.goal_error_day),
        )
        val state = previewGoalsState(data, GoalsLocal(editor = GoalEditorState(GOAL_COUCH, data.couch.name, form)))
        SheetFrame { GoalEditorSheet(state.editor!!, {}, asSheet = false) }
    }

    @Test fun addMoney() {
        for (look in listOf(Look.Light, Look.LargeFont)) {
            paparazzi.snap("goal_add_money", look) {
                SheetFrame { GoalMoneySheet(GoalMoneyState(GOAL_COUCH, "Couch", takeOut = false, savedText = "\$1,700", amountText = "50", note = "Birthday"), {}, asSheet = false) }
            }
        }
    }

    @Test fun takeOutTooMuch() = paparazzi.snap("goal_take_out_error") {
        SheetFrame {
            GoalMoneySheet(
                GoalMoneyState(
                    GOAL_COUCH, "Couch", takeOut = true, savedText = "\$1,700", savedPlain = "1700", savedShort = "\$1,700", amountText = "2,000",
                    error = UiText.res(R.string.goal_money_too_much, "\$1,700"),
                ),
                {}, asSheet = false,
            )
        }
    }

    // ---------- Phase 4: paychecks and auto increase ----------

    private val acme = data.paycheckCandidates.getValue(ACCOUNT_SAMPLE).first()

    /** Every other Acme paycheck, +5% a year: the form as it opens (the preview is below the fold, like goal_new's sheet). */
    @Test fun newGoalPaycheck() {
        val form = GoalForm(
            name = "Bike", goalText = "1,200", accountId = ACCOUNT_SAMPLE, amountText = "100",
            schedule = GoalSchedule.Paycheck, paycheck = acme.schedule(2), everyText = "2",
            increaseOn = true, increaseText = "5", increaseMonthsText = "12",
        )
        val state = previewGoalsState(data, GoalsLocal(editor = GoalEditorState(null, null, form)))
        for (look in Look.entries) {
            paparazzi.snap("goal_new_paycheck", look) { SheetFrame { GoalEditorSheet(state.editor!!, {}, asSheet = false) } }
        }
    }

    /** The bottom of that form, below the fold in goal_new_paycheck: the increase row and the preview. */
    @Test fun newGoalPaycheckIncrease() {
        val form = GoalForm(
            name = "Bike", goalText = "1,200", accountId = ACCOUNT_SAMPLE, amountText = "100",
            schedule = GoalSchedule.Paycheck, paycheck = acme.schedule(2), everyText = "2",
            increaseOn = true, increaseText = "5", increaseMonthsText = "12",
        )
        val editor = previewGoalsState(data, GoalsLocal(editor = GoalEditorState(null, null, form))).editor!!
        for (look in listOf(Look.Light, Look.LargeFont)) {
            paparazzi.snap("goal_new_paycheck_increase", look) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    IncreaseField(editor.form, {})
                    EditorPreview(editor)
                }
            }
        }
    }

    @Test fun paycheckErrors() = paparazzi.snap("goal_paycheck_errors") {
        val form = GoalForm.from(data.couch).copy(
            schedule = GoalSchedule.Paycheck,
            everyText = "",
            paycheckError = UiText.res(R.string.goal_error_paycheck),
            everyError = UiText.res(R.string.goal_error_every, 26),
            increaseOn = true,
            increaseKind = IncreaseKind.Amount,
            increaseText = "",
            increaseError = UiText.res(R.string.goal_error_increase_amount),
        )
        val state = previewGoalsState(data, GoalsLocal(editor = GoalEditorState(GOAL_COUCH, data.couch.name, form)))
        SheetFrame { GoalEditorSheet(state.editor!!, {}, asSheet = false) }
    }

    @Test fun paycheckPicker() {
        val picker = PaycheckPickerState(loading = false, candidates = data.paycheckCandidates.getValue(ACCOUNT_SAMPLE), selected = acme.payer)
        for (look in Look.entries) {
            paparazzi.snap("goal_paycheck_picker", look) { SheetFrame { PaycheckPickerSheet(picker, {}, asSheet = false) } }
        }
    }

    @Test fun paycheckPickerEmpty() = paparazzi.snap("goal_paycheck_picker_empty") {
        SheetFrame { PaycheckPickerSheet(PaycheckPickerState(loading = false, candidates = emptyList()), {}, asSheet = false) }
    }
}
