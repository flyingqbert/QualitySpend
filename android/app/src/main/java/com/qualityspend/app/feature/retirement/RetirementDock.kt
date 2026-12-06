package com.qualityspend.app.feature.retirement

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qualityspend.app.R
import com.qualityspend.app.feature.common.AmountsPeekButton
import com.qualityspend.app.feature.common.Hideable
import com.qualityspend.app.feature.common.PeekFade
import androidx.compose.foundation.layout.Spacer
import com.qualityspend.app.ui.designsystem.components.ExpandableNavigationRow
import com.qualityspend.app.ui.designsystem.components.LocalSnackbarClearance
import com.qualityspend.app.ui.designsystem.components.MoneyText
import com.qualityspend.app.ui.designsystem.components.QsDivider
import com.qualityspend.app.ui.designsystem.components.QsSlider
import com.qualityspend.app.ui.designsystem.components.QsTextButton
import com.qualityspend.app.ui.designsystem.components.sliderSteps
import com.qualityspend.app.ui.designsystem.theme.QsTheme
import com.qualityspend.app.ui.designsystem.theme.TabularNumbers
import com.qualityspend.app.ui.designsystem.theme.isLargeFontScale
import com.qualityspend.shared.display.RetirementDisplay
import com.qualityspend.shared.model.RetirementMath
import kotlin.math.roundToInt

/**
 * Both income views from when everyone draws (after tax large, before tax small), the "28% tax" link and the two
 * return sliders. At 1.5× font it collapses: two after-tax rows, the start month and tax link, and "Returns 7% · 5%"
 * that expands the sliders. Snackbars sit above it. Hide balances: the four amounts are one peek group; its Eye ends the
 * 48dp tax line, so the dock doesn't grow. Masked, the amounts aren't a live region (a slider says its own value).
 */
@Composable
internal fun RetirementDock(
    item: Hideable<DockModel>,
    expanded: Boolean,
    onAction: (RetirementAction) -> Unit,
    modifier: Modifier = Modifier,
    onPeek: () -> Unit = {},
) {
    val d = item.value
    val c = QsTheme.colors
    val large = isLargeFontScale()
    val clearance = LocalSnackbarClearance.current
    val density = LocalDensity.current
    val owner = remember { Any() }
    DisposableEffect(clearance) { onDispose { clearance.remove(owner) } }
    val income = d.income
    Column(
        modifier
            .onSizeChanged { with(density) { clearance.set(owner, it.height.toDp()) } }
            .fillMaxWidth()
            .background(c.surface),
    ) {
        QsDivider()
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp)) {
            val spendDown = stringResource(R.string.retirement_spend_down)
            val keep = stringResource(R.string.retirement_keep_principal)
            val amounts = if (item.hidden) {
                // Masked: read on focus with "hidden" for each amount (shared); no live region.
                Modifier.semantics(mergeDescendants = true) { contentDescription = income.amountsDescription }
            } else {
                // Real (off, or a peek: announced once): the sentence as a polite live region.
                Modifier.semantics(mergeDescendants = true) {
                    contentDescription = income.liveDescription
                    liveRegion = LiveRegionMode.Polite
                }
            }
            val eye = @Composable { AmountsPeekButton(item, onPeek, Modifier.offset(x = 12.dp)) }
            if (large) {
                PeekFade(item, amounts.padding(top = 4.dp)) { m ->
                    Column {
                        CompactIncomeRow(spendDown, m.income.spendDownAfterTax)
                        CompactIncomeRow(keep, m.income.keepPrincipalAfterTax)
                    }
                }
                TaxLine(income.compactFromPrefix, income.taxLink, income.taxLinkDescription, onAction, eye)
            } else {
                TaxLine(income.fromPrefix, income.taxLink, income.taxLinkDescription, onAction, eye)
                PeekFade(item, amounts.padding(bottom = 8.dp)) { m ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        IncomeColumn(spendDown, m.income.spendDownAfterTax, m.income.spendDownBeforeTax, Modifier.weight(1f))
                        IncomeColumn(keep, m.income.keepPrincipalAfterTax, m.income.keepPrincipalBeforeTax, Modifier.weight(1f))
                    }
                }
            }
        }
        if (large) {
            QsDivider()
            ExpandableNavigationRow(
                title = stringResource(R.string.retirement_returns),
                expanded = expanded,
                onToggle = { onAction(RetirementAction.ToggleReturns) },
                trailing = d.returnsSummary,
            ) {
                ReturnSliders(d, onAction)
            }
        } else {
            QsDivider()
            ReturnSliders(d, onAction)
        }
    }
}

