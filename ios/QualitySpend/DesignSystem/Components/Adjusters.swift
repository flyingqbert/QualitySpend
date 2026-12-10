import SwiftUI

/// A labeled slider (Android `QsSlider`): label and the formatted value over the track, then the range's end labels.
/// It snaps to `step`. Saves belong in `onRelease` (drag released, or a VoiceOver step); `onChange` is the live number.
struct QsSlider: View {
    let label: String
    let value: Double
    let valueText: String
    let range: ClosedRange<Double>
    let step: Double
    var startLabel: String? = nil
    var endLabel: String? = nil
    /// VoiceOver's value, if it should say more than `valueText` ("7% a year").
    var accessibilityValue: String? = nil
    /// Compact (Retirement's dock): the label over "7% of 15%" in a column this wide beside the track, no end labels.
    /// Stacks back to the default layout at large text.
    var sideLabelWidth: CGFloat? = nil
    /// Muted after the value in the compact layout: "of 15%".
    var valueNote: String? = nil
    let onChange: (Double) -> Void
    let onRelease: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if let sideLabelWidth, !typeSize.isLargeFontScale {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 0) {
                    Text(label).qsStyle(QsType.caption).foregroundStyle(QsColors.ink)
                    HStack(alignment: .firstTextBaseline, spacing: QsSpacing.xs) {
                        Text(valueText).qsStyle(QsType.amount).foregroundStyle(QsColors.ink)
                        if let valueNote { Text(valueNote).qsStyle(QsType.axis).foregroundStyle(QsColors.muted) }
                    }
                }
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .frame(width: sideLabelWidth, alignment: .leading)
                .accessibilityHidden(true)
                track
            }
        } else {
            stacked
        }
    }

    private var stacked: some View {
        VStack(spacing: 0) {
            HStack(spacing: QsSpacing.s) {
                Text(label).qsStyle(QsType.label).frame(maxWidth: .infinity, alignment: .leading)
                Text(valueText).qsStyle(QsType.amount)
            }
            .foregroundStyle(QsColors.ink)
            .accessibilityHidden(true)
            track
            if startLabel != nil || endLabel != nil {
                HStack {
                    Text(startLabel ?? "")
                    Spacer()
                    Text(endLabel ?? "")
                }
                .qsStyle(QsType.caption).foregroundStyle(QsColors.muted).accessibilityHidden(true)
            }
        }
    }

    private var track: some View {
        // Snapped here, not with Slider's own `step`, which draws tick marks on newer iOS.
        Slider(value: Binding(get: { value }, set: { onChange(snap($0)) }), in: range) { editing in if !editing { onRelease() } }
            .tint(QsColors.accent)
            .frame(minHeight: QsSpacing.touchTarget)
            .accessibilityLabel(label)
            .accessibilityValue(accessibilityValue ?? valueText)
            .accessibilityAdjustableAction { direction in
                onChange(snap(value + (direction == .increment ? step : -step)))
                onRelease()
            }
    }

    private func snap(_ v: Double) -> Double {
        let s = range.lowerBound + ((v - range.lowerBound) / step).rounded() * step
        return min(max(s, range.lowerBound), range.upperBound)
    }
}

/// − value + (Android `QsStepper`): two 48pt outlined buttons around the value. Each tap is a change on its own (the
/// caller saves it). A button at its end is off and dimmed.
struct QsStepper: View {
    let value: String
    let label: String
    var valueDescription: String? = nil
    var canDecrement = true
    var canIncrement = true
    let onDecrement: () -> Void
    let onIncrement: () -> Void

    var body: some View {
        HStack(spacing: QsSpacing.xs) {
            QsIconButton(icon: .minus, accessibilityLabel: "Fewer, \(label)", outlined: true, action: onDecrement)
                .disabled(!canDecrement).opacity(canDecrement ? 1 : 0.38)
            Text(value).qsStyle(QsType.amount).foregroundStyle(QsColors.ink).lineLimit(1).frame(minWidth: 56)
                .accessibilityLabel("\(label), \(valueDescription ?? value)")
                .accessibilityAddTraits(.updatesFrequently)
            QsIconButton(icon: .plus, accessibilityLabel: "More, \(label)", outlined: true, action: onIncrement)
                .disabled(!canIncrement).opacity(canIncrement ? 1 : 0.38)
        }
    }
}
