import SwiftUI
@preconcurrency import Shared

/// Budget bar (Android `BudgetProgressBar`): hairline track, accent fill, warning and full when over.
struct BudgetProgressBar: View {
    let progress: Float
    let over: Bool
    let label: String
    let stateDescription: String
    var height: CGFloat = 6
    var muted = false
    @Environment(\.qsStaticVisuals) private var staticVisuals

    var body: some View {
        let shown = over ? 1 : CGFloat(min(max(progress, 0), 1))
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Capsule().fill(QsColors.hairline)
                if shown > 0 {
                    Capsule().fill(over ? QsColors.warning : muted ? QsColors.muted : QsColors.accent)
                        .frame(width: geo.size.width * shown)
                }
            }
        }
        .frame(height: height)
        .animation(staticVisuals ? nil : .spring(duration: 0.5), value: shown)
        .accessibilityElement()
        .accessibilityLabel(label)
        .accessibilityValue(stateDescription)
    }
}

/// One budget line (Android `BudgetProgressRow`): name and status, the bar, "$389.40 of $350". One VoiceOver stop.
struct BudgetProgressRow: View {
    let model: BudgetRowModel
    var showRollover = true
    var onTap: (() -> Void)? = nil
    var tapHint: String? = nil
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let content = HStack(spacing: QsSpacing.xs) {
            VStack(alignment: .leading, spacing: 6) {
                if model.hasBudget { budgeted } else { spentOnly }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if onTap != nil { QsIconView(.chevronRight, size: 20).foregroundStyle(QsColors.muted) }
        }
        .padding(.leading, QsSpacing.l)
        .padding(.trailing, onTap != nil ? 6 : QsSpacing.l)
        .padding(.vertical, 10)
        .frame(minHeight: QsSpacing.touchTarget)
        .contentShape(Rectangle())
        Group {
            if let onTap {
                Button(action: onTap) { content }.buttonStyle(QsPressStyle()).accessibilityHint(tapHint ?? "")
            } else {
                content
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spoken)
        .accessibilityAddTraits(onTap != nil ? .isButton : [])
    }

    private var name: some View {
        Text(model.categoryName).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
    }

    /// Color square, name and "Rolls over"; the chip wraps under the name when both don't fit.
    private var title: some View {
        ChipFlow(spacing: 6) {
            HStack(spacing: 6) {
                if model.swatch { CategorySwatch(slot: model.swatchSlot?.intValue) }
                name.lineLimit(typeSize.isLargeFontScale ? nil : 1)
            }
            if showRollover && model.rollsOver { RollsOverChip() }
        }
    }

    private var amounts: some View {
        (Text(model.spent).font(QsType.smallMedium.font).foregroundStyle(QsColors.ink) + Text(" \(model.ofBudget)").foregroundStyle(QsColors.muted))
            .qsStyle(QsType.small).monospacedDigit()
    }

    @ViewBuilder private var status: some View {
        if model.over { OverByText(text: model.status) } else {
            Text(model.status).qsStyle(QsType.small).foregroundStyle(QsColors.muted).monospacedDigit()
        }
    }

    private var bar: some View {
        BudgetProgressBar(progress: model.progress, over: model.over, label: model.barLabel ?? "\(model.categoryName) budget", stateDescription: barState, muted: model.paused)
    }

    /// Android's layout: name | amounts, then bar | status. Large text stacks everything so nothing truncates.
    @ViewBuilder private var budgeted: some View {
        if typeSize.isLargeFontScale {
            title
            amounts
            bar
            status
        } else {
            HStack(spacing: QsSpacing.s) {
                title.frame(maxWidth: .infinity, alignment: .leading)
                amounts.lineLimit(1).fixedSize()
            }
            HStack(spacing: QsSpacing.m) {
                bar
                status.lineLimit(1).frame(minWidth: 122, alignment: .trailing)
            }
        }
    }

    @ViewBuilder private var spentOnly: some View {
        HStack(spacing: QsSpacing.s) {
            if model.swatch { CategorySwatch(slot: model.swatchSlot?.intValue) }
            name.frame(maxWidth: .infinity, alignment: .leading)
            Text(model.spent).qsStyle(QsType.smallMedium).foregroundStyle(QsColors.ink).monospacedDigit()
        }
    }

    private var barState: String {
        model.barState ?? (model.over ? "\(model.status), \(model.percent)% of budget" : "\(model.percent)% of budget used, \(model.status)")
    }

    private var spoken: String {
        if let text = model.accessibilityText { return text }
        guard model.hasBudget else { return "\(model.categoryName), \(model.spent) spent" }
        var s = "\(model.categoryName), \(model.spent) \(model.ofBudget)"
        if model.over { s += ", \(model.status.prefix(1).lowercased() + model.status.dropFirst()), \(model.percent)% of budget" }
        else { s += ", \(model.percent)% used, \(model.status)" }
        if showRollover && model.rollsOver { s += ", rolls over" }
        return s
    }
}

/// The small square tying a row to its piece of the spending bar (decorative: the row names the category).
struct CategorySwatch: View {
    let slot: Int?
    var body: some View {
        RoundedRectangle(cornerRadius: 3).fill(QsColors.category(slot)).frame(width: 10, height: 10).accessibilityHidden(true)
    }
}

/// "✓ Connected · synced 2 min ago" / "⚠ Needs re-auth": icon and words in success or warning (never color alone).
struct ConnectionStatusText: View {
    let state: ConnectionState
    var detail: String? = nil
    var compact = false
    /// Replaces the state's words (the banks summary's "1 of 3 needs attention").
    var label: String? = nil

