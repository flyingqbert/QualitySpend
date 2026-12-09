import SwiftUI

/// The app's one message host (Android's snackbar host): screens call `toasts.show("…")`; the latest message shows
/// at the bottom for 4 seconds and is announced by VoiceOver.
@MainActor @Observable
final class ToastCenter {
    private(set) var message: String?
    /// "Undo" and what it does; cleared with the message.
    private(set) var action: (label: String, run: () -> Void)?
    private var hideTask: Task<Void, Never>?

    /// `undo` adds an Undo button (Android's snackbar action); the message stays 6 seconds then, to give time to tap it.
    func show(_ text: String, undo: (() -> Void)? = nil) {
        message = text
        action = undo.map { ("Undo", $0) }
        UIAccessibility.post(notification: .announcement, argument: text)
        hideTask?.cancel()
        hideTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(undo == nil ? 4 : 6))
            guard !Task.isCancelled else { return }
            self?.message = nil
            self?.action = nil
        }
    }

    func dismiss() {
        hideTask?.cancel()
        message = nil
        action = nil
    }
}

/// The toast itself: inverse fill, 8pt radius, onInverse text. Tap dismisses.
struct QsToast: View {
    let text: String
    var actionLabel: String? = nil
    var onAction: () -> Void = {}

    var body: some View {
        HStack(spacing: QsSpacing.m) {
            Text(text)
                .qsStyle(QsType.small)
                .foregroundStyle(QsColors.onInverse)
                .frame(maxWidth: .infinity, alignment: .leading)
            if let actionLabel {
                Button(actionLabel, action: onAction)
                    .qsStyle(QsType.labelStrong)
                    .foregroundStyle(QsColors.onInverse)
                    .underline()
                    .frame(minHeight: QsSpacing.touchTarget)
            }
        }
            .padding(.horizontal, QsSpacing.l)
            .padding(.vertical, actionLabel == nil ? 14 : 0)
            .background(QsColors.inverse, in: RoundedRectangle(cornerRadius: QsRadius.control))
    }
}

extension View {
    /// Shows the center's current message above the bottom edge (above the tab bar when used inside a tab).
    func qsToasts(_ center: ToastCenter) -> some View {
        overlay(alignment: .bottom) {
            if let message = center.message {
                QsToast(text: message, actionLabel: center.action?.label) {
                    let run = center.action?.run
                    center.dismiss()
                    run?()
                }
                    .padding(.horizontal, QsSpacing.l)
                    .padding(.bottom, QsSpacing.s)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                    .onTapGesture { center.dismiss() }
            }
        }
        .animation(.easeOut(duration: 0.2), value: center.message)
    }
}
