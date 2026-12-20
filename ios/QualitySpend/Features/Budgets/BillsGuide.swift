import SwiftUI
@preconcurrency import Shared

/// "How to use Bills": add a card, a label fills it in, type an amount meanwhile, see what's left. Words from shared
/// `BillsText.guide`; the pictures are the real components with `BillsGuideExample`'s made-up household.
struct BillsGuide: View {
    let onClose: () -> Void
    var initialPage = 0
    var onNaturalHeight: ((CGFloat) -> Void)? = nil
    var onScrolls: ((Bool) -> Void)? = nil

    var body: some View {
        let pictures: [AnyView] = [AnyView(AddPicture()), AnyView(LabelPicture()), AnyView(AmountPicture()), AnyView(MathPicture())]
        let pages = zip(BillsText.shared.guide, pictures).map { GuidePage(title: $0.title, text: $0.text, helper: $0.helper, picture: $1) }
        GuideSheet(title: BillsText.shared.GUIDE_TITLE, pages: pages, initialPage: initialPage, onClose: onClose, onNaturalHeight: onNaturalHeight, onScrolls: onScrolls)
    }
}

private typealias Example = BillsGuideExample

private struct Arrow: View {
    let down: Bool

    var body: some View {
        QsIconView(.arrowRight, size: 20).foregroundStyle(QsColors.muted).rotationEffect(.degrees(down ? 90 : 0))
    }
}

/// Two things with an arrow from one to the other: side by side, or stacked at large text.
private struct BeforeAfter<Before: View, After: View>: View {
    @ViewBuilder let before: Before
    @ViewBuilder let after: After
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if typeSize.isLargeFontScale {
            VStack(spacing: QsSpacing.s) {
                before
                Arrow(down: true)
                after
            }
        } else {
            HStack(spacing: QsSpacing.s) {
                before.frame(maxWidth: .infinity)
                Arrow(down: false)
                after.frame(maxWidth: .infinity)
            }
        }
    }
}

private struct AddPicture: View {
    var body: some View {
        BeforeAfter {
            SuggestedBillCard(suggestion: Example.shared.suggestion)
        } after: {
            BillCardView(card: Example.shared.added)
        }
    }
}

private struct LabelPicture: View {
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let e = Example.shared
        VStack(spacing: QsSpacing.s) {
            QsListCard {
                TransactionRow(model: TransactionRowModel(
                    id: "example", merchant: e.PAYEE, amount: e.amount, category: e.CATEGORY, uncategorized: false, pending: false,
                    needsReview: false, splitCategories: nil, splitCount: 0, labels: [e.label], paidFrom: nil, note: nil
                ))
            }
            Arrow(down: true)
            HalfWidth(half: !typeSize.isLargeFontScale) { BillCardView(card: e.filledIn) }
        }
    }
}

private struct AmountPicture: View {
    var body: some View {
        BeforeAfter {
            captioned(Example.shared.TYPED_CAPTION) { BillCardView(card: Example.shared.typed) }
        } after: {
            captioned(Example.shared.POSTED_CAPTION) { BillCardView(card: Example.shared.posted) }
        }
    }

    private func captioned(_ text: String, @ViewBuilder _ content: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            FieldLabel(text: text)
            content()
        }
    }
}

private struct MathPicture: View {
    var body: some View {
        let e = Example.shared
        MonthMath(before: e.balanceBefore, bills: e.bills, withholding: e.withholding, left: e.left)
    }
}

/// Its content centered at half the width it's offered (or all of it).
private struct HalfWidth: Layout {
    let half: Bool

    private func width(_ offered: CGFloat) -> CGFloat { half ? offered / 2 : offered }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let offered = proposal.width ?? 0
        let h = subviews.first?.sizeThatFits(ProposedViewSize(width: width(offered), height: nil)).height ?? 0
        return CGSize(width: offered, height: h)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        subviews.first?.place(at: CGPoint(x: bounds.midX, y: bounds.minY), anchor: .top, proposal: ProposedViewSize(width: width(bounds.width), height: nil))
    }
}
