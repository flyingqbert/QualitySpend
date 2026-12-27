import SwiftUI

/// The inside of a QualitySpend sheet (Android `QsSheetContent`): title (18pt heading) + optional subtitle and a muted
/// Close button, the body (12pt gaps), and an optional footer pinned under a hairline. Ground background.
/// Rendered by `.qsSheet` in the app and directly in snapshot tests (same code).
///
/// `headerAction`: a text button in place of × (a walkthrough's "Skip to alerts"), one line, never cut short; the title
/// wraps beside it. `closeLabel`: what × says to VoiceOver ("Close getting started").
///
/// `onBack`: a sheet whose content swapped to a sub-list (the notifications sheet's time list) shows a back chevron before
/// the title, read as `backLabel`; it returns to the main content. Never a second sheet over this one.
struct QsSheetContent<Body: View, Footer: View>: View {
    let title: String
    var subtitle: String? = nil
    var onBack: (() -> Void)? = nil
    var backLabel = "Back"
    var closeLabel = "Close"
    var headerAction: QsSheetHeaderAction? = nil
    let onClose: () -> Void
    @ViewBuilder let content: Body
    @ViewBuilder let footer: Footer
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(spacing: 0) {
            // A wrapped title keeps the header's button at the top.
            HStack(alignment: headerAction != nil && typeSize.isLargeFontScale ? .top : .center, spacing: 0) {
                if let onBack {
                    QsIconButton(icon: .chevronLeft, accessibilityLabel: backLabel, action: onBack).foregroundStyle(QsColors.ink)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).qsStyle(QsType.monthTitle).foregroundStyle(QsColors.ink).accessibilityAddTraits(.isHeader)
                    if let subtitle { Text(subtitle).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
                }
                .padding(.vertical, QsSpacing.s)
                .frame(maxWidth: .infinity, alignment: .leading)
                if let headerAction {
                    QsTextButton(text: headerAction.label, accessibilityLabel: headerAction.spokenLabel, action: headerAction.action)
                        .lineLimit(1)
                        .fixedSize()
                        .padding(.trailing, QsSpacing.xs)
                } else {
                    QsIconButton(icon: .close, accessibilityLabel: closeLabel, action: onClose).foregroundStyle(QsColors.muted)
                }
            }
            .padding(.leading, onBack != nil ? QsSpacing.xs : QsSpacing.l)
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

/// A sheet header's text button (`QsSheetContent.headerAction`): its words, what VoiceOver says, and what it does.
struct QsSheetHeaderAction {
    let label: String
    let spokenLabel: String
    let action: () -> Void
}

extension QsSheetContent where Footer == EmptyView {
    init(
        title: String, subtitle: String? = nil, onBack: (() -> Void)? = nil, backLabel: String = "Back",
        onClose: @escaping () -> Void, @ViewBuilder content: () -> Body
    ) {
        self.init(title: title, subtitle: subtitle, onBack: onBack, backLabel: backLabel, onClose: onClose, content: content, footer: { EmptyView() })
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

    /// `scrollTarget`: a row to center whenever it changes (`SizedSheet`), e.g. a swapped-in list's selected row.
    func qsSheet<Sheet: View>(isPresented: Binding<Bool>, scrollTarget: String? = nil, @ViewBuilder content: @escaping () -> Sheet) -> some View {
        sheet(isPresented: isPresented) {
            SizedSheet(scrollTarget: scrollTarget) { content() }
        }
    }
}

/// A sheet's content sized to its height, scrolling when taller than the screen (what `.qsSheet` presents). For a
/// presentation whose content changes kind (Bills' one sheet), put it inside the `.sheet` yourself.
///
/// `scrollTarget`: the `.id` of a row to center whenever it changes (a long list opened at its selected row, such as the
/// quiet-hours times).
struct SizedSheet<Content: View>: View {
    var scrollTarget: String? = nil
    @ViewBuilder let content: Content
    @State private var height: CGFloat = 320
    @Environment(AppContainer.self) private var app: AppContainer?

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                content
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
                    // Number pads have no Done key: a tap off the field closes the keyboard, as does scrolling.
                    .contentShape(Rectangle())
                    .onTapGesture { UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil) }
            }
            .onChange(of: scrollTarget, initial: true) { _, target in
                guard let target else { return }
                // After the swapped-in content's first layout.
                Task { @MainActor in proxy.scrollTo(target, anchor: .center) }
            }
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
