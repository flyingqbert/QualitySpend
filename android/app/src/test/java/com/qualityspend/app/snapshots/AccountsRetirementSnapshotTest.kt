package com.qualityspend.app.snapshots

import com.qualityspend.app.feature.accounts.AccountSettingsForm
import com.qualityspend.app.feature.accounts.AccountSettingsModel
import com.qualityspend.app.feature.accounts.AccountSettingsSheet
import com.qualityspend.shared.display.RetirementBalanceDisplay
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.fake.FakeQualitySpendData.Companion.ACCOUNT_ROTH
import org.junit.Rule
import org.junit.Test

/**
 * Accounts › account settings for a retirement account (design/retirement-balances §3.5, frames K and L): the
 * "Counts toward retirement" row ("Matt"), and its pick-one sheet with plain names (no person squares) and Not counted.
 */
class AccountsRetirementSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()
    private val data = FakeQualitySpendData()
    private val counts = RetirementBalanceDisplay.countsToward(data.retirementLinked, ACCOUNT_ROTH, canEdit = true)!!
    private val model = AccountSettingsModel(
        accountId = ACCOUNT_ROTH, title = "Roth IRA ••0912", typeLabel = "Vanguard · Roth IRA",
        shown = true, inOverview = true, canSetLimit = false, bankLimit = null, savedLimit = null,
        form = AccountSettingsForm(ACCOUNT_ROTH, ""),
    )

    @Test fun row() = Look.entries.forEach { look ->
        paparazzi.snap("account_settings_counts_toward", look) {
            SheetFrame { AccountSettingsSheet(model, {}, asSheet = false, countsToward = counts) }
        }
    }

    @Test fun picker() = Look.entries.forEach { look ->
        paparazzi.snap("account_settings_counts_toward_picker", look) {
            SheetFrame { AccountSettingsSheet(model, {}, asSheet = false, countsToward = counts, countsTowardOpen = true) }
        }
    }
}
