import SwiftUI

/// One page of a `GuideSheet`: one idea. `picture`: the app's own components with made-up data, next to a tag that says
/// so; it ignores taps, and VoiceOver skips it, so the words must say the same thing.
struct GuidePage {
    let title: String
    let text: String
    var helper: String? = nil
    let picture: AnyView
}

/// Where a `GuideSheet` is, and how Next behaves (Android `GuideSheet`'s pager state). Kept apart from the view so it can
/// be tested without a screen.
@MainActor @Observable
final class GuidePager {
    /// How long Next ignores taps after a page change, so a double tap can't skip a page or close the sheet.
    static let nextPause: TimeInterval = 0.3

    let count: Int
    private(set) var page: Int
    /// Counts page changes: VoiceOver moves to the new page after each.
    private(set) var moves = 0
    private var pausedUntil = Date.distantPast
    private let now: () -> Date

    init(count: Int, page: Int = 0, now: @escaping () -> Date = Date.init) {
        self.count = count
        self.page = min(max(page, 0), max(count - 1, 0))
        self.now = now
    }

    var isFirst: Bool { page == 0 }
    var isLast: Bool { page == count - 1 }
    /// "2 of 4"
    func position(_ i: Int) -> String { "\(i + 1) of \(count)" }

    /// Next, or Got it on the last page: true when the guide should close. Ignored right after a page change.
    @discardableResult func next() -> Bool {
        guard now() >= pausedUntil else { return false }
        if isLast { return true }
        go(page + 1)
        return false
    }

    func back() { if page > 0 { go(page - 1) } }

    /// Straight to `p` (a header's "Skip to alerts"), whatever the Next pause.
    func jump(to p: Int) {
        let target = min(max(p, 0), max(count - 1, 0))
        if target != page { go(target) }
    }

    /// A sideways swipe: one page, and nothing past either end.
    func swipe(forward: Bool) {
        if forward { if !isLast { go(page + 1) } } else { back() }
    }

    private func go(_ p: Int) {
        page = p
        moves += 1
        pausedUntil = now().addingTimeInterval(Self.nextPause)
    }

    /// How a page change moves: at once with Reduce Motion on.
    static func animation(reduceMotion: Bool) -> Animation? { reduceMotion ? nil : .easeInOut(duration: 0.3) }
}

/// The header's text button on a page before the last (Android `GuideSkip`, design/onboarding/plan.md §2.1), in place
/// of ×: "Skip to alerts" jumps to `jumpTo`; plain "Skip" (`jumpTo` nil) closes, as × would.
struct GuideSkip {
    let label: String
    let spokenLabel: String
    let jumpTo: Int?
}

/// The last page's footer in place of Got it (Android `GuideFinish`): a primary button and an optional secondary
/// ("Not now") beside it, stacked with the primary on top at large text.
struct GuideFinish {
    let primary: String
    let onPrimary: () -> Void
    var secondary: String? = nil
    var onSecondary: () -> Void = {}
}

/// A walkthrough (Android `GuideSheet`): short pages under a sheet's title, moved with Next, Back or a sideways swipe;
/// × leaves from any page, as Got it does on the last (`onClose`).
///
/// `skip` (per page; nil on the last) puts a text button in the header in place of ×; `finish` replaces Back and Got it
/// on the last page; `closeLabel` is what × says; `onPage` hears every page that opens, the first included.
///
/// Every page is as tall as the tallest, so the buttons stay put. When the pages don't fit, they scroll above the pinned
/// buttons, with "Scroll for more" until the end; at large text the words come before the picture. Each page is one
/// VoiceOver stop, which gets the focus after a page change. `initialPage` is for snapshots; it always opens at the first.
struct GuideSheet: View {
    let title: String
    let pages: [GuidePage]
    let onClose: () -> Void
    /// The height the sheet needs (as tall as its tallest page), for a presentation that sizes to it.
    var onNaturalHeight: ((CGFloat) -> Void)? = nil
    /// Whether the pages scroll (they didn't fit), each time that's known: for tests.
    var onScrolls: ((Bool) -> Void)? = nil
    var skip: ((Int) -> GuideSkip?)? = nil
    var finish: GuideFinish? = nil
    var closeLabel = "Close"
    var onPage: ((Int) -> Void)? = nil

