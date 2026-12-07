package com.qualityspend.app.snapshots

import app.cash.paparazzi.DeviceConfig
import com.qualityspend.app.feature.accounts.AccountSettingsForm
import com.qualityspend.app.feature.accounts.AccountSettingsSheet
import com.qualityspend.app.feature.accounts.accountSettingsModel
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_KIDS_529
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_SAM_529
import com.qualityspend.shared.model.Account
import com.qualityspend.shared.model.Money
import com.qualityspend.shared.model.Plan529Input
import kotlinx.datetime.YearMonth
import org.junit.Rule
import org.junit.Test

/** The 529 projection in the account sheet (design/529-projection/projection.md §2–§3, §8): every state, three looks. */
class AccountsPlan529SnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    private val data = FakeQualitySpendData(include529Example = true)

    /** The sheet scrolls in the app; a taller frame shows all of it (taller again at 1.5×). */
    private val Tall: DeviceConfig = Phone.copy(screenHeight = 2900)
    private val TallLarge: DeviceConfig = Phone.copy(screenHeight = 4000)
    /** 320dp wide (Pixel 5's 2.75 density). */
    private val Narrow: DeviceConfig = TallLarge.copy(screenWidth = 880, screenHeight = 4600)

    private fun connections(kids: (Account) -> Account = { it }, sam: (Account) -> Account = { it }) = data.connections.map { c ->
        c.copy(accounts = c.accounts.map { a -> when (a.id) { ACCOUNT_KIDS_529 -> kids(a); ACCOUNT_SAM_529 -> sam(a); else -> a } })
    }

    private fun sheet(
        name: String,
        accountId: String = ACCOUNT_KIDS_529,
        form: (AccountSettingsForm) -> AccountSettingsForm = { it },
        editable: Boolean = true,
        device: DeviceConfig = Tall,
        looks: List<Look> = Look.entries,
        kids: (Account) -> Account = { it },
        sam: (Account) -> Account = { it },
    ) {
        val model = accountSettingsModel(
            form(AccountSettingsForm(accountId, "", readOnly = !editable)), connections(kids, sam), null, hideBalances = false,
            today = data.month, editable = editable, ownerName = "Matt",
        )!!
        for (look in looks) {
            val frame = if (device == Tall && look == Look.LargeFont) TallLarge else device
            paparazzi.snap(name, look, frame) { SheetFrame { AccountSettingsSheet(model, {}, asSheet = false) } }
        }
    }

    @Test fun ownerSaved() = sheet("plan529_owner_saved")

    @Test fun ownerNotSaved() = sheet("plan529_owner_example", accountId = ACCOUNT_SAM_529)

    @Test fun ownerNotSavedNoBalance() = sheet("plan529_owner_example_no_balance", accountId = ACCOUNT_SAM_529, sam = { it.copy(balance = null) })

    @Test fun memberSaved() = sheet("plan529_member_saved", editable = false)

    @Test fun memberNotSaved() = sheet("plan529_member_not_saved", accountId = ACCOUNT_SAM_529, editable = false)

    @Test fun noBalance() = sheet("plan529_no_balance", kids = { it.copy(balance = null) })

    @Test fun nothingToDraw() = sheet("plan529_nothing_to_draw", kids = { it.copy(balance = Money.ZERO, plan529 = it.plan529!!.copy(monthlyContributionCents = 0)) })

    /** Started Sep 2025, so in Nov 2026 the draws are running: 3 left, no growth phase, no "Draws start" dot. */
    @Test fun drawsRunning() = sheet(
        "plan529_draws_running",
        kids = { it.copy(balance = Money(3_000_000), plan529 = it.plan529!!.copy(drawStartMonth = YearMonth(2025, 9), monthlyContributionCents = 0)) },
    )

    @Test fun drawsEnded() = sheet("plan529_draws_ended", kids = { it.copy(plan529 = it.plan529!!.copy(drawStartMonth = YearMonth(2020, 9))) })

    @Test fun tableOpen() = sheet("plan529_table", form = { it.copy(showPlanTable = true) })

    /** 1.5× on a 320dp phone: the stepper row stacks and the table uses compact amounts. */
    @Test fun narrowLargeFont() = sheet("plan529_narrow_table", form = { it.copy(showPlanTable = true) }, device = Narrow, looks = listOf(Look.LargeFont))

    @Test fun contributionError() = sheet(
        "plan529_contribution_error",
        form = { it.copy(contributionText = "12.345", contributionError = Plan529Input.FORMAT_PROBLEM) },
    )

    @Test fun drawStartEditor() = sheet("plan529_draw_start", form = { it.copy(drawStartOpen = true) }, device = Phone)

    /** Before setup the example month (Aug 2036) is outlined, not selected. */
    @Test fun drawStartEditorExample() = sheet("plan529_draw_start_example", accountId = ACCOUNT_SAM_529, form = { it.copy(drawStartOpen = true) }, device = Phone)
}
