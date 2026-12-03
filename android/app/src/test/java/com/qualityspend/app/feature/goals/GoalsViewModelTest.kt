package com.qualityspend.app.feature.goals

import com.qualityspend.app.R
import com.qualityspend.app.feature.common.UiText
import com.qualityspend.app.feature.common.VmTest
import com.qualityspend.shared.core.AppError
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_SAMPLE
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.GOAL_COUCH
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.GOAL_TRIP
import com.qualityspend.shared.model.GoalMath
import com.qualityspend.shared.model.GoalStatus
import com.qualityspend.shared.model.Money
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GoalsViewModelTest : VmTest() {
    private val backend = FakeBackend()
    private fun vm(b: FakeBackend = backend) = GoalsViewModel(
        b.goals, b.connectionsRepo, b.clock,
        com.qualityspend.app.core.plaid.PlaidLinkController(b.connectionsRepo, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)),
    )

    @Test fun `maps the Saving rows`() = runVm {
        val vm = vm(); collect(vm.state)
        val s = vm.state.value
        assertEquals(listOf("Couch", "Summer trip"), s.rows.map { it.model.categoryName })
        val couch = s.rows.first().model
        assertEquals("\$1,700", couch.spent)
        assertEquals("of \$5,000", couch.ofBudget)
        assertEquals("\$200 on the 1st", couch.status)
        assertEquals("Goal reached", s.rows[1].model.status)
        assertTrue(s.rows[1].model.done)
        assertEquals(emptyList(), s.completed)
    }

    @Test fun `a ledger with older pages offers Show all, then loads more at the end`() {
        val data = FakeQualitySpendData()
        val entries = com.qualityspend.shared.core.Loadable(data.goalEntries[GOAL_COUCH].orEmpty())
        fun detail(showAll: Boolean, paging: com.qualityspend.shared.repo.EntriesPaging) = goalsUiState(
            com.qualityspend.shared.core.Loadable(data.goals), data.connections, entries, data.today,
            GoalsLocal(detailGoalId = GOAL_COUCH, showAllHistory = showAll), paging = paging,
        ).detail!!
        val more = com.qualityspend.shared.repo.EntriesPaging(hasMore = true)
        // The count isn't known while pages are left: "Show all" without one.
        val preview = detail(false, more)
        assertTrue(preview.historyShowAll)
        assertEquals(0, preview.historyMore)
        assertFalse(preview.historyHasMore)
        val all = detail(true, more)
        assertTrue(all.historyHasMore)
        assertFalse(all.historyShowAll)
        assertTrue(detail(true, more.copy(loadingMore = true)).historyLoadingMore)
        assertEquals(AppError.Offline.readMessage, detail(true, more.copy(error = AppError.Offline)).historyMoreError)
        // Everything loaded: as before.
        assertEquals(7, detail(false, com.qualityspend.shared.repo.EntriesPaging()).historyMore)
    }

    @Test fun `Overview's goal sheets load goals only when one opens`() = runVm {
        val b = FakeBackend()
        val vm = GoalsViewModel(
            b.goals, b.connectionsRepo, b.clock,
            com.qualityspend.app.core.plaid.PlaidLinkController(b.connectionsRepo, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)),
            loadOnStart = false,
        )
        collect(vm.state)
        vm.onAction(GoalsAction.Open(GOAL_COUCH))
        assertEquals(GOAL_COUCH, vm.state.value.detail?.goalId)
    }

    @Test fun `new goal validates, then creates with the only account picked`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(GoalsAction.NewGoal)
        val editor = vm.state.value.editor!!
        assertEquals(ACCOUNT_SAMPLE, editor.form.accountId)
        assertEquals(listOf(ACCOUNT_SAMPLE), editor.accounts.map { it.id })
        vm.onAction(GoalsAction.SaveGoal)
        val errors = vm.state.value.editor!!.form
        assertEquals(UiText.res(R.string.goal_error_name), errors.nameError)
        assertEquals(UiText.res(R.string.goal_error_amount), errors.goalError)
        assertEquals(UiText.res(R.string.goal_error_contribution), errors.amountError)
        vm.onAction(GoalsAction.EditForm(GoalForm(name = "Bike", goalText = "1,200", amountText = "100", accountId = ACCOUNT_SAMPLE).withLastDay(true)))
        assertEquals("Next: \$100 on Nov 30", vm.state.value.editor!!.nextText)
        assertEquals("Reaches \$1,200 by Oct 2027", vm.state.value.editor!!.projectionText)
        vm.onAction(GoalsAction.SaveGoal)
        assertNull(vm.state.value.editor)
        val bike = backend.goals.goals.value.value!!.first { it.name == "Bike" }
        assertEquals(GoalMath.LAST_DAY, bike.scheduleDay)
        assertEquals(Money(120_000), bike.goal)
    }

    @Test fun `the editor's Done saves only a valid goal`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(GoalsAction.NewGoal)
        assertFalse(vm.state.value.editor!!.canSave) // nothing typed yet
        vm.onAction(GoalsAction.EditForm(GoalForm(name = "Bike", goalText = "1,200", amountText = "100", accountId = ACCOUNT_SAMPLE)))
        assertTrue(vm.state.value.editor!!.canSave)
        vm.onAction(GoalsAction.EditForm(GoalForm(name = "Bike", goalText = "1,200", amountText = "100", accountId = null)))
        assertFalse(vm.state.value.editor!!.canSave) // a new goal needs an account
        vm.onAction(GoalsAction.EditForm(GoalForm(name = " ", goalText = "1,200", amountText = "100", accountId = ACCOUNT_SAMPLE)))
        assertFalse(vm.state.value.editor!!.canSave)
        vm.onAction(GoalsAction.EditForm(GoalForm(name = "Bike", goalText = "1,200", amountText = "abc", accountId = ACCOUNT_SAMPLE)))
        assertFalse(vm.state.value.editor!!.canSave)
    }

    @Test fun `the money sheet's Done saves only once the amount is good`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(GoalsAction.Open(GOAL_COUCH))
        vm.onAction(GoalsAction.AddMoney)
        assertNull(vm.state.value.money!!.amountLabel) // blank
        vm.onAction(GoalsAction.MoneyAmount("0"))
        assertNull(vm.state.value.money!!.amountLabel)
        vm.onAction(GoalsAction.MoneyAmount("abc"))
        assertNull(vm.state.value.money!!.amountLabel)
        vm.onAction(GoalsAction.MoneyAmount("12.50"))
        assertEquals("\$12.50", vm.state.value.money!!.amountLabel)
    }

    @Test fun `pause and resume from the goal sheet, with undo`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(GoalsAction.Open(GOAL_COUCH))
        assertTrue(vm.state.value.detail!!.canPause)
        vm.onAction(GoalsAction.TogglePause)
        assertTrue(vm.state.value.detail!!.savingPaused)
        assertEquals("Paused", vm.state.value.rows.first { it.id == GOAL_COUCH }.model.status)
        assertTrue(vm.state.value.rows.first { it.id == GOAL_COUCH }.model.paused)
        val msg = vm.state.value.message!!
        assertEquals(UiText.res(R.string.goal_paused_msg, "Couch"), msg.text)
        vm.onAction(GoalsAction.Undo(msg.undo!!))
        assertFalse(vm.state.value.detail!!.savingPaused)
    }

    @Test fun `form edge cases`() {
        assertEquals("28", GoalForm(dayText = "").withLastDay(false).dayText)
        assertEquals("28", GoalForm.from(FakeQualitySpendData().couch.copy(scheduleDay = GoalMath.LAST_DAY)).withLastDay(false).dayText)
        val base = GoalForm(name = "Bike", goalText = "1,200.5", amountText = "100", accountId = "a")
        assertEquals(Money(120_050), base.validate().second!!.goal)
        assertNotNull(base.copy(dayText = "0").validate().first.dayError)
        assertNotNull(base.copy(dayText = "29").validate().first.dayError)
        assertEquals(UiText.res(R.string.goal_error_too_large), base.copy(goalText = "20000000").validate().first.goalError)
        assertNotNull(base.copy(name = "x".repeat(41)).validate().first.nameError)
        assertEquals("1700", GoalForm.from(FakeQualitySpendData().couch.copy(goal = Money(170_000))).goalText)
    }

    @Test fun `duplicate name stays in the editor under Name`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(GoalsAction.NewGoal)
        vm.onAction(GoalsAction.EditForm(GoalForm(name = "couch", goalText = "10", amountText = "1", accountId = ACCOUNT_SAMPLE)))
        vm.onAction(GoalsAction.SaveGoal)
        assertEquals(UiText.Plain("You already have a goal called couch."), vm.state.value.editor!!.form.nameError)
    }

    @Test fun `goal sheet shows 5 history lines then all, adds money with undo, and blocks taking out too much`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(GoalsAction.Open(GOAL_COUCH))
        val detail = vm.state.value.detail!!
        assertEquals("\$3,300 to go · next \$200 on Dec 1", detail.progressLine)
        assertEquals("Checking ••0000", detail.accountText)
        assertEquals("\$1,700", detail.freesText)
        assertEquals(5, detail.history.size)
        assertEquals(7, detail.historyMore)
        vm.onAction(GoalsAction.ShowAllHistory)
        assertEquals(7, vm.state.value.detail!!.history.size)
        assertEquals(0, vm.state.value.detail!!.historyMore)

        vm.onAction(GoalsAction.AddMoney)
        assertNull(vm.state.value.detail) // one sheet at a time
        vm.onAction(GoalsAction.MoneyAmount("50"))
        assertEquals("\$50", vm.state.value.money!!.amountLabel)
        vm.onAction(GoalsAction.MoneyNote("Birthday"))
        vm.onAction(GoalsAction.SaveMoney)
        assertNull(vm.state.value.money)
        assertEquals("\$1,750", vm.state.value.detail!!.savedText)
        assertEquals("Birthday", vm.state.value.detail!!.history.first().note)
        assertEquals(UiText.res(R.string.goal_added_msg, "\$50", "Couch"), vm.state.value.message!!.text)
        val added = vm.state.value.detail!!.history.first().id
        vm.onAction(GoalsAction.Undo(vm.state.value.message!!.undo!!))
        assertEquals("\$1,700", vm.state.value.detail!!.savedText)
        assertTrue(vm.state.value.detail!!.history.none { it.id == added }) // Undo removed that very entry

        vm.onAction(GoalsAction.TakeOut)
        vm.onAction(GoalsAction.MoneyAmount("1700.01"))
        vm.onAction(GoalsAction.SaveMoney)
        assertEquals(UiText.res(R.string.goal_money_too_much, "\$1,700"), vm.state.value.money!!.error)
        assertNull(vm.state.value.money!!.amountLabel) // the button says "Take money out" while there's an error
        vm.onAction(GoalsAction.TakeOutAll)
        assertEquals("1700", vm.state.value.money!!.amountText)
        vm.onAction(GoalsAction.DismissMoney)
    }

    @Test fun `a failed add keeps the sheet and what was typed`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(GoalsAction.Open(GOAL_COUCH))
        vm.onAction(GoalsAction.AddMoney)
        vm.onAction(GoalsAction.MoneyAmount("25"))
        vm.onAction(GoalsAction.MoneyNote("Gift"))
        backend.failNext = AppError.Offline
        vm.onAction(GoalsAction.SaveMoney)
        assertEquals(UiText.Plain(AppError.Offline.writeMessage), vm.state.value.message!!.text)
        val money = vm.state.value.money!!
        assertEquals("25", money.amountText)
        assertEquals("Gift", money.note)
        assertFalse(money.saving)
        assertEquals(Money(170_000), backend.goals.goal(GOAL_COUCH)!!.saved)
    }

    @Test fun `remove a history entry, then undo it`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(GoalsAction.Open(GOAL_COUCH))
        val first = vm.state.value.detail!!.history.first()
        vm.onAction(GoalsAction.OpenEntry(first.id))
        assertEquals("Monthly", vm.state.value.entry!!.row.title)
        assertNull(vm.state.value.detail)
        vm.onAction(GoalsAction.RemoveEntry)
        assertNull(vm.state.value.entry)
        assertEquals("\$1,500", vm.state.value.detail!!.savedText)
        assertEquals(6, vm.state.value.detail!!.historyMore)
        vm.onAction(GoalsAction.Undo(vm.state.value.message!!.undo!!))
        assertEquals("\$1,700", vm.state.value.detail!!.savedText)
        assertEquals(first.id, vm.state.value.detail!!.history.first().id)
    }

    @Test fun `mark complete moves the goal to Completed, where it can be reopened`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(GoalsAction.Open(GOAL_TRIP))
        assertTrue(vm.state.value.detail!!.reached)
        vm.onAction(GoalsAction.MarkComplete)
        assertNull(vm.state.value.detail)
        assertEquals(listOf("Couch"), vm.state.value.rows.map { it.model.categoryName })
        assertEquals(listOf("Summer trip"), vm.state.value.completed.map { it.model.categoryName })

        vm.onAction(GoalsAction.ShowCompleted)
        assertTrue(vm.state.value.showCompleted)
        vm.onAction(GoalsAction.Open(GOAL_TRIP))
        assertFalse(vm.state.value.showCompleted)
        assertTrue(vm.state.value.detail!!.completed)
        // Closing it goes back to Completed goals.
        vm.onAction(GoalsAction.DismissDetail)
        assertTrue(vm.state.value.showCompleted)
        vm.onAction(GoalsAction.Open(GOAL_TRIP))
        vm.onAction(GoalsAction.Reopen)
        assertEquals(GoalStatus.Reached, backend.goals.goal(GOAL_TRIP)!!.status)
        assertEquals(emptyList(), vm.state.value.completed)
    }

    @Test fun `delete asks first`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(GoalsAction.Open(GOAL_TRIP))
        vm.onAction(GoalsAction.Edit)
        assertEquals("Summer trip", vm.state.value.editor!!.originalName)
        vm.onAction(GoalsAction.AskDelete)
        assertEquals("Summer trip", vm.state.value.confirmDelete!!.name)
        vm.onAction(GoalsAction.ConfirmDelete)
        assertEquals(listOf("Couch"), vm.state.value.rows.map { it.model.categoryName })
        assertNull(vm.state.value.editor)
    }

    @Test fun `a goal whose account is hidden is paused, and the editor keeps that account selected with a note`() = runVm {
        backend.connectionsRepo.setAccountShown(ACCOUNT_SAMPLE, false)
        val vm = vm(); collect(vm.state)
        assertEquals("Paused: pick an account", vm.state.value.rows.first().model.status)
        vm.onAction(GoalsAction.Open(GOAL_COUCH))
        assertTrue(vm.state.value.detail!!.paused)
        vm.onAction(GoalsAction.Edit)
        val editor = vm.state.value.editor!!
        assertEquals(ACCOUNT_SAMPLE, editor.form.accountId)
        assertTrue(editor.accounts.single().unavailable)
        // Renaming still saves (the account didn't change).
        vm.onAction(GoalsAction.EditForm(editor.form.copy(name = "Sofa")))
        vm.onAction(GoalsAction.SaveGoal)
        assertNull(vm.state.value.editor)
        assertEquals("Sofa", backend.goals.goal(GOAL_COUCH)!!.name)
    }

    @Test fun `a goal whose bank was removed can still be renamed`() = runVm {
        val b = FakeBackend()
        b.connectionsRepo.remove(FakeQualitySpendData.ITEM_SAMPLE) // the goals' bank
        b.goals.refresh()
        val vm = vm(b); collect(vm.state)
        assertEquals("Paused: pick an account", vm.state.value.rows.first().model.status)
        vm.onAction(GoalsAction.Open(GOAL_COUCH))
        vm.onAction(GoalsAction.Edit)
        assertTrue(vm.state.value.editor!!.accounts.isEmpty())
        vm.onAction(GoalsAction.EditForm(vm.state.value.editor!!.form.copy(name = "Sofa")))
        vm.onAction(GoalsAction.SaveGoal)
        assertNull(vm.state.value.editor)
        assertEquals("Sofa", b.goals.goal(GOAL_COUCH)!!.name)
    }

    @Test fun `with no account to save in, New goal offers Link an account`() = runVm {
        val b = FakeBackend(FakeQualitySpendData(includeReauthExample = false))
        val vm = vm(b); collect(vm.state)
        vm.onAction(GoalsAction.NewGoal)
        assertTrue(vm.state.value.editor!!.accounts.isEmpty())
        vm.onAction(GoalsAction.LinkAccount)
        assertNotNull(vm.state.value.pendingPlaidLink)
        vm.onAction(GoalsAction.PlaidLaunched)
        assertNull(vm.state.value.pendingPlaidLink)
    }

    @Test fun `when the only account appears, a new goal picks it`() = runVm {
        backend.connectionsRepo.setAccountShown(ACCOUNT_SAMPLE, false)
        val vm = vm(); collect(vm.state)
        vm.onAction(GoalsAction.NewGoal)
        assertTrue(vm.state.value.editor!!.accounts.isEmpty())
        backend.connectionsRepo.setAccountShown(ACCOUNT_SAMPLE, true)
        assertEquals(ACCOUNT_SAMPLE, vm.state.value.editor!!.form.accountId)
    }

    @Test fun `until accounts load, goals aren't called paused`() = runVm {
        // Accounts not loaded yet (and nothing refreshes them here): the repository's flow stays empty.
        val unloaded = object : com.qualityspend.shared.repo.ConnectionsRepository by backend.connectionsRepo {
            override val connections = kotlinx.coroutines.flow.MutableStateFlow(com.qualityspend.shared.core.Loadable<List<com.qualityspend.shared.model.Connection>>())
            override suspend fun refresh() = com.qualityspend.shared.core.ApiResult.Err(AppError.Offline)
        }
        val vm = GoalsViewModel(
            backend.goals, unloaded, backend.clock,
            com.qualityspend.app.core.plaid.PlaidLinkController(unloaded, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)),
        )
        collect(vm.state)
        assertEquals("\$200 on the 1st", vm.state.value.rows.first().model.status)
        vm.onAction(GoalsAction.Open(GOAL_COUCH))
        assertFalse(vm.state.value.detail!!.paused)
        assertEquals("\$3,300 to go · next \$200 on Dec 1", vm.state.value.detail!!.progressLine)
    }

    // ---------- Phase 4: paychecks and auto increase ----------

    @Test fun `switching to paychecks opens the picker, and a picked payer saves a paycheck goal`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(GoalsAction.NewGoal)
        vm.onAction(GoalsAction.EditForm(vm.state.value.editor!!.form.copy(name = "Bike", goalText = "1,200", amountText = "100")))
        vm.onAction(GoalsAction.SetSchedule(com.qualityspend.shared.model.GoalSchedule.Paycheck))
        val picker = vm.state.value.paycheckPicker!!
        assertEquals(listOf("Acme Corp Payroll", "Venmo"), picker.options.map { it.name })
        assertEquals("Every 2 weeks · last \$2,150 on Nov 27", picker.options.first().subtitle)

        vm.onAction(GoalsAction.PickPaycheck(FakeQualitySpendData.PAYER_ACME))
        assertNull(vm.state.value.paycheckPicker)
        val editor = vm.state.value.editor!!
        assertEquals("Acme Corp Payroll", editor.form.paycheck!!.payerName)
        assertEquals("Next: \$100 around Dec 11", editor.nextText)
        assertEquals("Reaches \$1,200 by May 2027", editor.projectionText)

        vm.onAction(GoalsAction.EditForm(editor.form.copy(everyText = "2")))
        assertEquals("Reaches \$1,200 by Oct 2027", vm.state.value.editor!!.projectionText)
        vm.onAction(GoalsAction.SaveGoal)
        assertNull(vm.state.value.editor)
        val bike = backend.goals.goals.value.value!!.first { it.name == "Bike" }
        assertEquals(2, bike.paycheck!!.every)
        assertEquals("\$100 every other paycheck", vm.state.value.rows.first { it.model.categoryName == "Bike" }.model.status)
    }

    @Test fun `paycheck schedule needs a payer and a valid every, and the picker reports problems`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(GoalsAction.NewGoal)
        vm.onAction(GoalsAction.EditForm(GoalForm(name = "Bike", goalText = "1200", amountText = "100", schedule = com.qualityspend.shared.model.GoalSchedule.Paycheck, everyText = "0")))
        vm.onAction(GoalsAction.SaveGoal)
        val form = vm.state.value.editor!!.form
        assertEquals(UiText.res(R.string.goal_error_paycheck), form.paycheckError)
        assertEquals(UiText.res(R.string.goal_error_every, GoalMath.PAYCHECK_EVERY_MAX), form.everyError)

        // No account picked yet: say so instead of opening an empty list.
        vm.onAction(GoalsAction.OpenPaycheckPicker)
        assertNull(vm.state.value.paycheckPicker)
        assertEquals(UiText.res(R.string.goal_error_account_first), vm.state.value.editor!!.form.accountError)

        vm.onAction(GoalsAction.EditForm(vm.state.value.editor!!.form.withAccount(ACCOUNT_SAMPLE)))
        backend.failNext = AppError.Offline
        vm.onAction(GoalsAction.OpenPaycheckPicker)
        assertNotNull(vm.state.value.paycheckPicker!!.error)
        vm.onAction(GoalsAction.RetryPaychecks)
        assertEquals(2, vm.state.value.paycheckPicker!!.options.size)
        vm.onAction(GoalsAction.DismissPaycheckPicker)
        assertNull(vm.state.value.paycheckPicker)
        assertNotNull(vm.state.value.editor)
    }

    @Test fun `auto increase validates, previews and saves`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(GoalsAction.NewGoal)
        val base = vm.state.value.editor!!.form.copy(name = "Bike", goalText = "5000", amountText = "200", increaseOn = true)
        vm.onAction(GoalsAction.EditForm(base.copy(increaseText = "101")))
        vm.onAction(GoalsAction.SaveGoal)
        assertEquals(UiText.res(R.string.goal_error_increase_percent), vm.state.value.editor!!.form.increaseError)
        vm.onAction(GoalsAction.EditForm(base.copy(increaseKind = com.qualityspend.shared.model.IncreaseKind.Amount, increaseText = "", increaseMonthsText = "0")))
        vm.onAction(GoalsAction.SaveGoal)
        assertEquals(UiText.res(R.string.goal_error_increase_amount), vm.state.value.editor!!.form.increaseError)
        assertEquals(UiText.res(R.string.goal_error_increase_months, GoalMath.INCREASE_MONTHS_MAX), vm.state.value.editor!!.form.increaseMonthsError)

        vm.onAction(GoalsAction.EditForm(base.copy(increaseText = "2.5", increaseMonthsText = "3")))
        assertEquals("Increases 2.5% every 3 months · next on Feb 28", vm.state.value.editor!!.increasePreview)
        vm.onAction(GoalsAction.SaveGoal)
        val bike = backend.goals.goals.value.value!!.first { it.name == "Bike" }
        assertEquals(com.qualityspend.shared.model.IncreasePlan(com.qualityspend.shared.model.IncreaseKind.Percent, 250, 3), bike.increase!!.plan)

        // Editing shows it back the way it was typed, and switching it off saves without it.
        vm.onAction(GoalsAction.Open(bike.id))
        vm.onAction(GoalsAction.Edit)
        val form = vm.state.value.editor!!.form
        assertEquals("2.5", form.increaseText)
        assertEquals("3", form.increaseMonthsText)
        vm.onAction(GoalsAction.EditForm(form.copy(increaseOn = false)))
        vm.onAction(GoalsAction.SaveGoal)
        assertNull(backend.goals.goal(bike.id)!!.increase)
    }

    @Test fun `closing the picker without a payer goes back to a day of the month, and editing keeps the payer`() = runVm {
        val vm = vm(); collect(vm.state)
        vm.onAction(GoalsAction.NewGoal)
        vm.onAction(GoalsAction.SetSchedule(com.qualityspend.shared.model.GoalSchedule.Paycheck))
        assertNotNull(vm.state.value.paycheckPicker)
        vm.onAction(GoalsAction.DismissPaycheckPicker)
        assertEquals(com.qualityspend.shared.model.GoalSchedule.DayOfMonth, vm.state.value.editor!!.form.schedule)

        // A paycheck goal opened for editing keeps its payer and "every"; saving a new name doesn't touch them.
        vm.onAction(GoalsAction.SetSchedule(com.qualityspend.shared.model.GoalSchedule.Paycheck))
        vm.onAction(GoalsAction.PickPaycheck(FakeQualitySpendData.PAYER_ACME))
        vm.onAction(GoalsAction.EditForm(vm.state.value.editor!!.form.copy(name = "Bike", goalText = "1200", amountText = "100", everyText = "2")))
        vm.onAction(GoalsAction.SaveGoal)
        val bike = backend.goals.goals.value.value!!.first { it.name == "Bike" }
        vm.onAction(GoalsAction.Open(bike.id))
        vm.onAction(GoalsAction.Edit)
        val form = vm.state.value.editor!!.form
        assertEquals(FakeQualitySpendData.PAYER_ACME, form.paycheck!!.payer)
        assertEquals("2", form.everyText)
        vm.onAction(GoalsAction.EditForm(form.copy(name = "Road bike")))
        vm.onAction(GoalsAction.SaveGoal)
        val saved = backend.goals.goal(bike.id)!!
        assertEquals("Road bike", saved.name)
        assertEquals(bike.paycheck, saved.paycheck)
        assertEquals(bike.scheduleStart, saved.scheduleStart)
    }
}