    @State private var pager: GuidePager
    @State private var drag: CGFloat = 0
    // Each page's own height; the scrolling pages' top and how much of them shows; the room the pages have.
    @State private var pageHeights: [Int: CGFloat] = [:]
    @State private var contentTop: CGFloat = 0
    @State private var viewport: CGFloat = 0
    @State private var area: CGFloat = 0
    @State private var sheetHeight: CGFloat = 0
    @AccessibilityFocusState private var focused: Int?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize

    init(title: String, pages: [GuidePage], initialPage: Int = 0, onClose: @escaping () -> Void, onNaturalHeight: ((CGFloat) -> Void)? = nil,
         onScrolls: ((Bool) -> Void)? = nil, skip: ((Int) -> GuideSkip?)? = nil, finish: GuideFinish? = nil, closeLabel: String = "Close",
         onPage: ((Int) -> Void)? = nil) {
        self.title = title
        self.pages = pages
        self.onClose = onClose
        self.onNaturalHeight = onNaturalHeight
        self.onScrolls = onScrolls
        self.skip = skip
        self.finish = finish
        self.closeLabel = closeLabel
        self.onPage = onPage
        _pager = State(initialValue: GuidePager(count: pages.count, page: initialPage))
    }

    private var animation: Animation? { GuidePager.animation(reduceMotion: reduceMotion) }

    var body: some View {
        QsSheetContent(title: title, subtitle: pager.position(pager.page), closeLabel: closeLabel, headerAction: headerAction, onClose: onClose) {
            QsStepProgress(done: pager.page + 1, total: pages.count)
            pagesArea
        } footer: {
            if pager.isLast, let finish {
                finishButtons(finish)
            } else {
                HStack(spacing: QsSpacing.s) {
                    if !pager.isFirst {
                        QsSecondaryButton(text: "Back") { withAnimation(animation) { pager.back() } }
                            .frame(maxWidth: .infinity)
                    }
                    QsPrimaryButton(text: pager.isLast ? "Got it" : "Next", size: .medium) {
                        if withAnimation(animation, { pager.next() }) { onClose() }
                    }
                    .frame(maxWidth: .infinity)
                }
            }
        }
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { sheetHeight = $0; report() }
        .onChange(of: pager.page, initial: true) { onPage?(pager.page) }
        .onChange(of: pager.moves) {
            // After the new page is drawn.
            Task { @MainActor in
                try? await Task.sleep(for: .milliseconds(150))
                focused = pager.page
            }
        }
    }

    /// The header's Skip on this page (none on the last): it jumps, or closes.
    private var headerAction: QsSheetHeaderAction? {
        guard !pager.isLast, let s = skip?(pager.page) else { return nil }
        return QsSheetHeaderAction(label: s.label, spokenLabel: s.spokenLabel) {
            if let to = s.jumpTo { withAnimation(animation) { pager.jump(to: to) } } else { onClose() }
        }
    }

    /// Side by side (secondary first, as Back / Next); stacked at large text, primary on top, both full width.
    @ViewBuilder private func finishButtons(_ f: GuideFinish) -> some View {
        let primary = QsPrimaryButton(text: f.primary, size: .medium, action: f.onPrimary)
        if typeSize.isLargeFontScale {
            VStack(spacing: QsSpacing.s) {
                primary.frame(maxWidth: .infinity)
                if let secondary = f.secondary { QsSecondaryButton(text: secondary, action: f.onSecondary).frame(maxWidth: .infinity) }
            }
        } else if let secondary = f.secondary {
            // The primary keeps its words on one line ("Turn on notifications"); the secondary takes the rest.
            FooterPair(spacing: QsSpacing.s) {
                QsSecondaryButton(text: secondary, action: f.onSecondary)
                primary
            }
        } else {
            primary.frame(maxWidth: .infinity)
        }
    }

