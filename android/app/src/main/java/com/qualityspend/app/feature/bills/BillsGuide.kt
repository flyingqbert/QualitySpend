package com.qualityspend.app.feature.bills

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
import com.qualityspend.app.feature.common.GuidePage
import com.qualityspend.app.feature.common.GuideSheet
import com.qualityspend.app.ui.designsystem.components.FieldLabel
import com.qualityspend.app.ui.designsystem.components.QsListCard
import com.qualityspend.app.ui.designsystem.components.TransactionRow
import com.qualityspend.app.ui.designsystem.components.TransactionRowModel
import com.qualityspend.app.ui.designsystem.icons.QsIcons
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.BillsGuideExample as Example
import com.qualityspend.shared.display.BillsText

/** "How to use Bills": add a card, a label fills it in, type an amount meanwhile, see what's left. */
@Composable
fun BillsGuide(onClose: () -> Unit, asSheet: Boolean = true, initialPage: Int = 0) = GuideSheet(
    title = BillsText.GUIDE_TITLE,
    pages = BillsText.guide.zip(pictures) { page, picture -> GuidePage(page.title, page.text, page.helper, picture) },
    onClose = onClose,
    asSheet = asSheet,
    initialPage = initialPage,
)

/** One per page of [BillsText.guide]. */
private val pictures: List<@Composable () -> Unit> = listOf(
    { AddPicture() },
    { LabelPicture() },
    { AmountPicture() },
    { MonthMath(Example.balanceBefore, Example.bills, Example.withholding, Example.left) },
)

@Composable
private fun Arrow(down: Boolean) =
    Icon(QsIcons.ArrowRight, contentDescription = null, tint = QsTheme.colors.muted, modifier = Modifier.size(20.dp).rotate(if (down) 90f else 0f))

/** Two things with an arrow from one to the other: side by side, or stacked at large text. */
@Composable
private fun BeforeAfter(before: @Composable (Modifier) -> Unit, after: @Composable (Modifier) -> Unit) {
    if (isLargeFontScale()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            before(Modifier.fillMaxWidth())
            Arrow(down = true)
            after(Modifier.fillMaxWidth())
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            before(Modifier.weight(1f))
            Arrow(down = false)
            after(Modifier.weight(1f))
        }
    }
}

@Composable
private fun AddPicture() =
    BeforeAfter(before = { SuggestedBillCard(Example.suggestion, onAdd = {}, onHide = {}, modifier = it) }, after = { BillCardView(Example.added, it) })

@Composable
private fun LabelPicture() {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        QsListCard {
            TransactionRow(TransactionRowModel("example", Example.PAYEE, Example.amount, Example.CATEGORY, labels = listOf(Example.label)), onClick = null)
        }
        Arrow(down = true)
        BillCardView(Example.filledIn, Modifier.fillMaxWidth(if (isLargeFontScale()) 1f else 0.6f))
    }
}

@Composable
private fun AmountPicture() = BeforeAfter(
    before = { Captioned(Example.TYPED_CAPTION, it) { BillCardView(Example.typed) } },
    after = { Captioned(Example.POSTED_CAPTION, it) { BillCardView(Example.posted) } },
)

@Composable
private fun Captioned(text: String, modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FieldLabel(text)
        content()
    }
}
