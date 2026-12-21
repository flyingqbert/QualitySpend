import SwiftUI

/// Labeled text field (Android `QsTextField`): caption label above, 48pt field. Borders: hairline at rest, 2pt accent
/// focused, 2pt ink with an error line below when `error` is set (orange is reserved for over budget / re-auth).
struct QsTextField: View {
    let label: String
    @Binding var text: String
    var placeholder = ""
    var error: String? = nil
    /// Off: only the border shows the error (an inline field whose group prints it below).
    var showErrorText = true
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
    /// Rewrites the text on every edit ("kbsf3" → "KBSF-3"). A SwiftUI TextField drops keystrokes when its text is
    /// rewritten mid-edit, so a formatted field is a UITextField that formats before the edit lands.
    var format: ((String) -> String)? = nil
    /// Off: `format` only limits a name or a number, so typing is as in a plain field (words capitalized, autocorrect, the
    /// cursor stays put) until it changes something. On: a code, in capitals, cursor at the end.
    var formatsCode = true
    /// The field gained or lost focus (a field that saves on blur).
    var onFocusChange: (Bool) -> Void = { _ in }

    @FocusState private var focused: Bool
    /// The formatted field's focus (a UITextField, outside FocusState).
    @State private var editing = false

    var body: some View {
        VStack(alignment: .leading, spacing: QsSpacing.xs + 2) {
            if showLabel { Text(label).qsStyle(QsType.captionStrong).foregroundStyle(QsColors.ink) }
            HStack(spacing: 2) {
                if let prefix { Text(prefix).qsStyle(QsType.body).foregroundStyle(QsColors.muted).accessibilityHidden(true) }
                if let format {
                    FormattingTextField(
                        text: $text, focused: $editing, placeholder: placeholder, format: format, code: formatsCode, keyboard: keyboard,
                        onSubmit: onSubmit
                    )
                    .frame(minHeight: QsSpacing.touchTarget)
                    .accessibilityLabel(label)
                    .accessibilityValue(error ?? "")
                } else {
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
            }
            .padding(.horizontal, QsSpacing.m)
            .frame(minHeight: QsSpacing.touchTarget)
            .background(QsColors.surface, in: RoundedRectangle(cornerRadius: QsRadius.control))
            .overlay {
                RoundedRectangle(cornerRadius: QsRadius.control)
                    .strokeBorder(error != nil ? QsColors.ink : focused || editing ? QsColors.accent : QsColors.hairline, lineWidth: focused || editing || error != nil ? 2 : 1)
            }
            .contentShape(Rectangle())
            .onTapGesture { if format != nil { editing = true } else { focused = true } }
            if let error, showErrorText { FieldError(text: error) }
        }
        .onChange(of: focused || editing) { _, on in onFocusChange(on) }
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

/// A field that opens a picker (Android `QsSelectField`): label, the picked value (or a muted prompt) and a chevron.
struct QsSelectField: View {
    let label: String
    let value: String
    /// Nothing picked yet: `value` is the prompt.
    var placeholder = false
    var error: String? = nil
    let action: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: QsSpacing.xs + 2) {
            Text(label).qsStyle(QsType.captionStrong).foregroundStyle(QsColors.ink).accessibilityHidden(true)
            Button(action: action) {
                HStack(spacing: QsSpacing.s) {
                    Text(value).qsStyle(QsType.body).foregroundStyle(placeholder ? QsColors.muted : QsColors.ink)
                        .multilineTextAlignment(.leading)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    QsIconView(.chevronDown, size: 18).foregroundStyle(QsColors.muted)
                }
                .padding(.horizontal, QsSpacing.m)
                .frame(minHeight: QsSpacing.touchTarget)
                .background(QsColors.surface, in: RoundedRectangle(cornerRadius: QsRadius.control))
                .overlay {
                    RoundedRectangle(cornerRadius: QsRadius.control)
                        .strokeBorder(error != nil ? QsColors.ink : QsColors.hairline, lineWidth: error != nil ? 2 : 1)
                }
            }
            .buttonStyle(QsPressStyle())
            .accessibilityLabel("\(label), \(value)")
            if let error { FieldError(text: error) }
        }
    }
}

/// QsTextField's formatted mode: a UITextField that applies `format` inside the edit, Inter 15 scaled with Dynamic Type.
/// `code`: all caps, no autocorrect, caret at the end.
private struct FormattingTextField: UIViewRepresentable {
    @Binding var text: String
    @Binding var focused: Bool
    let placeholder: String
    let format: (String) -> String
    let code: Bool
    let keyboard: UIKeyboardType
    let onSubmit: () -> Void

