import SwiftUI

/// The app's one message host (Android's snackbar host): screens call `toasts.show("…")`; the latest message shows
/// at the bottom for 4 seconds and is announced by VoiceOver.
@MainActor @Observable
final class ToastCenter {
    private(set) var message: String?
    /// "Undo" and what it does; cleared with the message.
    private(set) var action: (label: String, run: () -> Void)?
    private var hideTask: Task<Void, Never>?
    private var untilTask: Task<Void, Never>?
    /// Heights of the bottom bars on screen ("Mark reviewed", Save); messages show above them.
    private var bars: [UUID: CGFloat] = [:]
    var barHeight: CGFloat { bars.values.max() ?? 0 }

    /// How much of the screen above the tab bar the message covers, with its margin; 0 without one. (A sheet shows the
    /// message too, maybe in another width; that one doesn't count.)
    var height: CGFloat { message == nil ? 0 : toastHeight + QsSpacing.s }
    @ObservationIgnored fileprivate var toastHeight: CGFloat = 0

    func setBar(_ id: UUID, height: CGFloat?) { bars[id] = height }

    /// `undo` adds an Undo button (Android's snackbar action); the message stays 6 seconds then, to give time to tap it.
    /// `seconds` overrides how long it stays (Bills' Undo messages stay 8). `until` returns when the message no longer
    /// holds (a bulk change's Undo, once a newer edit would be wiped by it): it goes away then, whatever screen is showing.
    func show(_ text: String, undo: (() -> Void)? = nil, seconds: Double? = nil, until: (@MainActor () async -> Void)? = nil) {
        message = text
        action = undo.map { ("Undo", $0) }
        UIAccessibility.post(notification: .announcement, argument: text)
        hideTask?.cancel()
        untilTask?.cancel()
        untilTask = until.map { until in
            Task { [weak self] in
                await until()
                guard !Task.isCancelled else { return }
                self?.dismiss()
            }
        }
        hideTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(seconds ?? (undo == nil ? 4 : 6)))
            guard !Task.isCancelled else { return }
            self?.dismiss()
        }
    }

    func dismiss() {
        hideTask?.cancel()
        untilTask?.cancel()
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
                // Beside a button, a text of two lines or more is the taller one.
                .padding(.vertical, actionLabel == nil ? 0 : QsSpacing.s)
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
    /// Shows the center's current message above the bottom edge; `bottomInset` lifts it clear of the tab bar.
    func qsToasts(_ center: ToastCenter, bottomInset: CGFloat = 0) -> some View {
        overlay(alignment: .bottom) {
            if let message = center.message {
                QsToast(text: message, actionLabel: center.action?.label) {
                    let run = center.action?.run
                    center.dismiss()
                    run?()
                }
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { if bottomInset > 0 { center.toastHeight = $0 } }
                    .padding(.horizontal, QsSpacing.l)
                    .padding(.bottom, QsSpacing.s + bottomInset)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                    .onTapGesture { center.dismiss() }
            }
        }
        .animation(.easeOut(duration: 0.2), value: center.message)
    }
}

extension View {
    /// Put on a screen's bottom bar: messages show above it instead of covering its button.
    func qsToastsStayAbove() -> some View { modifier(ToastBar()) }
}

private struct ToastBar: ViewModifier {
    @Environment(AppContainer.self) private var app: AppContainer?
    @State private var id = UUID()
    @State private var height: CGFloat = 0

    func body(content: Content) -> some View {
        content
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0; app?.toasts.setBar(id, height: $0) }
            .onAppear { if height > 0 { app?.toasts.setBar(id, height: height) } }
            .onDisappear { app?.toasts.setBar(id, height: nil) }
    }
}
