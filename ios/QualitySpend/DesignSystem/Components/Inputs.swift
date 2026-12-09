import SwiftUI

/// Labeled text field (Android `QsTextField`): caption label above, 48pt field. Borders: hairline at rest, 2pt accent
/// focused, 2pt ink with an error line below when `error` is set (orange is reserved for over budget / re-auth).
struct QsTextField: View {
    let label: String
    @Binding var text: String
    var placeholder = ""
    var error: String? = nil
    var keyboard: UIKeyboardType = .default
    var contentType: UITextContentType? = nil
    var autocapitalization: TextInputAutocapitalization = .sentences
    var autocorrect = true
    var submitLabel: SubmitLabel = .done
    var onSubmit: () -> Void = {}
    /// Off: the label is only spoken (a column header names the field).
    var showLabel = true
    /// "$" before the text, in muted.
    var prefix: String? = nil

    @FocusState private var focused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: QsSpacing.xs + 2) {
            if showLabel { Text(label).qsStyle(QsType.captionStrong).foregroundStyle(QsColors.ink) }
            HStack(spacing: 2) {
                if let prefix { Text(prefix).qsStyle(QsType.body).foregroundStyle(QsColors.muted).accessibilityHidden(true) }
                TextField("", text: $text, prompt: Text(placeholder).foregroundStyle(QsColors.muted))
                    .qsStyle(QsType.body)
                    .foregroundStyle(QsColors.ink)
                    .keyboardType(keyboard)
                    .textContentType(contentType)
                    .textInputAutocapitalization(autocapitalization)
                    .autocorrectionDisabled(!autocorrect)
                    .submitLabel(submitLabel)
                    .onSubmit(onSubmit)
                    .focused($focused)
                    .accessibilityLabel(label)
                    .accessibilityValue(error ?? "")
            }
            .padding(.horizontal, QsSpacing.m)
            .frame(minHeight: QsSpacing.touchTarget)
            .background(QsColors.surface, in: RoundedRectangle(cornerRadius: QsRadius.control))
            .overlay {
                RoundedRectangle(cornerRadius: QsRadius.control)
                    .strokeBorder(error != nil ? QsColors.ink : focused ? QsColors.accent : QsColors.hairline, lineWidth: focused || error != nil ? 2 : 1)
            }
            .contentShape(Rectangle())
            .onTapGesture { focused = true }
            if let error { FieldError(text: error) }
        }
    }
}

/// A field's error line: ink + warning icon (orange is reserved). For groups without their own field too.
struct FieldError: View {
    let text: String

    var body: some View {
        // First-line aligned so a wrapped error (large text) keeps its icon by the first line.
        HStack(alignment: .firstTextBaseline, spacing: QsSpacing.xs) {
            QsIconView(.warning, size: 14).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 2 }
            Text(text).qsStyle(QsType.captionMedium)
        }
        .foregroundStyle(QsColors.ink)
        .accessibilityElement(children: .combine)
    }
}
