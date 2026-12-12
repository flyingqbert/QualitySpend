import SwiftUI
@preconcurrency import Shared

/// Overview › Upcoming (plan §3.1), after Top categories: "About $2,356 in the next 30 days", then the server's card rows
/// (at most 1 Late, 4 in all). A row opens the series sheet; "See all" opens the Upcoming screen. No warning color for
/// Late: the subtitle's first word says it. At large text the header stacks like the Saving card's and each amount
/// moves under its subtitle. What shows in each state is shared `upcomingCard`.
struct UpcomingCard: View {
    let card: UpcomingCardModel
    var onSeeAll: () -> Void = {}
    var onOpenSeries: (String) -> Void = { _ in }
    var onRetry: () -> Void = {}
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        QsListCard {
            if typeSize.isLargeFontScale {
                VStack(alignment: .leading, spacing: 2) {
                    heading
                    // Lined up with the text: the button's own padding is pulled back.
                    seeAll.fixedSize().padding(.leading, -QsSpacing.m)
                }
                .padding(.horizontal, QsSpacing.l).padding(.top, QsSpacing.m)
            } else {
                HStack {
                    heading.frame(maxWidth: .infinity, alignment: .leading)
                    seeAll.fixedSize()
                }
                .padding(.leading, QsSpacing.l).padding(.trailing, QsSpacing.xs).padding(.top, QsSpacing.xs)
            }
            if let error = card.error {
                VStack(alignment: .leading, spacing: 0) {
                    Text(error).qsStyle(QsType.small).foregroundStyle(QsColors.muted)
                        .fixedSize(horizontal: false, vertical: true)
                    QsTextButton(
                        text: UpcomingDisplay.shared.TRY_AGAIN,
                        accessibilityLabel: String(localized: "upcoming_retry_a11y", defaultValue: "Try loading upcoming charges again"),
                        action: onRetry
                    )
                    .fixedSize().padding(.leading, -QsSpacing.m)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, QsSpacing.l).padding(.bottom, QsSpacing.xs)
            }
            // A list from another day being refetched: one placeholder row, never an empty card.
            if card.refetching { UpcomingRefetchingRow() }
            ForEach(Array(card.rows.enumerated()), id: \.element.id) { i, row in
                if i > 0 { QsDivider() }
                UpcomingRow(row: row, onOpen: onOpenSeries)
            }
            // Nothing due in 30 days: under the header, or under a Late row (with a hairline between).
            if let empty = card.emptyText {
                if !card.rows.isEmpty { QsDivider() }
                Text(empty).qsStyle(QsType.small).foregroundStyle(QsColors.muted)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(EdgeInsets(top: card.rows.isEmpty ? QsSpacing.xs : QsSpacing.m, leading: QsSpacing.l, bottom: QsSpacing.l, trailing: QsSpacing.l))
            }
        }
        .animation(reduceMotion ? nil : .easeOut(duration: 0.25), value: card.rows.map(\.id))
    }

    private var heading: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(UpcomingDisplay.shared.TITLE).qsStyle(QsType.cardTitle).foregroundStyle(QsColors.ink).accessibilityAddTraits(.isHeader)
            if let total = card.total {
                Text(total).qsStyle(QsType.small).foregroundStyle(QsColors.muted).monospacedDigit()
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private var seeAll: some View {
        QsTextButton(text: UpcomingDisplay.shared.SEE_ALL, accessibilityLabel: UpcomingDisplay.shared.SEE_ALL_LABEL, action: onSeeAll)
    }
}

/// A series row (card and screen): merchant, subtitle, amount; one VoiceOver element with the shared spoken sentence.
struct UpcomingRow: View {
    let row: UpcomingRowModel
    let onOpen: (String) -> Void

    var body: some View {
        NavigationRow(title: row.merchant, subtitle: row.subtitle, amount: row.amount) { onOpen(row.id) }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(row.accessibilityText)
            .accessibilityHint(UpcomingDisplay.shared.SHOW_DETAILS)
            .accessibilityAddTraits(.isButton)
    }
}

/// A row-shaped placeholder (one VoiceOver element: "Loading upcoming charges").
private struct UpcomingRefetchingRow: View {
    var body: some View {
        HStack {
            VStack(alignment: .leading, spacing: QsSpacing.s) {
                Capsule().fill(QsColors.hairline).frame(width: 140, height: 12)
                Capsule().fill(QsColors.ground).frame(width: 96, height: 10)
            }
            Spacer()
            Capsule().fill(QsColors.hairline).frame(width: 56, height: 12)
        }
        .padding(.horizontal, QsSpacing.l)
        .padding(.vertical, QsSpacing.m)
        .frame(minHeight: 56)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(String(localized: "upcoming_loading", defaultValue: "Loading upcoming charges"))
    }
}
