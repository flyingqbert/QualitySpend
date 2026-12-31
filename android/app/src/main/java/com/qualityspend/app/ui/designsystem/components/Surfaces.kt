package com.qualityspend.app.ui.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme

/**
 * A dashed 1dp rounded border (Pending chip, Uncategorized chip, "Example state" card, "Add label").
 * Drawn on top of the content's background so it reads like CSS `border: 1px dashed`.
 */
fun Modifier.dashedBorder(color: Color, cornerRadius: Dp, width: Dp = 1.dp, dash: Dp = 3.dp, gap: Dp = 3.dp): Modifier =
    drawWithContent {
        drawContent()
        val stroke = width.toPx()
        val inset = stroke / 2
        val radius = cornerRadius.toPx().coerceAtMost(size.minDimension / 2)
        drawRoundRect(
            color = color,
            topLeft = Offset(inset, inset),
            size = Size(size.width - stroke, size.height - stroke),
            cornerRadius = CornerRadius(radius - inset, radius - inset),
            style = Stroke(width = stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash.toPx(), gap.toPx()))),
        )
    }

/** The standard card: surface fill, 1dp hairline, 12dp radius, no shadow. */
@Composable
fun QsCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(QsTheme.spacing.l),
    dashed: Boolean = false,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    background: Color = QsTheme.colors.surface,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = QsTheme.shapes.card
    val colors = QsTheme.colors
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(background)
            .then(
                if (dashed) Modifier.dashedBorder(colors.muted, 12.dp) else Modifier.border(1.dp, colors.hairline, shape),
            )
            .then(
                if (onClick != null) Modifier.clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick) else Modifier,
            )
            .padding(contentPadding),
        content = content,
    )
}

/** A card whose children are rows separated by hairlines (use [QsDivider] between rows). */
@Composable
fun QsListCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    QsCard(modifier = modifier, contentPadding = PaddingValues(0.dp), content = content)
}

/** A [QsListCard] with one [row] per item and a hairline between rows (none after the last). */
@Composable
fun <T> QsListCard(items: List<T>, modifier: Modifier = Modifier, row: @Composable (T) -> Unit) {
    QsListCard(modifier) {
        items.forEachIndexed { i, item ->
            row(item)
            if (i < items.lastIndex) QsDivider()
        }
    }
}

@Composable
fun QsDivider(modifier: Modifier = Modifier, startIndent: Dp = 0.dp) {
    Box(
        modifier
            .padding(start = startIndent)
            .fillMaxWidth()
            .height(1.dp)
            .background(QsTheme.colors.hairline),
    )
}

/** A rounded tile behind a leading icon (account card: 40dp, ground fill, hairline). */
@Composable
fun IconTile(
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    shape: Shape = QsTheme.shapes.control,
    background: Color = QsTheme.colors.ground,
    border: Color? = QsTheme.colors.hairline,
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(background)
            .then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** The app mark: ink tile with the pie glyph (same as web). */
@Composable
fun LogoTile(size: Dp = 56.dp) {
    val c = QsTheme.colors
    IconTile(size = size, shape = QsTheme.shapes.card, background = c.inverse, border = null) {
        Icon(QsIcons.Budgets, contentDescription = null, tint = c.onInverse, modifier = Modifier.size(size * 30 / 56))
    }
}
