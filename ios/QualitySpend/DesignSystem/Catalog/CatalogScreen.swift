import SwiftUI

/// Every design-system piece on one page (Android `ui/designsystem/catalog`). Debug builds open it from Accounts; the
/// snapshot tests render it in light, dark and large type, so a token or component change shows up in one place.
struct CatalogScreen: View {
    var body: some View {
        ScrollView { CatalogContent() }
            .qsScreenBackground()
            .toolbar(.hidden, for: .navigationBar)
    }
}

/// The catalog's content without the scroll view (snapshot tests render it at its full height).
struct CatalogContent: View {
    @State private var field = "Chipotle"
    @State private var empty = ""

    var body: some View {
        VStack(alignment: .leading, spacing: QsSpacing.xl) {
                QsTopBar(title: "Catalog").padding(.horizontal, -QsSpacing.gutter)
                section("Colors") { colors }
                section("Type") { type }
                section("Buttons") { buttons }
                section("Inputs") {
                    QsTextField(label: "Merchant", text: $field)
                    QsTextField(label: "Email address", text: $empty, placeholder: "you@example.com", error: "Enter an email address.")
                }
                section("Surfaces and states") { states }
                section("Icons") { icons }
            }
            .padding(.horizontal, QsSpacing.gutter)
            .padding(.bottom, QsSpacing.xxl)
            .background(QsColors.ground)
    }

    private func section<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: QsSpacing.m) {
            Text(title).qsStyle(QsType.cardTitle).foregroundStyle(QsColors.ink).accessibilityAddTraits(.isHeader)
            content()
        }
    }

    private var colors: some View {
        let swatches: [(String, Color)] = [
            ("ground", QsColors.ground), ("surface", QsColors.surface), ("ink", QsColors.ink), ("muted", QsColors.muted),
            ("hairline", QsColors.hairline), ("accent", QsColors.accent), ("accentSoft", QsColors.accentSoft),
            ("warning", QsColors.warning), ("warningSoft", QsColors.warningSoft), ("success", QsColors.success),
            ("danger", QsColors.danger), ("inverse", QsColors.inverse),
        ]
        return VStack(alignment: .leading, spacing: QsSpacing.s) {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: QsSpacing.s), count: 4), spacing: QsSpacing.s) {
                ForEach(swatches, id: \.0) { name, color in
                    VStack(spacing: QsSpacing.xs) {
                        RoundedRectangle(cornerRadius: QsRadius.control).fill(color).frame(height: 40)
                            .overlay { RoundedRectangle(cornerRadius: QsRadius.control).strokeBorder(QsColors.hairline) }
                        Text(name).qsStyle(QsType.caption).foregroundStyle(QsColors.muted).lineLimit(1).minimumScaleFactor(0.7)
                    }
                }
            }
            HStack(spacing: QsSpacing.xs) {
                ForEach(QsColors.series.indices, id: \.self) { slot in Rectangle().fill(QsColors.category(slot)).frame(height: 12) }
                Rectangle().fill(QsColors.seriesOther).frame(height: 12)
            }
            .clipShape(Capsule())
            .accessibilityHidden(true)
        }
    }

    private var type: some View {
        VStack(alignment: .leading, spacing: QsSpacing.s) {
            Text("$2,219.36").qsStyle(QsType.heroAmount)
            Text("Overview").qsStyle(QsType.screenTitle)
            Text("November 2026").qsStyle(QsType.monthTitle)
            Text("Top categories").qsStyle(QsType.cardTitle)
            Text("Chipotle").qsStyle(QsType.bodyMedium)
            Text("Body text: your household budget, synced from your bank.").qsStyle(QsType.body)
            Text("Fri, Nov 27 · BCU Visa ••4417 · Posted").qsStyle(QsType.small).foregroundStyle(QsColors.muted)
            Text("Yesterday · Fri, Nov 27").qsStyle(QsType.captionStrong).foregroundStyle(QsColors.muted)
        }
        .foregroundStyle(QsColors.ink)
    }

    private var buttons: some View {
        VStack(spacing: QsSpacing.m) {
            QsPrimaryButton(text: "Mark reviewed", icon: .check) {}
            QsPrimaryButton(text: "Send sign-in link", loading: true, loadingText: "Sending…") {}
            QsPrimaryButton(text: "Save split") {}.disabled(true)
            QsInkButton(text: "Continue with Apple") {}
            QsSecondaryButton(text: "Continue with Google", size: .large) {}
            HStack(spacing: QsSpacing.m) {
                QsSecondaryButton(text: "Sync now", icon: .sync) {}
                QsSecondaryButton(text: "Edit budgets", emphasis: true) {}
            }
            HStack(spacing: QsSpacing.m) {
                QsTextButton(text: "Add split line", icon: .plus) {}
                QsTextButton(text: "Remove split", muted: true) {}
                QsIconButton(icon: .search, accessibilityLabel: "Search", outlined: true) {}
            }
            QsPrimaryButton(text: "Delete my account", destructive: true) {}
        }
    }

    private var states: some View {
        VStack(spacing: QsSpacing.m) {
            QsCard(spacing: QsSpacing.s) {
                Text("Card title").qsStyle(QsType.cardTitle).foregroundStyle(QsColors.ink)
                Text("Cards are surface with a 1pt hairline and 12pt corners.").qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
            }
            InlineErrorBanner(message: "You're offline. Try again.", onRetry: {})
            ErrorState(message: "Couldn't load. Try again.", onRetry: {})
            EmptyState(title: "Nothing to review", message: "New purchases show up here after the next sync.")
            SkeletonList(rows: 2)
            InfoNote(text: "The link can be used once. Not there? Check spam, or resend it.", icon: .clock)
            QsToast(text: "Filed under Dining out")
            HStack(spacing: QsSpacing.m) {
                LogoTile()
                IconTile { QsIconView(.bank).foregroundStyle(QsColors.ink) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var icons: some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible()), count: 8), spacing: QsSpacing.m) {
            ForEach(QsIcon.allCases, id: \.self) { icon in
                QsIconView(icon, size: 24).foregroundStyle(QsColors.ink)
            }
        }
    }
}

#Preview { CatalogScreen() }
