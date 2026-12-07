package com.qualityspend.app.feature.accounts

import androidx.compose.runtime.Immutable
import com.qualityspend.app.feature.common.Hideable
import com.qualityspend.shared.display.AccountGroup
import com.qualityspend.shared.display.Plan529Display
import com.qualityspend.shared.display.Plan529Edits
import com.qualityspend.shared.display.Plan529Section
import com.qualityspend.shared.display.Plan529ValueRow
import com.qualityspend.shared.display.Plan529View
import com.qualityspend.shared.display.Plan529ViewKind
import com.qualityspend.shared.display.group
import com.qualityspend.shared.model.Account
import kotlinx.datetime.YearMonth

/**
 * A 529 account's "Projection" section of the settings sheet (design/529-projection/projection.md §2–§3). What shows and
 * every word come from shared [Plan529Display.section] / [Plan529Display.view]; the app adds Hide balances (one peek
 * group) and the table toggle.
 */
@Immutable
data class Plan529SectionModel(
    val accountId: String,
    val section: Plan529Section,
    /** The chart card and summary, plus a member's values: one Hide balances peek group. Null: a member before setup. */
    val shown: Hideable<Plan529Shown>?,
    val showTable: Boolean = false,
)

/** [view]: chart, readout, summary and table; [values]: a member's read-only rows (the monthly amount masks). */
@Immutable
data class Plan529Shown(val view: Plan529View?, val values: List<Plan529ValueRow>?)

/** Null unless [account] is a 529. */
internal fun plan529Section(
    account: Account,
    form: AccountSettingsForm,
    today: YearMonth,
    editable: Boolean,
    ownerName: String?,
    hideBalances: Boolean?,
    peeking: AccountsPeek?,
): Plan529SectionModel? {
    val edits = Plan529Edits(form.growthDragBp, form.contributionText, form.contributionError, form.drawStartOpen)
    val section = Plan529Display.section(account.group == AccountGroup.Plans529, account.plan529, editable, ownerName, today, edits) ?: return null
    val shown = if (!section.showView) null else Hideable.of(hideBalances, peeking == AccountsPeek.Projection(account.id)) { v ->
        Plan529Shown(
            view = Plan529Display.view(section.chartPlan, account.balance, today, v),
            values = if (section.showMemberValues) account.plan529?.let { Plan529Display.memberValues(it, v) } else null,
        )
    }
    // The Eye only where something is masked: a chart, or a member's monthly amount.
    val masksSomething = shown != null && (shown.value.view?.kind == Plan529ViewKind.Projection || shown.value.values != null)
    return Plan529SectionModel(account.id, section, shown?.copy(peekable = shown.peekable && masksSomething), form.showPlanTable)
}
