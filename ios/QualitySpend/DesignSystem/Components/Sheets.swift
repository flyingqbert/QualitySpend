import SwiftUI

/// The inside of a QualitySpend sheet (Android `QsSheetContent`): title (18pt heading) + optional subtitle and a muted
/// Close button, the body (12pt gaps), and an optional footer pinned under a hairline. Ground background.
/// Rendered by `.qsSheet` in the app and directly in snapshot tests (same code).
struct QsSheetContent<Body: View, Footer: View>: View {
    let title: String
    var subtitle: String? = nil
    let onClose: () -> Void
    @ViewBuilder let content: Body
    @ViewBuilder let footer: Footer

    var body: some View {
        VStack(spacing: 0) {
            HStack(alignment: .center, spacing: 0) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).qsStyle(QsType.monthTitle).foregroundStyle(QsColors.ink).accessibilityAddTraits(.isHeader)
                    if let subtitle { Text(subtitle).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
                }
                .padding(.vertical, QsSpacing.s)
                .frame(maxWidth: .infinity, alignment: .leading)
                QsIconButton(icon: .close, accessibilityLabel: "Close", action: onClose).foregroundStyle(QsColors.muted)
            }
            .padding(.leading, QsSpacing.l)
            .padding(.trailing, QsSpacing.xs)
            .padding(.top, QsSpacing.s)
            VStack(alignment: .leading, spacing: QsSpacing.m) { content }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, QsSpacing.l)
                .padding(.top, QsSpacing.xs)
                .padding(.bottom, QsSpacing.l)
            if Footer.self != EmptyView.self {
                QsDivider()
                VStack(spacing: 6) { footer }
                    .padding(.horizontal, QsSpacing.l)
                    .padding(.vertical, QsSpacing.m)
            }
        }
        .frame(maxWidth: .infinity, alignment: .top)
        .background(QsColors.ground)
    }
}

extension QsSheetContent where Footer == EmptyView {
    init(title: String, subtitle: String? = nil, onClose: @escaping () -> Void, @ViewBuilder content: () -> Body) {
        self.init(title: title, subtitle: subtitle, onClose: onClose, content: content, footer: { EmptyView() })
    }
}

extension View {
    /// Presents `QsSheetContent` as a sheet sized to its content (`presentationDetents` from the measured height),
    /// with the drag indicator, ground background and 16pt corners. Prefer a sheet over a new screen when it saves a step.
    func qsSheet<Item: Identifiable, Sheet: View>(item: Binding<Item?>, @ViewBuilder content: @escaping (Item) -> Sheet) -> some View {
        sheet(item: item) { value in
            SizedSheet { content(value) }
        }
    }

    func qsSheet<Sheet: View>(isPresented: Binding<Bool>, @ViewBuilder content: @escaping () -> Sheet) -> some View {
        sheet(isPresented: isPresented) {
            SizedSheet { content() }
        }
    }
}

/// A sheet's content sized to its height, scrolling when taller than the screen (what `.qsSheet` presents). For a
/// presentation whose content changes kind (Bills' one sheet), put it inside the `.sheet` yourself.
struct SizedSheet<Content: View>: View {
    @ViewBuilder let content: Content
    @State private var height: CGFloat = 320
    @Environment(AppContainer.self) private var app: AppContainer?

    var body: some View {
        ScrollView {
            content
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
                // Number pads have no Done key: a tap off the field closes the keyboard, as does scrolling.
                .contentShape(Rectangle())
                .onTapGesture { UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil) }
        }
        .scrollDismissesKeyboard(.interactively)
        .scrollBounceBehavior(.basedOnSize)
        // The app's message host is under the sheet: a failed save shows here too.
        .modifier(SheetToasts(toasts: app?.toasts))
        .presentationDetents([.height(height)])
        .presentationDragIndicator(.visible)
        .presentationCornerRadius(QsRadius.sheet)
        .presentationBackground(QsColors.ground)
    }
}

private struct SheetToasts: ViewModifier {
    let toasts: ToastCenter?

    func body(content: Content) -> some View {
        if let toasts { content.qsToasts(toasts) } else { content }
    }
}