    var body: some View {
        let reauth = state == .needsReauth
        let color = reauth ? QsColors.warning : QsColors.success
        let words = label ?? (reauth ? "Needs re-auth" : "Connected")
        HStack(alignment: label != nil ? .firstTextBaseline : .center, spacing: compact ? 4 : 6) {
            QsIconView(reauth ? .warning : .checkCircle, size: 16)
            Text(detail.map { "\(words) · \($0)" } ?? words).qsStyle(compact ? QsType.caption : QsType.labelStrong)
        }
        .foregroundStyle(color)
    }
}

/// A bank's logo (Plaid's, full color) on its brand tile, or `fallback` while it loads or when there's none.
struct BankLogoTile<Fallback: View>: View {
    let logo: BankLogoModel?
    var size: CGFloat = 28
    @ViewBuilder let fallback: Fallback
    @Environment(AppContainer.self) private var app

    var body: some View {
        if let logo, let url = URL(string: logo.url, relativeTo: URL(string: app.baseUrl)) {
            let argb = UInt32(truncatingIfNeeded: logo.tileArgb)
            let tile = Color(red: Double((argb >> 16) & 0xFF) / 255, green: Double((argb >> 8) & 0xFF) / 255, blue: Double(argb & 0xFF) / 255)
            AsyncImage(url: url) { phase in
                if let image = phase.image {
                    image.resizable().scaledToFit().padding(size * 0.14)
                        .frame(width: size, height: size)
                        .background(tile, in: RoundedRectangle(cornerRadius: QsRadius.control))
                        .overlay { if logo.hairline { RoundedRectangle(cornerRadius: QsRadius.control).strokeBorder(QsColors.hairline) } }
                } else {
                    fallback.frame(width: size, height: size)
                }
            }
            .accessibilityHidden(true)
        } else {
            fallback.frame(width: size, height: size).accessibilityHidden(true)
        }
    }
}

/// One bank as a row (Android `SyncRow`): logo, title and compact status, then Fix (re-auth) or a chevron.
struct SyncRow: View {
    let row: SyncRowModel
    var fixing = false
    var onFix: (() -> Void)? = nil
    var onOpen: (() -> Void)? = nil
    /// Under the banks summary: Fix moves under the text at large type.
    var pinned = false
    /// The open summary's plain rows: lined up under the header's title.
    var indented = false
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let reauth = row.state == .needsReauth
        let icon = BankLogoTile(logo: row.logo) { QsIconView(.accounts, size: 22).foregroundStyle(QsColors.muted) }
        let text = VStack(alignment: .leading, spacing: 2) {
            Text(row.title).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
            ConnectionStatusText(state: row.state, detail: row.detail, compact: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
        let fix = QsSecondaryButton(text: "Fix", size: .small, loading: fixing, loadingText: "Opening Plaid…", accessibilityLabel: "Fix connection for \(row.title)") { onFix?() }
        if pinned && reauth && onFix != nil && typeSize.isLargeFontScale {
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: QsSpacing.m) { icon; text }
                fix.padding(.leading, 28 + QsSpacing.m).frame(minHeight: QsSpacing.touchTarget)
            }
            .padding(EdgeInsets(top: QsSpacing.s, leading: QsSpacing.l, bottom: QsSpacing.xs, trailing: QsSpacing.s))
        } else {
            HStack(spacing: QsSpacing.m) {
                icon
                text
                if reauth, onFix != nil { fix } else if let onOpen {
                    QsIconButton(icon: .chevronRight, accessibilityLabel: "Manage \(row.title) connection", outlined: true, action: onOpen)
                }
            }
            .padding(EdgeInsets(top: QsSpacing.s, leading: indented ? 50 : QsSpacing.l, bottom: QsSpacing.s, trailing: QsSpacing.s))
            .frame(minHeight: 64)
        }
    }
}

/// The connected banks summary's header (2+ banks): icon, "3 banks connected", status line, chevron that opens it.
struct BanksSummaryHeader: View {
    let summary: BanksSummary
    let expanded: Bool
    let onToggle: () -> Void

    var body: some View {
        Button(action: onToggle) {
            HStack(alignment: .top, spacing: QsSpacing.m) {
                QsIconView(.accounts, size: 22).foregroundStyle(QsColors.muted).padding(.top, 1)
                VStack(alignment: .leading, spacing: 2) {
                    Text(summary.title).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                    ConnectionStatusText(state: summary.tone == .attention ? .needsReauth : .connected, detail: summary.detail, compact: true, label: summary.status)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                QsIconView(expanded ? .chevronUp : .chevronDown, size: 20).foregroundStyle(QsColors.muted)
            }
            .padding(.horizontal, QsSpacing.l)
            .padding(.vertical, QsSpacing.m)
            .frame(minHeight: 64)
            .contentShape(Rectangle())
        }
        .buttonStyle(QsPressStyle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(summary.accessibilityLabel)
        .accessibilityValue(expanded ? "Expanded" : "Collapsed")
        .accessibilityAddTraits(.isButton)
    }
}

/// A wizard's progress: `total` short bars, the first `done` in accent. Decorative: "Step 2 of 5" says it in words.
struct QsStepProgress: View {
    let done: Int
    let total: Int

    var body: some View {
        HStack(spacing: QsSpacing.xs) {
            ForEach(0..<total, id: \.self) { i in
                RoundedRectangle(cornerRadius: 2).fill(i < done ? QsColors.accent : QsColors.hairline).frame(height: 4)
            }
        }
        .accessibilityHidden(true)
    }
}
