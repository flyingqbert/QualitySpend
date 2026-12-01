package com.qualityspend.app.snapshots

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
import com.qualityspend.app.feature.goals.SavingSection
import com.qualityspend.app.feature.goals.previewGoalsState
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_SAMPLE
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.GOAL_COUCH
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.GOAL_TRIP
import com.qualityspend.shared.model.GoalStatus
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
}
