package com.qualityspend.app.feature.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qualityspend.app.R
import com.qualityspend.app.ui.designsystem.components.BankLogoTile
import com.qualityspend.app.ui.designsystem.components.BankTileSize
import com.qualityspend.app.ui.designsystem.components.ConnectionState
import com.qualityspend.app.ui.designsystem.components.ConnectionStatusText
import com.qualityspend.app.ui.designsystem.components.QsButtonSize
import com.qualityspend.app.ui.designsystem.components.QsIconButton
import com.qualityspend.app.ui.designsystem.components.QsSecondaryButton
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.BankLogoModel
import com.qualityspend.shared.display.BanksSummary
import com.qualityspend.shared.display.BanksTone

/**
 * One bank as a row (Overview's account card; the pinned re-auth rows under the connected banks summary on both
 * screens): muted bank icon, title and compact status, then Fix (re-auth, [onFix] set) or the chevron button
 * ([onOpen] set). A member's re-auth row passes no [onFix].
 *
 * [pinned]: a row under the summary: at 1.5× its Fix moves under the text, start-aligned (today's rows keep their
 * layout). [showSyncPaused]: Accounts' pinned rows say "Needs re-auth · syncing paused".
 * [indented]: Overview's expanded summary rows: plain status rows (no [onFix], no [onOpen]) whose icon lines up under
 * the summary header's title. [logo]: the bank's logo tile (shared `AccountsDisplay.bankLogo`) in the 28dp leading slot,
 * also on re-auth rows (the ⚠ status text carries the state); null or not loaded: the muted bank icon in that slot.
 */
@Composable
fun SyncRow(
    title: String,
    state: ConnectionState,
    detail: String?,
    fixing: Boolean,
    onFix: (() -> Unit)?,
    fixLabel: String,
    onOpen: (() -> Unit)?,
    openLabel: String = "",
    pinned: Boolean = false,
    showSyncPaused: Boolean = false,
    indented: Boolean = false,
    logo: BankLogoModel? = null,
) {
    val c = QsTheme.colors
    val reauth = state == ConnectionState.NeedsReauth
    val shownDetail = if (reauth && showSyncPaused) stringResource(R.string.accounts_syncing_paused) else detail
    val text = @Composable { m: Modifier ->
        Column(m.semantics(mergeDescendants = true) {}) {
            Text(title, style = QsTheme.type.bodyMedium, color = c.ink)
            ConnectionStatusText(state, detail = shownDetail, compact = true)
        }
    }
    val fix = @Composable {
        QsSecondaryButton(
            stringResource(R.string.overview_fix),
            onClick = { onFix?.invoke() },
            size = QsButtonSize.Small,
            loading = fixing,
            loadingText = stringResource(R.string.overview_opening_plaid),
            accessibilityLabel = fixLabel,
        )
    }
    // Indented rows at 1.5× top-align like the summary header: the 28dp slot centered on the title's first line.
    val slot = BankTileSize.Row.tile
    val topAligned = indented && isLargeFontScale()
    val iconTop = if (topAligned) with(LocalDensity.current) { ((QsTheme.type.bodyMedium.lineHeight.toDp() - slot) / 2).coerceAtLeast(0.dp) } else 0.dp
    // The bank's logo tile, or today's 22dp icon centered in the same 28dp slot (titles line up either way).
    val icon = @Composable {
        BankLogoTile(logo, BankTileSize.Row, Modifier.padding(top = iconTop)) {
            Icon(QsIcons.Accounts, contentDescription = null, tint = c.muted, modifier = Modifier.size(22.dp))
        }
    }
    if (pinned && reauth && onFix != null && isLargeFontScale()) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                icon()
                text(Modifier.weight(1f))
            }
            // Under the text: the 28dp slot plus the 12dp gap.
            Box(Modifier.padding(start = slot + 12.dp).heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) { fix() }
        }
        return
    }
    Row(
        // Indented: the header's 16dp inset + its 22dp icon + the 12dp gap.
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = if (indented) 50.dp else 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = if (topAligned) Alignment.Top else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        icon()
        text(Modifier.weight(1f))
        when {
            reauth && onFix != null -> fix()
            onOpen != null -> QsIconButton(QsIcons.ChevronRight, contentDescription = openLabel, onClick = onOpen, outlined = true)
        }
    }
}

/** The connected banks summary's status line: "✓ Connected · synced 3 hours ago" or "⚠ 1 of 3 needs attention · syncing…". */
@Composable
fun BanksStatusLine(summary: BanksSummary, compact: Boolean, modifier: Modifier = Modifier) {
    ConnectionStatusText(
        if (summary.tone == BanksTone.Attention) ConnectionState.NeedsReauth else ConnectionState.Connected,
        modifier,
        detail = summary.detail,
        compact = compact,
        label = summary.status,
    )
}

/** A member's note under the pinned re-auth rows: "Matt can reconnect it / them in Accounts." */
@Composable
fun OwnerFixesNote(count: Int, ownerName: String, modifier: Modifier = Modifier) {
    Text(
        stringResource(if (count > 1) R.string.family_owner_fixes_many else R.string.family_owner_fixes, ownerName),
        style = QsTheme.type.caption,
        color = QsTheme.colors.ink,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    )
}
