import SwiftUI

/// The app's one message host (Android's snackbar host): screens call `toasts.show("…")`; the latest message shows
/// at the bottom for 4 seconds and is announced by VoiceOver.
@MainActor @Observable
final class ToastCenter {
    private(set) var message: String?
    private var hideTask: Task<Void, Never>?

    func show(_ text: String) {
        message = text
        UIAccessibility.post(notification: .announcement, argument: text)
        hideTask?.cancel()
        hideTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(4))
            guard !Task.isCancelled else { return }
            self?.message = nil
        }
    }

    func dismiss() {
        hideTask?.cancel()
        message = nil
    }
}

/// The toast itself: inverse fill, 8pt radius, onInverse text. Tap dismisses.
struct QsToast: View {
    let text: String

    var body: some View {
        Text(text)
            .qsStyle(QsType.small)
            .foregroundStyle(QsColors.onInverse)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, QsSpacing.l)
            .padding(.vertical, 14)
            .background(QsColors.inverse, in: RoundedRectangle(cornerRadius: QsRadius.control))
    }
}

extension View {
    /// Shows the center's current message above the bottom edge (above the tab bar when used inside a tab).
    func qsToasts(_ center: ToastCenter) -> some View {
        overlay(alignment: .bottom) {
            if let message = center.message {
                QsToast(text: message)
                    .padding(.horizontal, QsSpacing.l)
                    .padding(.bottom, QsSpacing.s)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                    .onTapGesture { center.dismiss() }
            }
        }
        .animation(.easeOut(duration: 0.2), value: center.message)
    }
}