    /// Every page in one place, as tall as the tallest; the one shown in the middle, the others off to the sides.
    private var stack: some View {
        PagesLayout {
            ForEach(pages.indices, id: \.self) { i in
                pageView(i)
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { pageHeights[i] = $0; report() }
                    .visualEffect { [page = pager.page, drag] content, proxy in
                        content.offset(x: CGFloat(i - page) * (proxy.size.width + QsSpacing.l) + drag)
                    }
                    .accessibilityHidden(i != pager.page)
            }
        }
        .clipped()
        .contentShape(Rectangle())
        .simultaneousGesture(swipe)
    }

    /// The shown page runs past the bottom of what shows (its own end, not the tallest page's).
    private var moreBelow: Bool {
        guard let h = pageHeights[pager.page], viewport > 0 else { return false }
        return contentTop + h > viewport + 1
    }

    /// The pages don't fit the room they have (the sheet is at most the screen): they scroll, with "Scroll for more".
    private var scrolls: Bool {
        guard let tallest = pageHeights.values.max(), area > 0 else { return false }
        return tallest > area + 0.5
    }

    /// The pages fill the room between the progress bar and the buttons (laid out without a height, as in a snapshot,
    /// they're as tall as the tallest page). They scroll only when that room is too short; it's measured whichever way
    /// they're shown, so the choice can't flip back and forth.
    private var pagesArea: some View {
        VStack(spacing: QsSpacing.xs) {
            if scrolls {
                ScrollViewReader { proxy in
                    ScrollView {
                        stack
                            .id("top")
                            .onGeometryChange(for: CGFloat.self) { $0.frame(in: .named("guide-pages")).minY } action: { contentTop = $0 }
                    }
                    .coordinateSpace(.named("guide-pages"))
                    .scrollBounceBehavior(.basedOnSize)
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { viewport = $0 }
                    .onChange(of: pager.page) { proxy.scrollTo("top", anchor: .top) }
                }
                // Keeps its space at the end, so nothing jumps; VoiceOver skips it.
                HStack(spacing: 6) {
                    QsIconView(.chevronDown, size: 16)
                    Text("Scroll for more").qsStyle(QsType.caption)
                }
                .foregroundStyle(QsColors.muted)
                .opacity(moreBelow ? 1 : 0)
                .accessibilityHidden(true)
            } else {
                stack
            }
        }
        .frame(maxHeight: .infinity, alignment: .top)
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { area = $0; report() }
        .onChange(of: scrolls, initial: true) { onScrolls?(scrolls) }
    }

    private var swipe: some Gesture {
        DragGesture(minimumDistance: 16)
            .onChanged { v in
                let t = v.translation
                guard abs(t.width) > abs(t.height) else { return }
                // Nothing to go to past either end.
                drag = (t.width > 0 && pager.isFirst) || (t.width < 0 && pager.isLast) ? 0 : t.width
            }
            .onEnded { v in
                let t = v.translation
                withAnimation(animation) {
                    if abs(t.width) > abs(t.height) && abs(t.width) > 60 { pager.swipe(forward: t.width < 0) }
                    drag = 0
                }
            }
    }

