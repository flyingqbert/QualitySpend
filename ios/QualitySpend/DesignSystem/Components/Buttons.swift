import SwiftUI

/// Button sizes (Android `QsButtonSize`). Every size keeps a ≥ 48pt touch target.
enum QsButtonSize {
    /// Full-width primary actions ("Mark reviewed", "Continue with Google"): 52pt.
    case large
    /// Standard: 48pt.
    case medium
    /// Compact inline actions ("Sync now"): 48pt tall, tighter padding.
    case small

    var minHeight: CGFloat { self == .large ? 52 : 48 }
    var horizontalPadding: CGFloat {
        switch self {
        case .large: 20
        case .medium: 16
        case .small: 12
        }
    }
}

/// Filled accent button. One per screen: the main action. `destructive` (danger fill) only confirms what can't be undone.
struct QsPrimaryButton: View {
    let text: String
    var icon: QsIcon? = nil
    var size: QsButtonSize = .large
    var loading = false
    /// Replaces `text` while loading ("Sending…"); also announced.
    var loadingText: String? = nil
    var destructive = false
    var accessibilityLabel: String? = nil
    let action: () -> Void

    var body: some View {
        QsButtonBase(
            text: text, icon: icon, size: size, loading: loading, loadingText: loadingText,
            container: destructive ? QsColors.danger : QsColors.accent, content: destructive ? QsColors.onDanger : QsColors.onAccent,
            border: nil, style: size == .large ? QsType.button : QsType.bodyStrong, accessibilityLabel: accessibilityLabel, action: action
        )
    }
}

/// Surface + hairline button. `emphasis` = accent text; `muted` = muted text and icon, matching the quieter text around it
/// (a suggested bill's Add); otherwise ink ("Sync now", "Continue with Google").
struct QsSecondaryButton: View {
    let text: String
    var icon: QsIcon? = nil
    /// A brand mark from the asset catalog, drawn in its own colors ("Continue with Google"'s G), in place of `icon`.
    var logo: Image? = nil
    var emphasis = false
    var muted = false
    var size: QsButtonSize = .medium
    var loading = false
    var loadingText: String? = nil
    var accessibilityLabel: String? = nil
    let action: () -> Void

    var body: some View {
        let style: QsTextStyle = switch size {
        case .large: QsType.button
        case .medium: emphasis ? QsType.bodyStrong : QsType.bodyMedium
        case .small: QsType.label
        }
        QsButtonBase(
            text: text, icon: icon, logo: logo, size: size, loading: loading, loadingText: loadingText,
            container: QsColors.surface, content: emphasis ? QsColors.accent : muted ? QsColors.muted : QsColors.ink,
            border: QsColors.hairline, style: style, accessibilityLabel: accessibilityLabel, action: action
        )
    }
}

/// Ink-filled button ("Continue with Apple").
struct QsInkButton: View {
    let text: String
    var icon: QsIcon? = nil
    /// A brand mark from the asset catalog (Apple's logo, a template image: it takes the button's text color).
    var logo: Image? = nil
    var loading = false
    var loadingText: String? = nil
    var accessibilityLabel: String? = nil
    let action: () -> Void

    var body: some View {
        QsButtonBase(
            text: text, icon: icon, logo: logo, size: .large, loading: loading, loadingText: loadingText,
            container: QsColors.inverse, content: QsColors.onInverse, border: nil,
            style: QsType.button, accessibilityLabel: accessibilityLabel, action: action
        )
    }
}

/// Borderless text button: accent, `muted`, or `destructive` (danger text, wins over muted).
/// `mutedWhenDisabled`: while disabled show readable muted text, for labels that carry information ("Resend in 0:24").
struct QsTextButton: View {
    let text: String
    var icon: QsIcon? = nil
    var muted = false
    var mutedWhenDisabled = false
    var destructive = false
    var accessibilityLabel: String? = nil
    let action: () -> Void

    @Environment(\.isEnabled) private var isEnabled