/** "Per month from Jul 2041, after [28% tax]", then [trailing] (the Hide balances Eye) at the row's end. */
@Composable
internal fun TaxLine(
    prefix: String,
    link: String,
    linkDescription: String,
    onAction: (RetirementAction) -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(prefix, style = QsTheme.type.caption, color = QsTheme.colors.muted)
        QsTextButton(
            link,
            onClick = { onAction(RetirementAction.OpenTax) },
            accessibilityLabel = linkDescription,
            modifier = Modifier.offset(x = (-8).dp),
        )
        if (trailing != null) {
            Spacer(Modifier.weight(1f))
            trailing()
        }
    }
}

@Composable
internal fun IncomeColumn(label: String, afterTax: String, beforeTax: String, modifier: Modifier) {
    val c = QsTheme.colors
    Column(modifier) {
        Text(label, style = QsTheme.type.captionMedium, color = c.ink)
        MoneyText(afterTax, style = QsTheme.type.detailTitle)
        Text(beforeTax, style = QsTheme.type.caption.copy(fontFeatureSettings = TabularNumbers), color = c.muted)
    }
}

@Composable
internal fun CompactIncomeRow(label: String, afterTax: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = QsTheme.type.body, color = QsTheme.colors.ink, modifier = Modifier.weight(1f))
        MoneyText(afterTax, style = QsTheme.type.monthTitle.copy(fontSize = 20.sp))
    }
}

@Composable
internal fun ReturnSliders(d: DockModel, onAction: (RetirementAction) -> Unit) {
    val release = { onAction(RetirementAction.ReleaseReturns) }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = if (isLargeFontScale()) 0.dp else 6.dp, bottom = 4.dp)) {
        ReturnSlider(stringResource(R.string.retirement_before_retirement), d.roiBeforeBp, d.roiBeforeText, RetirementMath.ROI_BEFORE_MAX_BP, release) {
            onAction(RetirementAction.DragReturnBefore(it))
        }
        ReturnSlider(stringResource(R.string.retirement_after_retirement), d.roiAfterBp, d.roiAfterText, RetirementMath.ROI_AFTER_MAX_BP, release) {
            onAction(RetirementAction.DragReturnAfter(it))
        }
    }
}

/** Drags recompute on device; the value saves on release (no Undo). */
@Composable
internal fun ReturnSlider(label: String, bp: Int, text: String, maxBp: Int, onRelease: () -> Unit, onDrag: (Int) -> Unit) {
    // At large text the sliders sit in the collapsed dock's Returns row: no 0% / 15% row under each (the value says it).
    val large = isLargeFontScale()
    QsSlider(
        label = label,
        value = bp / 100f,
        valueText = text,
        onValueChange = { onDrag((it * 100).roundToInt()) },
        valueRange = 0f..maxBp / 100f,
        steps = sliderSteps(0, maxBp, RetirementMath.ROI_STEP_BP),
        startLabel = if (large) null else "0%",
        endLabel = if (large) null else RetirementDisplay.percent(maxBp),
        onValueChangeFinished = onRelease,
        accessibilityValue = stringResource(R.string.retirement_return_value, text),
        sideLabelWidth = 118.dp,
        valueNote = stringResource(R.string.retirement_return_of, RetirementDisplay.percent(maxBp)),
    )
}
