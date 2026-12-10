import SwiftUI
@preconcurrency import Shared

/// The goal sheet: progress, what's next, the main actions, history.
struct GoalDetailSheet: View {
    let detail: GoalDetailState
    var model: GoalsModel? = nil
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        QsSheetContent(title: detail.name, subtitle: subtitle, onClose: { model?.closeSheet() }) {
            VStack(alignment: .leading, spacing: QsSpacing.l) {
                progress
                if detail.savingPaused {
                    InfoNote(text: "Saving is paused. Nothing is set aside until you resume, and missed months aren't made up. Your amount and schedule are kept.", icon: .pause)
                }
                if let increase = detail.increaseText { InfoNote(text: increase, icon: .sync) }
                actions
                history
            }
        }
    }

    private var subtitle: String {
        if detail.paused { return "Saving paused" }
        return detail.accountText.map { "In \($0)" } ?? "No account: pick one to keep saving"
    }

    private var progress: some View {
        VStack(alignment: .leading, spacing: QsSpacing.s) {
            (Text(detail.savedText).foregroundStyle(QsColors.ink) + Text(" \(detail.ofText)").foregroundStyle(QsColors.muted))
                .qsStyle(QsType.monthTitle).monospacedDigit()
                .contentTransition(.numericText())
                .animation(.easeOut(duration: 0.4), value: detail.savedText)
            BudgetProgressBar(
                progress: detail.progress, over: false, label: detail.barLabel, stateDescription: detail.barState, height: 8,
                muted: detail.savingPaused
            )
            if detail.reached {
                HStack(spacing: 6) {
                    QsIconView(.checkCircle, size: 18)
                    Text(detail.progressLine).qsStyle(QsType.bodyStrong)
                }
                .foregroundStyle(QsColors.accent)
            } else {
                Text(detail.progressLine).qsStyle(QsType.caption).foregroundStyle(QsColors.muted).monospacedDigit()
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(detail.accessibilityText)
    }

    // MARK: Actions

    private var completeNote: String { detail.freesText.map { "Stops saving and frees \($0) for spending." } ?? "Stops saving." }

    /// Saving: Add money (primary) + Take money out, then Edit / Mark complete. Reached: Mark complete is the next step
    /// (primary) + Take money out, then Edit / Add money. Completed: Reopen, then Edit.
    @ViewBuilder private var actions: some View {
        if detail.completed {
            QsPrimaryButton(text: "Reopen", icon: .sync, size: .medium) { model?.reopen() }
        } else if detail.reached {
            VStack(alignment: .leading, spacing: 6) {
                pair(QsPrimaryButton(text: "Mark complete", icon: .check, size: .medium) { model?.markComplete() })
                HelperText(text: completeNote)
                // Spent it? Paying for the purchase from this goal leaves it out of budgets (Transactions › purchase).
                HelperText(text: "Bought it? Open the purchase and tap Pay from savings.").padding(.top, QsSpacing.xs)
            }
        } else {
            VStack(spacing: QsSpacing.s) {
                pair(QsPrimaryButton(text: "Add money", icon: .plus, size: .medium) { model?.openMoney(takeOut: false) })
                if detail.canPause {
                    QsSecondaryButton(text: detail.savingPaused ? "Resume saving" : "Pause saving", icon: detail.savingPaused ? .play : .pause) {
                        model?.togglePause()
                    }
                }
            }
        }
        QsListCard {
            if detail.paused {
                NavigationRow(title: "Pick an account", icon: .bank, accent: true) { model?.edit() }
                QsDivider()
            }
            NavigationRow(title: "Edit", icon: .edit) { model?.edit() }
            if detail.reached {
                QsDivider()
                NavigationRow(title: "Add money", icon: .plus, showChevron: false) { model?.openMoney(takeOut: false) }
            } else if !detail.completed {
                QsDivider()
                NavigationRow(title: "Mark complete", subtitle: completeNote, icon: .checkCircle, showChevron: false) { model?.markComplete() }
            }
        }
    }

    /// The primary action beside "Take money out" (stacked at large text).
    @ViewBuilder private func pair(_ primary: QsPrimaryButton) -> some View {
        let takeOut = QsSecondaryButton(text: "Take money out", icon: .minus) { model?.openMoney(takeOut: true) }.disabled(!detail.canTakeOut)
        if typeSize.isLargeFontScale {
            VStack(spacing: QsSpacing.s) { primary; takeOut }
        } else {
            HStack(spacing: QsSpacing.s) { primary; takeOut }
        }
    }

    // MARK: History

    private var history: some View {
        VStack(alignment: .leading, spacing: QsSpacing.s) {
            SectionHeader(text: "History")
            if let error = detail.historyError {
                InlineErrorBanner(message: error, onRetry: { model?.reloadHistory() })
            } else if detail.historyLoading {
                SkeletonList(rows: 3)
            } else if detail.history.isEmpty {
                HelperText(text: "Nothing set aside yet.")
            } else {
                QsListCard {
                    ForEach(Array(detail.history.enumerated()), id: \.element.id) { i, row in
                        if i > 0 { QsDivider() }
                        HistoryItem(row: row, enabled: !detail.completed) { model?.openEntry(row.id) }
                    }
                    if detail.historyMore > 0 || detail.historyShowAll {
                        QsDivider()
                        NavigationRow(title: detail.historyShowAll ? "Show all" : "Show all (\(detail.historyMore))", showChevron: false) { model?.showAll() }
                    }
                }
            }
            if let error = detail.historyMoreError {
                InlineErrorBanner(message: error, onRetry: { model?.loadMoreHistory() })
            } else if detail.historyLoadingMore {
                SkeletonList(rows: 2)
            } else if detail.historyHasMore {
                // Everything shown and older pages left: the next page loads as the end scrolls near.
                Color.clear.frame(height: 1)
                    .onGeometryChange(for: Bool.self) { $0.frame(in: .global).minY < UIScreen.main.bounds.height + 200 } action: {
                        if $0 { model?.loadMoreHistory() }
                    }
                    .id(detail.history.count)
            }
        }
    }
}

/// One ledger line; tapping it offers "Remove this entry" (not while it's still saving, or on a completed goal).
private struct HistoryItem: View {
    let row: HistoryRow
    let enabled: Bool
    let onOpen: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if enabled && !row.pending {
            Button(action: onOpen) { content(chevron: true) }
                .buttonStyle(QsPressStyle())
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(row.accessibilityText)
                .accessibilityHint("Options for \(row.title)")
                .accessibilityAddTraits(.isButton)
        } else {
            content(chevron: false).accessibilityElement(children: .ignore).accessibilityLabel(row.accessibilityText)
        }
    }

    private func content(chevron: Bool) -> some View {
        HStack(spacing: QsSpacing.s) {
            VStack(alignment: .leading, spacing: 0) {
                if typeSize.isLargeFontScale {
                    title
                    amount
                } else {
                    HStack { title.frame(maxWidth: .infinity, alignment: .leading); amount }
                }
                Text(row.caption).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if chevron { QsIconView(.chevronRight, size: 16).foregroundStyle(QsColors.muted) }
        }
        .padding(.leading, QsSpacing.l)
        .padding(.trailing, chevron ? 6 : QsSpacing.l)
        .padding(.vertical, QsSpacing.s)
        .frame(minHeight: 56)
        .contentShape(Rectangle())
    }

    private var title: some View { Text(row.title).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink) }
    private var amount: some View { MoneyText(text: row.amount, style: QsType.bodyMedium, muted: !row.added) }
}