    func makeUIView(context: Context) -> UITextField {
        let field = UITextField()
        let base = UIFont(name: "Inter-Regular", size: 15) ?? .systemFont(ofSize: 15)
        field.font = UIFontMetrics(forTextStyle: .body).scaledFont(for: base)
        field.adjustsFontForContentSizeCategory = true
        field.textColor = UIColor(QsColors.ink)
        field.attributedPlaceholder = NSAttributedString(string: placeholder, attributes: [.foregroundColor: UIColor(QsColors.muted)])
        field.keyboardType = keyboard
        field.autocapitalizationType = code ? .allCharacters : .words
        if code {
            field.autocorrectionType = .no
            field.spellCheckingType = .no
        } else {
            field.addTarget(context.coordinator, action: #selector(Coordinator.changed), for: .editingChanged)
        }
        field.returnKeyType = .done
        field.delegate = context.coordinator
        field.setContentHuggingPriority(.defaultLow, for: .horizontal)
        field.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        return field
    }

    func updateUIView(_ field: UITextField, context: Context) {
        context.coordinator.parent = self
        if field.text != text { field.text = text }
        if focused, !field.isFirstResponder { DispatchQueue.main.async { field.becomeFirstResponder() } }
    }

    func makeCoordinator() -> Coordinator { Coordinator(parent: self) }

    @MainActor
    final class Coordinator: NSObject, UITextFieldDelegate {
        var parent: FormattingTextField

        init(parent: FormattingTextField) { self.parent = parent }

        func textField(_ field: UITextField, shouldChangeCharactersIn range: NSRange, replacementString string: String) -> Bool {
            let current = field.text ?? ""
            guard let r = Range(range, in: current) else { return false }
            let edited = current.replacingCharacters(in: r, with: string)
            var next = parent.format(edited)
            if !parent.code {
                // UIKit makes an edit that needs no change, or is still being composed (`changed` follows).
                if next == edited || field.markedTextRange != nil { return true }
                put(next, in: field, caret: range.location + string.utf16.count)
                return false
            }
            // Deleting just the dash would put it straight back: delete the character before it too.
            if string.isEmpty, next == current, range.location > 0 {
                let shorter = String(current.prefix(max(0, range.location - 1)))
                next = parent.format(shorter + current.dropFirst(range.location + range.length))
            }
            field.text = next
            let end = field.endOfDocument
            field.selectedTextRange = field.textRange(from: end, to: end)
            if parent.text != next { parent.text = next }
            return false
        }

        @objc func changed(_ field: UITextField) {
            let text = field.text ?? ""
            let next = parent.format(text)
            if next == text || field.markedTextRange != nil {
                parent.text = text
            } else {
                put(next, in: field, caret: field.offset(from: field.beginningOfDocument, to: field.selectedTextRange?.end ?? field.endOfDocument))
            }
        }

        private func put(_ text: String, in field: UITextField, caret: Int) {
            field.text = text
            if let at = field.position(from: field.beginningOfDocument, offset: min(caret, text.utf16.count)) {
                field.selectedTextRange = field.textRange(from: at, to: at)
            }
            parent.text = text
        }

        func textFieldDidBeginEditing(_ field: UITextField) { if !parent.focused { parent.focused = true } }
        func textFieldDidEndEditing(_ field: UITextField) { if parent.focused { parent.focused = false } }

        func textFieldShouldReturn(_ field: UITextField) -> Bool {
            if !parent.code { field.resignFirstResponder() }
            parent.onSubmit()
            return true
        }
    }
}

/// For a sheet that opens with the keypad on a filled-in field: the first time a field starts editing, its text is
/// selected, so typing replaces it (Android's `autoFocus`). Later taps place the cursor as usual.
private struct SelectsTextOnFirstFocus: ViewModifier {
    @State private var done = false

    func body(content: Content) -> some View {
        content.onReceive(NotificationCenter.default.publisher(for: UITextField.textDidBeginEditingNotification)) { note in
            guard !done, let field = note.object as? UITextField else { return }
            done = true
            // After UIKit has placed its own cursor.
            DispatchQueue.main.async { field.selectAll(nil) }
        }
    }
}

extension View {
    func selectsTextOnFirstFocus() -> some View { modifier(SelectsTextOnFirstFocus()) }
}

extension View {
    /// A Done key over the keyboard that ends editing in whatever field has the focus (number pads have no return key).
    /// Attach it once to a screen and once inside each sheet it presents: a screen's keyboard toolbar doesn't reach the
    /// fields in its sheets. Unconditional on purpose: one made only while a field has the focus doesn't show in a sheet.
    func keyboardDone() -> some View {
        toolbar {
            ToolbarItemGroup(placement: .keyboard) {
                Spacer()
                Button("Done") { UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil) }
            }
        }
    }
}
