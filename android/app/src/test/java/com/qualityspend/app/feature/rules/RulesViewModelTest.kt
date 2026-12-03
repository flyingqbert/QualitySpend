package com.qualityspend.app.feature.rules

import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.CAT_SHOPPING
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.LABEL_KIDS
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.RULE_COSTCO
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.RULE_HOLIDAY
import com.qualityspend.shared.model.RuleField
import com.qualityspend.shared.model.RuleOp
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RulesViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private fun vm() = RulesViewModel(backend.rulesRepo, backend.categories, backend.labelsRepo, backend.connectionsRepo)

    @Test fun `maps the three rules like m-rules`() = runVm {
        val vm = vm(); collect(vm.state)
        val rules = vm.state.value.rules
        assertEquals(listOf("Merchant contains “Holiday”", "Merchant is “Wayzata Public Schools”", "Merchant contains “Costco”"), rules.map { it.condition })
        assertEquals(listOf("Gas & transit", "Kids & school", "Groceries"), rules.map { it.categoryName })
        assertEquals(listOf("Kids"), rules[1].labels)
        assertFalse(rules[0].canMoveUp)
    }

    @Test fun `enable switch and move`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RulesAction.SetEnabled(RULE_HOLIDAY, false))
        assertFalse(vm.state.value.rules.first().enabled)
        vm.onAction(RulesAction.Move(RULE_COSTCO, -1))
        assertEquals(RULE_COSTCO, vm.state.value.rules[1].id)
    }

    @Test fun `add rule validates, amount gets more-than, saves with apply to past`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RulesAction.Add)
        val e0 = assertNotNull(vm.state.value.editor).editor
        vm.onAction(RulesAction.Save)
        assertNotNull(vm.state.value.editor?.editor?.valueError)
        assertNotNull(vm.state.value.editor?.editor?.thenError)
        vm.onAction(RulesAction.EditorChange(e0.copy(field = RuleField.Amount)))
        assertEquals(RuleOp.GreaterThan, vm.state.value.editor?.editor?.op)
        assertEquals(listOf(RuleOp.GreaterThan, RuleOp.LessThan, RuleOp.Is), vm.state.value.editor?.operators)
        val e1 = vm.state.value.editor!!.editor
        vm.onAction(RulesAction.EditorChange(e1.copy(value = "$200", categoryId = CAT_SHOPPING, labelIds = listOf(LABEL_KIDS))))
        vm.onAction(RulesAction.Save)
        assertNull(vm.state.value.editor)
        val saved = backend.rulesRepo.rules.value.value!!.last()
        assertEquals("200.00", saved.value)
        assertEquals("Amount is more than \$200", vm.state.value.rules.last().condition)
        assertEquals(UiText.Plural(R.plurals.rule_saved_applied, 0), vm.state.value.message?.text)
    }

    @Test fun `a rule with the same condition is refused under the value field`() = runVm {
        val vm = vm(); collect(vm.state)
        val before = backend.rulesRepo.rules.value.value!!.size
        vm.onAction(RulesAction.Add)
        val e = vm.state.value.editor!!.editor
        // The sample has "Merchant contains Costco".
        vm.onAction(RulesAction.EditorChange(e.copy(field = RuleField.Merchant, op = RuleOp.Contains, value = "costco", categoryId = CAT_SHOPPING)))
        vm.onAction(RulesAction.Save)
        val open = assertNotNull(vm.state.value.editor).editor
        assertEquals(UiText.res(R.string.rule_error_duplicate), open.valueError)
        assertEquals(false, open.saving)
        assertEquals(before, backend.rulesRepo.rules.value.value!!.size)
    }

    @Test fun `delete asks first`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(RulesAction.Edit(RULE_COSTCO))
        vm.onAction(RulesAction.RequestDelete)
        assertEquals(true, vm.state.value.editor?.editor?.confirmDelete)
        vm.onAction(RulesAction.ConfirmDelete)
        assertEquals(2, vm.state.value.rules.size)
    }

    @Test fun `canSave (the keyboard's Done) matches Save's checks`() {
        val blank = RuleEditor()
        assertFalse(blank.canSave)
        assertEquals(UiText.res(R.string.rule_error_value) to UiText.res(R.string.rule_error_then), blank.errors())
        assertFalse(blank.copy(value = "Costco").canSave) // nothing to do yet
        assertTrue(blank.copy(value = "Costco", categoryId = CAT_SHOPPING).canSave)
        assertTrue(blank.copy(value = "Costco", labelIds = listOf(LABEL_KIDS)).canSave)
        assertFalse(RuleEditor(field = RuleField.Amount, op = RuleOp.GreaterThan, value = "-5", categoryId = CAT_SHOPPING).canSave)
        assertTrue(RuleEditor(field = RuleField.Amount, op = RuleOp.GreaterThan, value = "100", categoryId = CAT_SHOPPING).canSave)
    }
}
