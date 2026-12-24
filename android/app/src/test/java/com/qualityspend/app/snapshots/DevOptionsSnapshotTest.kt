package com.qualityspend.app.snapshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.qualityspend.app.feature.accounts.SettingsCard
import com.qualityspend.app.feature.accounts.previewAccountsState
import com.qualityspend.app.feature.devoptions.DevOptionsScreen
import com.qualityspend.app.feature.devoptions.DevOptionsUiState
import com.qualityspend.app.feature.devoptions.DevResetForm
import com.qualityspend.app.feature.devoptions.DevResetSheet
import org.junit.Rule
import org.junit.Test

/** Accounts › Developer options (design/onboarding/plan.md §9): debug build, production opted in, the reset sheet. */
class DevOptionsSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    @Test fun debugBuild() = Look.entries.forEach { look ->
        paparazzi.snap("dev_options_debug", look) { DevOptionsScreen(DevOptionsUiState(), {}, {}, {}, debugBuild = true) }
    }

    @Test fun productionOptedIn() = Look.entries.forEach { look ->
        paparazzi.snap("dev_options_production", look) { DevOptionsScreen(DevOptionsUiState(optedIn = true), {}, {}, {}, debugBuild = false) }
    }

    @Test fun devResetSheet() = Look.entries.forEach { look ->
        paparazzi.snap("dev_reset_sheet", look) { SheetFrame { DevResetSheet(DevResetForm(removeRules = true), {}, asSheet = false) } }
    }

    /** Accounts' settings card with the row on: Getting started after Family, Developer options last. */
    @Test fun accountsRow() = Look.entries.forEach { look ->
        paparazzi.snap("accounts_dev_options", look, Phone.copy(screenHeight = 2800)) {
            Box(Modifier.padding(16.dp)) { SettingsCard(previewAccountsState(), {}, {}, {}, {}, onOpenDevOptions = {}) }
        }
    }
}
