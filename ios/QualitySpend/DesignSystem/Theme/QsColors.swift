import SwiftUI
import UIKit

/// QualitySpend color tokens: the same values and roles as Android's `QsColors` (light = the approved wireframe palette;
/// dark derived, every text/background pair ≥ 4.5:1). Each token resolves light or dark from the trait collection.
///
/// Use roles, never raw hex, in screens:
/// - `warning`/`warningSoft` ONLY for over budget (incl. a bill's Left below $0), needs re-auth and Free to spend below $0.
/// - `success` ONLY for Connected and Fully allocated.
/// - `danger`/`onDanger` ONLY for actions that can't be undone (Delete account).
/// - `series` ONLY for the Budgets spending bar and the squares tying rows to it; `people` ONLY for Retirement.
/// - Never signal state with color alone: pair it with an icon and words.
enum QsColors {
    static let ground = dyn(0xF6F6F3, 0x111214)
    static let surface = dyn(0xFFFFFF, 0x1B1C1F)
    static let ink = dyn(0x17181A, 0xECECEA)
    static let muted = dyn(0x55575C, 0xA4A6AB)
    static let hairline = dyn(0xDADBD6, 0x35373B)
    static let accent = dyn(0x2153C4, 0x8FADF2)
    static let accentSoft = dyn(0xE6ECFA, 0x1F2B4A)
    static let onAccent = dyn(0xFFFFFF, 0x0F1A33)
    static let warning = dyn(0xA9480A, 0xF2A46E)
    static let warningSoft = dyn(0xFBEBDD, 0x3A2416)
    static let danger = dyn(0xB3261E, 0xF2B8B5)
    static let onDanger = dyn(0xFFFFFF, 0x601410)
    static let success = dyn(0x1E6B45, 0x6FCB9B)
    static let inverse = dyn(0x17181A, 0xECECEA)
    static let onInverse = dyn(0xFFFFFF, 0x17181A)
    static let scrim = Color(UIColor { $0.userInterfaceStyle == .dark ? UIColor(white: 0, alpha: 0.6) : rgb(0x17181A, alpha: 0.4) })

    /// Category chart colors by the server's color slot (0...9). Validated for color-vision deficiency; orange and red
    /// are left out so they never read as warning or danger.
    static let series: [Color] = [
        dyn(0x2A78D6, 0x3987E5), dyn(0x1BAF7A, 0x199E70), dyn(0xEDA100, 0xC98500),
        dyn(0xE87BA4, 0xD55181), dyn(0x008300, 0x0CA30C), dyn(0x6250D6, 0x9085E9),
        dyn(0x0097B2, 0x1AA9C4), dyn(0xB23FC2, 0xBF5FD0), dyn(0x8A9A00, 0x98AA12), dyn(0x9B3B74, 0xA6488A),
    ]
    static let seriesOther = dyn(0x9C9A92, 0x6E7075)
    /// Retirement person colors by slot (0, 1): violet and green; dark lifts the green to keep 3:1 on the surface.
    static let people: [Color] = [dyn(0x6250D6, 0x9085E9), dyn(0x1BAF7A, 0x2DBA86)]

    static func category(_ slot: Int?) -> Color { slot.flatMap { series.indices.contains($0) ? series[$0] : nil } ?? seriesOther }
    static func person(_ slot: Int) -> Color { people.indices.contains(slot) ? people[slot] : seriesOther }

    private static func dyn(_ light: UInt32, _ dark: UInt32) -> Color {
        Color(UIColor { $0.userInterfaceStyle == .dark ? rgb(dark) : rgb(light) })
    }

    static func rgb(_ hex: UInt32, alpha: CGFloat = 1) -> UIColor {
        UIColor(
            red: CGFloat((hex >> 16) & 0xFF) / 255, green: CGFloat((hex >> 8) & 0xFF) / 255,
            blue: CGFloat(hex & 0xFF) / 255, alpha: alpha
        )
    }
}
