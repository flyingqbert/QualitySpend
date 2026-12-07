package com.qualityspend.app.snapshots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.qualityspend.app.feature.accounts.AccountsScreen
import com.qualityspend.app.feature.accounts.AccountsUiState
import com.qualityspend.app.feature.accounts.previewAccountsState
import com.qualityspend.app.feature.overview.OverviewUiState
import com.qualityspend.app.feature.overview.SyncCard
import com.qualityspend.app.feature.overview.overviewUiState
import com.qualityspend.app.ui.designsystem.components.BankLogos
import com.qualityspend.app.ui.designsystem.components.LocalBankLogos
import com.qualityspend.shared.core.Loadable
import com.qualityspend.shared.fake.FakeBackend
import com.qualityspend.shared.fake.FakeQualitySpendData
import com.qualityspend.shared.model.Connection
import com.qualityspend.shared.model.ConnectionStatus
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.hours

/**
 * Bank logos (design/bank-logos/plan.md §11) with a fake loader holding made-up monograms (never a real bank's mark):
 * BCU's is a white letter on a blue roundel, Sample bank's dark ink on transparent (the case the light plate is for in
 * dark mode). The 529 plans have no logo (generic icon). Overview: the account card on its own; Accounts: the screen.
 */
class BankLogosSnapshotTest {
    @get:Rule val paparazzi = phonePaparazzi()

    private val data = FakeQualitySpendData(include529Example = true)
    private val bcu = data.bcu
    private val sample = data.sampleBank
    private val plans = data.plans529
    private val sampleFine = sample.copy(status = ConnectionStatus.Connected, lastSyncedAt = data.now - 1.hours)

    /** Placeholder logos, drawn on first use (inside the snapshot, where layoutlib is up). */
    private object FakeLogos : BankLogos {
        private val images by lazy {
            mapOf(
                FakeQualitySpendData.LOGO_BCU to monogram("B", fill = 0xFF0B5FA5.toInt(), ink = 0xFFFFFFFF.toInt()),
                FakeQualitySpendData.LOGO_SAMPLE to monogram("S", fill = null, ink = 0xFF1B1C1E.toInt()),
            )
        }
        override fun cached(url: String): ImageBitmap? = images[url]
        override suspend fun load(url: String, sizePx: Int): ImageBitmap? = images[url]

        private fun monogram(letter: String, fill: Int?, ink: Int): ImageBitmap {
            val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            if (fill != null) { p.color = fill; c.drawCircle(48f, 48f, 46f, p) }
            p.color = ink; p.textSize = if (fill != null) 56f else 80f; p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.DEFAULT_BOLD
            c.drawText(letter, 48f, 48f - (p.descent() + p.ascent()) / 2, p)
            return b.asImageBitmap()
        }
    }

    private fun overview(connections: List<Connection>, local: OverviewUiState = OverviewUiState()): OverviewUiState {
        val b = FakeBackend(data)
        val o = b.overview.overview(data.month).value.value!!.copy(connections = connections)
        return overviewUiState(Loadable(o), data.month, data.today, data.now, b.categories::nameOf, local = local)
    }

    private fun overviewSnap(name: String, state: OverviewUiState) {
        for (look in Look.entries) paparazzi.snap(name, look) {
            Logos {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SyncCard(state, onOpenAccounts = {}, onFix = if (state.canManageBanks) ({}) else null, ownerName = "Matt")
                }
            }
        }
    }

    private fun accountsSnap(name: String, state: AccountsUiState) {
        for (look in Look.entries) paparazzi.snap(name, look) { Logos { AccountsScreen(state, {}, {}, {}) } }
    }

    @Composable private fun Logos(content: @Composable () -> Unit) = CompositionLocalProvider(LocalBankLogos provides FakeLogos, content = content)

    @Test fun overviewSingle() = overviewSnap("overview_single_logo", overview(listOf(bcu)))

    /** A very pale brand color: a near-white plate (no hairline: it has a color). */
    @Test fun overviewSinglePale() = overviewSnap("overview_single_pale", overview(listOf(bcu.copy(brandColor = "#FBFAF9"))))

    /** Logo + brand color, logo without a color (white plate + hairline), no logo (the icon in the same slot). */
    @Test fun overviewExpanded() = overviewSnap(
        "overview_expanded_logos",
        overview(listOf(bcu, sampleFine.copy(brandColor = null), plans), OverviewUiState(banksExpanded = true)),
    )

    @Test fun overviewPinnedOwner() = overviewSnap("overview_pinned_logo", overview(listOf(bcu, sample, plans)))

    @Test fun overviewPinnedMember() = overviewSnap(
        "overview_pinned_logo_member",
        overview(listOf(bcu, sample, plans), OverviewUiState(canManageBanks = false, isMember = true, familyOwnerName = "Matt")),
    )

    @Test fun accountsSingle() = accountsSnap("accounts_single_logo", previewAccountsState(data, connections = listOf(bcu)))

    /** Connected with a logo, re-auth (keeps the warning tile), no logo. */
    @Test fun accountsExpanded() = accountsSnap("accounts_expanded_logos", previewAccountsState(data, banksExpanded = true))

    @Test fun accountsPinned() = accountsSnap("accounts_pinned_logo", previewAccountsState(data))
}
