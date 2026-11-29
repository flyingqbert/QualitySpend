package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/**
 * First-run "nothing linked yet" card with the primary Link-your-bank action. Used on Accounts
 * (no connections) and on Overview (no data yet), so linking is 1 tap from either.
 * [preparing] shows "Opening Plaid…" while the link token is being created.
 */
@Composable
fun LinkBankCard(
    onLink: () -> Unit,
    modifier: Modifier = Modifier,
    preparing: Boolean = false,
    title: String = "Link your bank",
    body: String = "Connect BCU Visa (or any bank) through Plaid. Do it once; every device sees it.",
) {
    val c = QsTheme.colors
    QsCard(modifier) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconTile(size = 48.dp, background = c.accentSoft, border = null) {
                Icon(QsIcons.Bank, contentDescription = null, tint = c.accent, modifier = Modifier.size(24.dp))
            }
            Text(title, style = QsTheme.type.cardTitle, color = c.ink, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
            Text(body, style = QsTheme.type.small, color = c.muted, textAlign = TextAlign.Center)
            QsPrimaryButton(
                title, onLink, Modifier.fillMaxWidth().padding(top = 8.dp), icon = QsIcons.Plus, size = QsButtonSize.Medium,
                loading = preparing, loadingText = "Opening Plaid…",
            )
        }
    }
}
