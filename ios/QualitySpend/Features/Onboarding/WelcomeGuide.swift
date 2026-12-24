import SwiftUI
@preconcurrency import Shared

/// "Getting started" (design/onboarding/plan.md §2): five pages in a `GuideSheet`, words from shared `WelcomeText` /
/// `welcomePages`, the header's Skip from `welcomeSkip`, the last page's footer from `welcomeFinish` for this phone's
/// permission. The pictures are the app's own components with `WelcomeGuideExample`'s made-up household.
struct WelcomeGuide: View {
    let pages: [WelcomePage]
    /// This phone's notification permission (nil before the first read: reads as not granted).
    let permission: PermissionStatus?
    /// × on the last page, Not now, plain Skip, Done: every way out but the primary button.
    let onClose: () -> Void
    /// The last page's primary button.
    let onFinish: (WelcomeFinishAction) -> Void
    /// Every page that opens (the first included): reaching the alerts page counts as seen.
    var onPage: (Int) -> Void = { _ in }
    var initialPage = 0
    var onNaturalHeight: ((CGFloat) -> Void)? = nil
    var onScrolls: ((Bool) -> Void)? = nil

    var body: some View {
        let finish = WelcomeGuideKt.welcomeFinish(permission: permission, platform: .phone)
        let guidePages = pages.map { page in
            // The permission's note joins the alerts page's text (Blocked, Quiet, Granted).
            let text = page.kind == .alerts ? [page.text, finish.note].compactMap { $0 }.joined(separator: " ") : page.text
            return GuidePage(title: page.title, text: text, helper: page.helper, picture: picture(page.kind))
        }
        GuideSheet(
            title: WelcomeText.shared.TITLE, pages: guidePages, initialPage: initialPage, onClose: onClose,
            onNaturalHeight: onNaturalHeight, onScrolls: onScrolls,
            skip: { i in
                WelcomeGuideKt.welcomeSkip(page: Int32(i), permission: permission, platform: .phone).map {
                    GuideSkip(label: $0.label, spokenLabel: $0.spokenLabel, jumpTo: $0.jumpToPage.map { Int(truncating: $0) })
                }
            },
            finish: GuideFinish(
                primary: finish.primary, onPrimary: { onFinish(finish.action) },
                secondary: finish.secondary, onSecondary: onClose
            ),
            closeLabel: WelcomeText.shared.CLOSE_SPOKEN, onPage: onPage
        )
    }

    private func picture(_ kind: WelcomePageKind) -> AnyView {
        switch kind {
        case .bank: AnyView(BankPicture())
        case .review: AnyView(ReviewPicture())
        case .rules: AnyView(RulesPicture())
        case .budgetsAndBills: AnyView(BudgetsPicture())
        case .alerts: AnyView(AlertPicture())
        }
    }
}

private typealias Example = WelcomeGuideExample

/// Page 1: the banks card's bank row (the generic bank tile, never a real logo) and two purchases just in.
private struct BankPicture: View {
    var body: some View {
        VStack(spacing: QsSpacing.s) {
            QsListCard {
                HStack(spacing: QsSpacing.m) {
                    IconTile { QsIconView(.bank, size: 22).foregroundStyle(QsColors.ink) }
                    VStack(alignment: .leading, spacing: 4) {
                        Text(Example.shared.BANK_NAME).qsStyle(QsType.bodyStrong).foregroundStyle(QsColors.ink)
                        ConnectionStatusText(state: .connected, compact: true)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(QsSpacing.l)
            }
            GuideArrow(down: true)
            QsListCard {
                ForEach(Array(Example.shared.justIn.enumerated()), id: \.offset) { i, row in
                    if i > 0 { QsDivider() }
                    TransactionRow(model: row)
                }
            }
        }
    }
}

/// Page 2: the purchase, the detail screen's categories (one picked, with its check), then Mark reviewed.
private struct ReviewPicture: View {
    var body: some View {
        let e = Example.shared
        VStack(spacing: QsSpacing.s) {
            QsListCard { TransactionRow(model: e.toReview) }
            GuideArrow(down: true)
            QsListCard {
                ForEach(Array(e.categories.enumerated()), id: \.offset) { i, name in
                    if i > 0 { QsDivider() }
                    OptionRow(title: name, selected: name == e.PICKED) {}
                }
            }
            GuideArrow(down: true)
            QsPrimaryButton(text: e.MARK_REVIEWED) {}
        }
    }
}

/// Page 3: the rule, and the purchase it filed (no Needs review).
private struct RulesPicture: View {
    var body: some View {
        let e = Example.shared
        VStack(spacing: QsSpacing.s) {
            QsListCard { RuleRow(rule: e.rule, numberWidth: "1", reordering: false, actions: RulesActions()) }
            GuideArrow(down: true)
            QsListCard { TransactionRow(model: e.filed) }
        }
    }
}

/// Page 4: two budgets, both under budget, and one bill card.
private struct BudgetsPicture: View {
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let e = Example.shared
        VStack(spacing: QsSpacing.s) {
            QsListCard {
                ForEach(Array(e.budgets.enumerated()), id: \.offset) { i, row in
                    if i > 0 { QsDivider() }
                    BudgetProgressRow(model: row, showRollover: false)
                }
            }
            HStack {
                BillCardView(card: e.bill).frame(maxWidth: typeSize.isLargeFontScale ? .infinity : 180)
                Spacer(minLength: 0)
            }
        }
    }
}

/// Page 5: an example notification (over budget), drawn as a card. No switches.
private struct AlertPicture: View {
    var body: some View {
        let alert = Example.shared.alert
        QsCard {
            HStack(alignment: .top, spacing: QsSpacing.m) {
                IconTile { QsIconView(.bell, size: 22).foregroundStyle(QsColors.ink) }
                VStack(alignment: .leading, spacing: 2) {
                    Text(alert.title).qsStyle(QsType.bodyStrong).foregroundStyle(QsColors.ink)
                    Text(alert.body).qsStyle(QsType.small).foregroundStyle(QsColors.muted)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
    }
}