    var body: some View {
        let quiet = !isEnabled && mutedWhenDisabled
        let tint = destructive ? QsColors.danger : (muted || quiet) ? QsColors.muted : QsColors.accent
        QsButtonBase(
            text: text, icon: icon, size: .small, loading: false, loadingText: nil,
            container: .clear, content: tint, border: nil, style: muted ? QsType.label : QsType.bodyStrong,
            accessibilityLabel: accessibilityLabel, disabledOpacity: mutedWhenDisabled ? 1 : 0.45, fill: false, action: action
        )
    }
}

/// Icon-only button (48pt). `accessibilityLabel` is required: it is the button's only label.
struct QsIconButton: View {
    let icon: QsIcon
    let accessibilityLabel: String
    var outlined = false
    /// Outlined as a filled 12pt square instead of a circle, to match a dropdown button beside it (Overview's month).
    var squared = false
    var tint: Color = QsColors.ink
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            QsIconView(icon, size: 22)
                .frame(width: QsSpacing.touchTarget, height: QsSpacing.touchTarget)
                .background { if squared { RoundedRectangle(cornerRadius: QsRadius.control).fill(QsColors.surface) } }
                .overlay {
                    if squared {
                        RoundedRectangle(cornerRadius: QsRadius.control).strokeBorder(QsColors.hairline, lineWidth: 1)
                    } else if outlined {
                        Circle().strokeBorder(QsColors.hairline, lineWidth: 1)
                    }
                }
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .foregroundStyle(tint)
        .accessibilityLabel(accessibilityLabel)
    }
}

/// ‹ or › beside a month or year title: a 56pt outlined square; off at either end (the chevron fades to the hairline).
struct StepButton: View {
    let icon: QsIcon
    let label: String
    let enabled: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            QsIconView(icon, size: 22)
                .foregroundStyle(enabled ? QsColors.ink : QsColors.hairline)
                .frame(width: QsSpacing.touchTarget + 8, height: QsSpacing.touchTarget + 8)
                .background(QsColors.surface, in: RoundedRectangle(cornerRadius: QsRadius.control))
                .overlay { RoundedRectangle(cornerRadius: QsRadius.control).strokeBorder(QsColors.hairline) }
        }
        .buttonStyle(QsPressStyle())
        .disabled(!enabled)
        .accessibilityLabel(label)
    }
}

private struct QsButtonBase: View {
    let text: String
    let icon: QsIcon?
    var logo: Image? = nil
    let size: QsButtonSize
    let loading: Bool
    let loadingText: String?
    let container: Color
    let content: Color
    let border: Color?
    let style: QsTextStyle
    let accessibilityLabel: String?
    var disabledOpacity: Double = 0.45
    /// Filled buttons take the full width (wrap in `.fixedSize()` to hug); text buttons hug their label.
    var fill = true
    let action: () -> Void

    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.qsStaticVisuals) private var staticVisuals

    var body: some View {
        let shown = loading ? (loadingText ?? text) : text
        Button {
            if !loading { action() }
        } label: {
            HStack(spacing: QsSpacing.s) {
                if loading {
                    QsSpinner(size: 18, lineWidth: 2, still: staticVisuals)
                } else if let logo {
                    logo.resizable().scaledToFit().frame(width: 20, height: 20).accessibilityHidden(true)
                } else if let icon {
                    QsIconView(icon, size: 20)
                }
                Text(shown).qsStyle(style).multilineTextAlignment(.center).padding(.vertical, 12)
            }
            .padding(.horizontal, size.horizontalPadding)
            .frame(maxWidth: fill ? .infinity : nil, minHeight: size.minHeight)
            .foregroundStyle(content)
            .background(container, in: RoundedRectangle(cornerRadius: QsRadius.control))
            .overlay {
                if let border { RoundedRectangle(cornerRadius: QsRadius.control).strokeBorder(border, lineWidth: 1) }
            }
            .contentShape(RoundedRectangle(cornerRadius: QsRadius.control))
            .opacity(isEnabled ? 1 : disabledOpacity)
        }
        .buttonStyle(QsPressStyle())
        .accessibilityLabel(accessibilityLabel.map { loading ? (loadingText ?? $0) : $0 } ?? shown)
        .accessibilityValue(loading ? "In progress" : "")
    }
}