    private func pageView(_ i: Int) -> some View {
        let page = pages[i]
        let spoken = ["\(pager.position(i)).", "\(page.title).", page.text, page.helper].compactMap { $0 }.joined(separator: " ")
        return VStack(alignment: .leading, spacing: 14) {
            if typeSize.isLargeFontScale {
                words(page)
                picture(page)
            } else {
                picture(page)
                words(page)
            }
        }
        .frame(maxWidth: .infinity, alignment: .topLeading)
        // One stop per page.
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spoken)
        .accessibilityFocused($focused, equals: i)
        .accessibilityScrollAction { edge in
            withAnimation(animation) {
                switch edge {
                case .trailing: pager.swipe(forward: true)
                case .leading: pager.swipe(forward: false)
                default: break
                }
            }
        }
    }

    private func words(_ page: GuidePage) -> some View {
        VStack(alignment: .leading, spacing: QsSpacing.xs) {
            Text(page.title).qsStyle(QsType.cardTitle).foregroundStyle(QsColors.ink)
            Text(page.text).qsStyle(QsType.body).foregroundStyle(QsColors.ink)
            if let helper = page.helper {
                Text(helper).qsStyle(QsType.caption).foregroundStyle(QsColors.muted).padding(.top, 2)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    /// The app's own components, tagged "Example"; no taps (a swipe still turns the page).
    private func picture(_ page: GuidePage) -> some View {
        let large = typeSize.isLargeFontScale
        // Cards keep their own height, at the top; any room left is below them.
        return page.picture
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity)
            .padding(.top, large ? 42 : 32)
            .padding(EdgeInsets(top: 10, leading: QsSpacing.m, bottom: 14, trailing: QsSpacing.m))
            .frame(minHeight: large ? 0 : 248, alignment: .top)
            .overlay(alignment: .topLeading) { ExampleChip(text: "Example").padding(.top, 10).padding(.leading, QsSpacing.m) }
            .background(QsColors.accentSoft, in: RoundedRectangle(cornerRadius: QsRadius.card))
            .allowsHitTesting(false)
    }

    /// The sheet's height with every page whole: what it is now, less the pages' room, plus the tallest page.
    private func report() {
        guard let onNaturalHeight, sheetHeight > 0, area > 0, pageHeights.count == pages.count,
              let tallest = pageHeights.values.max() else { return }
        // Rounded up, with a point to spare: a page a fraction taller than its room scrolls.
        onNaturalHeight((sheetHeight - area + tallest).rounded(.up) + 1)
    }
}

/// A sheet that opens a walkthrough at the height of its tallest page: `content` gets the function to report it with.
struct GuidePresentation<Content: View>: View {
    @ViewBuilder let content: (_ reportHeight: @escaping (CGFloat) -> Void) -> Content
    @State private var height: CGFloat?

    var body: some View {
        content { height = $0 }.guideSheetChrome(height: height)
    }
}

extension View {
    /// A `GuideSheet` in a `.sheet`: as tall as it needs (the screen at most), with the drag indicator and the app's corners.
    func guideSheetChrome(height: CGFloat?) -> some View {
        presentationDetents([height.map { .height($0) } ?? .large])
            .presentationDragIndicator(.visible)
            .presentationCornerRadius(QsRadius.sheet)
            .presentationBackground(QsColors.ground)
    }
}

/// Two footer buttons (secondary, primary) in halves; when the primary's words don't fit half, it gets their width on one
/// line and the secondary the rest.
private struct FooterPair: Layout {
    let spacing: CGFloat

    private func widths(_ total: CGFloat, _ subviews: Subviews) -> (CGFloat, CGFloat) {
        let half = (total - spacing) / 2
        let primary = subviews[1].sizeThatFits(.unspecified).width
        let p = primary <= half ? half : min(primary, total - spacing - 96)
        return (total - spacing - p, p)
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard subviews.count == 2 else { return .zero }
        let total = proposal.width ?? subviews.map { $0.sizeThatFits(.unspecified).width }.reduce(spacing, +)
        let (s, p) = widths(total, subviews)
        let h = max(subviews[0].sizeThatFits(ProposedViewSize(width: s, height: nil)).height,
                    subviews[1].sizeThatFits(ProposedViewSize(width: p, height: nil)).height)
        return CGSize(width: total, height: h)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard subviews.count == 2 else { return }
        let (s, p) = widths(bounds.width, subviews)
        subviews[0].place(at: CGPoint(x: bounds.minX, y: bounds.minY), proposal: ProposedViewSize(width: s, height: bounds.height))
        subviews[1].place(at: CGPoint(x: bounds.minX + s + spacing, y: bounds.minY), proposal: ProposedViewSize(width: p, height: bounds.height))
    }
}

/// The pages on top of each other at the width offered (a wide picture can't widen the sheet), as tall as the tallest.
private struct PagesLayout: Layout {
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? subviews.map { $0.sizeThatFits(.unspecified).width }.max() ?? 0
        let height = subviews.map { $0.sizeThatFits(ProposedViewSize(width: width, height: nil)).height }.max() ?? 0
        return CGSize(width: width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for view in subviews {
            view.place(at: bounds.origin, anchor: .topLeading, proposal: ProposedViewSize(width: bounds.width, height: nil))
        }
    }
}
