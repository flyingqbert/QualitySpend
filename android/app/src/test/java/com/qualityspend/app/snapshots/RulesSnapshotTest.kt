package com.qualityspend.app.snapshots

import com.qualityspend.app.feature.rules.RuleEditor
import com.qualityspend.app.feature.rules.RuleEditorSheet
import com.qualityspend.app.feature.rules.RulesScreen
import com.qualityspend.app.feature.rules.RulesUiState
import com.qualityspend.app.feature.rules.previewRulesState
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.RuleField
import com.qualityspend.shared.model.RuleOp
import org.junit.Rule
import org.junit.Test

/** m-rules + the add/edit rule sheet. */
class RulesSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    @Test fun rules() {
        for (look in Look.entries) paparazzi.snap("rules", look) { RulesScreen(previewRulesState(), {}, {}) }
    }

    /** Two-digit numbers (rules 10 to 21 on screen) stay on one line. */
    @Test fun manyRules() {
        val base = previewRulesState()
        val many = (0 until 12).map { i -> base.rules[i % base.rules.size].copy(id = "r$i", number = i + 10) }
        for (look in listOf(Look.Light, Look.LargeFont)) {
            paparazzi.snap("rules_many", look) { RulesScreen(base.copy(rules = many), {}, {}) }
        }
    }

    @Test fun reorder() = paparazzi.snap("rules_reorder") { RulesScreen(previewRulesState().copy(reordering = true), {}, {}) }

    @Test fun empty() = paparazzi.snap("rules_empty") { RulesScreen(RulesUiState(), {}, {}) }

    @Test fun editorAmount() {
        val editor = RuleEditor(field = RuleField.Amount, op = RuleOp.GreaterThan, value = "200", categoryId = FakeQualitySpendData.CAT_SHOPPING)
        for (look in listOf(Look.Light, Look.Dark, Look.LargeFont)) {
            paparazzi.snap("rule_editor_amount", look) { SheetFrame { RuleEditorSheet(previewRulesState(editor = editor).editor!!, {}, asSheet = false) } }
        }
    }

    @Test fun editorExisting() = paparazzi.snap("rule_editor_existing") {
        val r = FakeQualitySpendData().rules[1]
        val editor = RuleEditor(r.id, r.field, r.op, r.value, r.categoryId, r.labelIds, r.enabled, applyToPast = false)
        SheetFrame { RuleEditorSheet(previewRulesState(editor = editor).editor!!, {}, asSheet = false) }
    }
}
