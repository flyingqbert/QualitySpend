import SwiftUI

/// Radii from the visual language: 12 cards, 8 controls, pill chips (Android `QsShapes`).
enum QsRadius {
    static let card: CGFloat = 12
    static let control: CGFloat = 8
    static let sheet: CGFloat = 16
}

/// 8pt rhythm (4 for tight inline gaps), as Android `QsSpacing`.
enum QsSpacing {
    static let xxs: CGFloat = 2
    static let xs: CGFloat = 4
    static let s: CGFloat = 8
    static let m: CGFloat = 12
    static let l: CGFloat = 16
    static let xl: CGFloat = 24
    static let xxl: CGFloat = 32
    /// Horizontal screen gutter.
    static let gutter: CGFloat = 16
    /// Minimum touch target: Android's 48, above the HIG's 44, so both apps lay out alike.
    static let touchTarget: CGFloat = 48
    static let hairline: CGFloat = 1
}

extension DynamicTypeSize {
    /// At large text sizes rows stack (text full width, action below) instead of squeezing words beside a button.
    /// Android stacks at 1.3× font scale; on iOS that is from xxxLarge (~1.35× at body) up. One threshold everywhere.
    var isLargeFontScale: Bool { self >= .xxxLarge }
}

/// True in previews and snapshot tests: spinners render a still frame instead of animating.
private struct StaticVisualsKey: EnvironmentKey {
    static let defaultValue = false
}

extension EnvironmentValues {
    var qsStaticVisuals: Bool {
        get { self[StaticVisualsKey.self] }
        set { self[StaticVisualsKey.self] = newValue }
    }
}
