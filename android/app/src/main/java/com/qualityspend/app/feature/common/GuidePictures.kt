package com.qualityspend.app.feature.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale

// Pieces for a [GuideSheet] page's picture (How to use Bills, Getting started).

/** A muted arrow from one thing to the next: right, or [down]. Decorative. */
@Composable
fun GuideArrow(down: Boolean) =
    Icon(QsIcons.ArrowRight, contentDescription = null, tint = QsTheme.colors.muted, modifier = Modifier.size(20.dp).rotate(if (down) 90f else 0f))

/** Two things with an arrow from one to the other: side by side, or stacked at large text. */
@Composable
fun BeforeAfter(before: @Composable (Modifier) -> Unit, after: @Composable (Modifier) -> Unit) {
    if (isLargeFontScale()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            before(Modifier.fillMaxWidth())
            GuideArrow(down = true)
            after(Modifier.fillMaxWidth())
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            before(Modifier.weight(1f))
            GuideArrow(down = false)
            after(Modifier.weight(1f))
        }
    }
}
