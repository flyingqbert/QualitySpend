import SwiftUI

/// The type scale from the wireframes (Android `QsTypography`, px → pt 1:1 at the 390pt design width).
/// Space Grotesk 600 for headings, Inter for body. Every style scales with Dynamic Type (`relativeTo:`).
struct QsTextStyle: Sendable {
    let font: Font
    /// Extra space between lines (line height minus the font's own), so text matches Android's line heights.
    let lineSpacing: CGFloat
    let tracking: CGFloat
    let tabular: Bool
}

enum QsType {
    // Bundled fonts (SIL OFL 1.1, licenses in Resources/Fonts). The Space Grotesk file is a static 600 cut whose
    // PostScript name kept the source's "Light"; it is the semibold.
    private static let grotesk = "SpaceGrotesk-Light"
    private static let interRegular = "Inter-Regular"
    private static let interMedium = "Inter-Medium"
    private static let interSemiBold = "Inter-SemiBold"

    private static func heading(_ size: CGFloat, _ lineHeight: CGFloat, tracking em: CGFloat = 0, relativeTo: Font.TextStyle, tabular: Bool = false) -> QsTextStyle {
        QsTextStyle(font: .custom(grotesk, size: size, relativeTo: relativeTo), lineSpacing: size * (lineHeight - 1.2), tracking: em * size, tabular: tabular)
    }

    private static func body(_ size: CGFloat, _ face: String, _ lineHeight: CGFloat = 1.4, relativeTo: Font.TextStyle = .body, tabular: Bool = false) -> QsTextStyle {
        QsTextStyle(font: .custom(face, size: size, relativeTo: relativeTo), lineSpacing: size * (lineHeight - 1.21), tracking: 0, tabular: tabular)
    }

    /// Sign-in wordmark, 40.
    static let brand = heading(40, 1.05, tracking: -0.02, relativeTo: .largeTitle)
    /// Hero amount ("$2,219.36"), 34, tabular.
    static let heroAmount = heading(34, 1.1, relativeTo: .largeTitle, tabular: true)
    /// Screen title ("Overview"), 26.
    static let screenTitle = heading(26, 1.15, tracking: -0.01, relativeTo: .title)
    /// Detail header merchant / amount, 24.
    static let detailTitle = heading(24, 1.2, relativeTo: .title2, tabular: true)
    /// Month switcher title, 18.
    static let monthTitle = heading(18, 1.3, relativeTo: .title3)
    /// Card title ("Top categories"), 17.
    static let cardTitle = heading(17, 1.3, relativeTo: .headline)
    /// Group heading inside a card, 15.
    static let groupTitle = heading(15, 1.3, relativeTo: .subheadline)

    /// Sign-in tagline, 18.
    static let lead = body(18, interRegular, 1.45, relativeTo: .title3)
    /// Default body text, 15.
    static let body = body(15, interRegular)
    /// Row titles, 15/500.
    static let bodyMedium = body(15, interMedium)
    /// Emphasis, 15/600.
    static let bodyStrong = body(15, interSemiBold)
    /// Primary buttons, 16/600.
    static let button = body(16, interSemiBold, relativeTo: .callout)
    /// Secondary buttons, filter chips, metadata, 14/500.
    static let label = body(14, interMedium, relativeTo: .subheadline)
    /// 14/600.
    static let labelStrong = body(14, interSemiBold, relativeTo: .subheadline)
    /// 14/400.
    static let small = body(14, interRegular, relativeTo: .subheadline)
    /// The emphasized part of a small line ("$742.18" of $900), 14/500. Inter is bundled per weight, so `.bold()` can't make it.
    static let smallMedium = body(14, interMedium, relativeTo: .subheadline)
    /// Helper lines, 13/400.
    static let caption = body(13, interRegular, relativeTo: .footnote)
    /// Status chips, tab labels, 13/500.
    static let captionMedium = body(13, interMedium, relativeTo: .footnote)
    /// Section headers, field labels, 13/600.
    static let captionStrong = body(13, interSemiBold, relativeTo: .footnote)
    /// Row amount, 15/600 tabular.
    static let amount = body(15, interSemiBold, tabular: true)
    /// A card's main amounts, 17 (Retirement's balances).
    static let amountLarge = body(17, interSemiBold, tabular: true)
    /// Chart axis labels, 11.
    static let axis = body(11, interRegular, relativeTo: .caption2, tabular: true)
}

extension View {
    /// Applies a QualitySpend text style (font, line spacing, tracking, tabular figures).
    func qsStyle(_ style: QsTextStyle) -> some View {
        self
            .font(style.tabular ? style.font.monospacedDigit() : style.font)
            .lineSpacing(max(0, style.lineSpacing))
            .tracking(style.tracking)
    }
}