/// A button that also does something when held (`onHold` nil: just a button). It times the button's own pressed state and
/// adds no gesture, so scrolling and a row's swipe work as on any button: both end the press, and with it the hold. The
/// finger lifting after a hold isn't a tap. `canHold` is asked when the time is up (false: the row is being swiped).
struct QsHoldButton<Label: View>: View {
    let action: () -> Void
    var onHold: (() -> Void)? = nil
    var canHold: () -> Bool = { true }
    @ViewBuilder let label: Label
    @State private var timer: Task<Void, Never>?
    @State private var held = false
    static var holdTime: Duration { .milliseconds(450) }

    var body: some View {
        Button {
            if held { held = false } else { action() }
        } label: {
            label
        }
        .buttonStyle(QsPressStyle(onPress: pressed))
        .onDisappear { timer?.cancel() }
    }

    private func pressed(_ down: Bool) {
        timer?.cancel()
        if down {
            held = false
            guard let onHold else { return }
            timer = Task {
                try? await Task.sleep(for: Self.holdTime)
                guard !Task.isCancelled, canHold() else { return }
                held = true
                onHold()
            }
        } else if held {
            // The finger may have left the row, and then no tap comes to clear it.
            timer = Task {
                try? await Task.sleep(for: .milliseconds(100))
                if !Task.isCancelled { held = false }
            }
        }
    }
}

/// Pressed state: a light dim, no scale (calm, like Android's ripple-free surfaces).
/// `onPress`: told when the press starts and ends.
struct QsPressStyle: ButtonStyle {
    var onPress: ((Bool) -> Void)? = nil

    func makeBody(configuration: Configuration) -> some View {
        configuration.label.opacity(configuration.isPressed ? 0.7 : 1)
            .onChange(of: configuration.isPressed) { onPress?(configuration.isPressed) }
    }
}

/// A circular spinner in the current foreground style. `still` draws a fixed 70% arc (previews and snapshots).
struct QsSpinner: View {
    var size: CGFloat = 18
    var lineWidth: CGFloat = 2
    var still = false
    @State private var turning = false

    var body: some View {
        Circle()
            .trim(from: 0, to: 0.7)
            .stroke(style: StrokeStyle(lineWidth: lineWidth, lineCap: .round))
            .frame(width: size, height: size)
            .rotationEffect(.degrees(turning ? 360 : 0))
            .onAppear {
                guard !still else { return }
                withAnimation(.linear(duration: 0.9).repeatForever(autoreverses: false)) { turning = true }
            }
            .accessibilityHidden(true)
    }
}

/// A row that splits its width by weights (Android `Modifier.weight`): Cancel 1, Save 2 in a bottom bar.
struct QsWeightedRow: Layout {
    var weights: [CGFloat]
    var spacing: CGFloat = QsSpacing.m

    private func widths(_ total: CGFloat, count: Int) -> [CGFloat] {
        let w = (0..<count).map { weights.indices.contains($0) ? weights[$0] : 1 }
        let sum = w.reduce(0, +)
        let free = max(total - spacing * CGFloat(max(count - 1, 0)), 0)
        return w.map { free * $0 / sum }
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let total = proposal.width ?? 320
        let ws = widths(total, count: subviews.count)
        let h = zip(subviews, ws).map { $0.sizeThatFits(ProposedViewSize(width: $1, height: nil)).height }.max() ?? 0
        return CGSize(width: total, height: h)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX
        for (view, w) in zip(subviews, widths(bounds.width, count: subviews.count)) {
            view.place(at: CGPoint(x: x, y: bounds.minY), proposal: ProposedViewSize(width: w, height: bounds.height))
            x += w + spacing
        }
    }
}
