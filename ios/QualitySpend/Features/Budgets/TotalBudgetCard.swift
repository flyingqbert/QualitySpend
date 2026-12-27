import SwiftUI
@preconcurrency import Shared

/// Budgets › Spending, directly under the month switcher and above the spending bar: every category budget added up for the selected month
/// (design/total-budget/plan.md §2a; Android `TotalBudgetCard`). Not tappable: the rows below are the drill-down.
/// All text comes from shared `TotalBudgetModel`.
struct TotalBudgetCard: View {
    let model: TotalBudgetModel
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        QsCard(spacing: QsSpacing.s) {
            Text("Total budget").qsStyle(QsType.captionMedium).foregroundStyle(QsColors.muted)
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityAddTraits(.isHeader)
            BudgetProgressBar(progress: model.progress, over: model.over, label: model.barLabel, stateDescription: model.barState, height: 10)
            // Amounts and caption are one VoiceOver stop: "$2,184.37 of $2,800, 78%, $615.63 left. Sum of all 7 category budgets."
            VStack(alignment: .leading, spacing: QsSpacing.xs) {
                if typeSize.isLargeFontScale {
                    spent
                    left
                } else {
                    ViewThatFits(in: .horizontal) {
                        HStack { spent.frame(maxWidth: .infinity, alignment: .leading); left }
                        VStack(alignment: .leading, spacing: QsSpacing.xs) { spent; left }
                    }
                }
                // Verbatim: a category name like "*Fun*" or "100%" is shown as stored, never as Markdown.
                Text(verbatim: model.caption).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(Text(verbatim: model.accessibilityText))
        }
    }

    private var spent: some View {
        (Text(verbatim: model.spentText).font(QsType.smallMedium.font).foregroundStyle(QsColors.ink)
            + Text(verbatim: " \(model.ofText)").foregroundStyle(QsColors.muted))
            .qsStyle(QsType.small).monospacedDigit()
    }

    @ViewBuilder private var left: some View {
        if model.over { OverByText(text: model.leftText, style: QsType.small) } else {
            Text(verbatim: model.leftText).qsStyle(QsType.small).foregroundStyle(QsColors.muted).monospacedDigit().lineLimit(1)
        }
    }
}
