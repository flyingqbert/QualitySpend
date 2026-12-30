import SwiftUI
@preconcurrency import Shared

/// An amount: tabular figures, one line, muted when pending.
struct MoneyText: View {
    let text: String
    var style: QsTextStyle = QsType.amount
    var muted = false

    var body: some View {
        Text(text).qsStyle(style).foregroundStyle(muted ? QsColors.muted : QsColors.ink).lineLimit(1).fixedSize()
    }
}

/// A muted group header ("Today", "Fri, Nov 27"); a heading for VoiceOver.
struct SectionHeader: View {
    let text: String

    var body: some View {
        Text(text).qsStyle(QsType.captionStrong).foregroundStyle(QsColors.muted)
            .padding(.horizontal, QsSpacing.xs)
            .accessibilityAddTraits(.isHeader)
    }
}

/// Field label above an input or group ("Category", "Labels", "Note").
struct FieldLabel: View {
    let text: String

    var body: some View {
        Text(text).qsStyle(QsType.captionStrong).foregroundStyle(QsColors.muted)
    }
}

/// A muted helper line.
struct HelperText: View {
    let text: String

    var body: some View {
        Text(text).qsStyle(QsType.caption).foregroundStyle(QsColors.muted).padding(.horizontal, QsSpacing.xs)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// Merchant row (Android `TransactionRow`): merchant, then chips (category or Split · n, Pending, Needs review, Paid
/// from, labels), an optional one-line note, amount on the right (muted when pending) and a chevron. VoiceOver reads
/// the row as one element ("Chipotle, Dining out, Needs review, $23.85").
///
/// `selected` not nil: selecting. A checkbox leads and the chevron goes; the box takes exactly the width the chevron gives
/// up, so no text rewraps and the row keeps its height. The button around it toggles.
struct TransactionRow: View {
    let model: TransactionRowModel
    var onTap: (() -> Void)? = nil
    /// A chevron without `onTap`: the row sits inside a `NavigationLink`.
    var showsChevron = false
    var selected: Bool? = nil
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// A chevron, or the checkbox in its place.
    private static let endSlot: CGFloat = 18

    var body: some View {
        if let onTap {
            Button(action: onTap) { content }
                .buttonStyle(QsPressStyle())
                .accessibilityHint(model.needsReview ? "Categorize" : "Open details")
        } else {
            content
        }
    }

    private var content: some View {
        HStack(spacing: QsSpacing.m) {
            // At large text rows get tall: the box stays with the merchant's (first) line.
            HStack(alignment: typeSize.isLargeFontScale ? .top : .center, spacing: QsSpacing.m) {
                if let selected {
                    ZStack {
                        Text(verbatim: "A").qsStyle(QsType.bodyMedium).hidden()
                        QsCheckbox(checked: selected)
                    }
                    .fixedSize()
                    .frame(width: Self.endSlot)
                    .accessibilityHidden(true)
                    .transition(.opacity)
                }
                texts
            }
            MoneyText(text: model.amount, muted: model.pending)
            if selected != nil {
                EmptyView()
            } else if onTap != nil || showsChevron {
                QsIconView(.chevronRight, size: Self.endSlot).foregroundStyle(QsColors.muted)
            } else {
                Color.clear.frame(width: Self.endSlot, height: Self.endSlot)
            }
        }
        .animation(reduceMotion ? nil : .easeOut(duration: qsFadeTime), value: selected != nil)
        .padding(.leading, QsSpacing.l)
        .padding(.trailing, QsSpacing.m)
        .padding(.vertical, 10)
        .frame(minHeight: 56)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }

    private var texts: some View {
        VStack(alignment: .leading, spacing: 6) {
            VStack(alignment: .leading, spacing: 0) {
                Text(model.merchant).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                if let split = model.splitCategories {
                    Text(split).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                }
            }
            ChipFlow {
                if model.splitCount >= 2 {
                    NeutralChip.split(Int(model.splitCount))
                } else {
                    CategoryChip(name: model.category, uncategorized: model.uncategorized)
                }
                if model.pending { PendingChip() }
                if model.needsReview { NeedsReviewChip() }
                if let paidFrom = model.paidFrom { NeutralChip.paidFrom(paidFrom) }
                ForEach(model.labels, id: \.self) { NeutralChip.label($0) }
            }
            if let note = Self.noteLine(model.note) {
                Text(note).qsStyle(QsType.caption).foregroundStyle(QsColors.muted).lineLimit(1).truncationMode(.tail)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// One line: a multi-line note shows its lines joined, then "…".
    static func noteLine(_ note: String?) -> String? {
        guard let note, !note.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        return note.split(whereSeparator: \.isNewline).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }.joined(separator: " ")
    }
}

/// A pick-one row (Android `OptionRow`): title (bold when selected), optional subtitle, "Suggested" chip, a check when
/// selected. At least 52pt tall in pickers. VoiceOver: a button with the Selected trait.
///
/// `enabled` false: it can't be picked, and `trailing` says why ("In use") next to a lock. Muted at full opacity, so it can
/// still be read; VoiceOver adds "dimmed". `spoken` replaces what VoiceOver reads from the texts.
struct OptionRow: View {
    let title: String
    let selected: Bool
    var suggested = false
    var subtitle: String? = nil
    var icon: QsIcon? = nil
    var enabled = true
    var trailing: String? = nil
    var spoken: String? = nil
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: QsSpacing.m) {
                if let icon { QsIconView(icon).foregroundStyle(QsColors.accent) }
                VStack(alignment: .leading, spacing: 0) {
                    Text(title).qsStyle(selected ? QsType.bodyStrong : QsType.bodyMedium)
                        .foregroundStyle(!enabled ? QsColors.muted : icon != nil ? QsColors.accent : QsColors.ink)
                    if let subtitle { Text(subtitle).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if suggested { SuggestedChip() }
                if !enabled { QsIconView(.lock, size: 16).foregroundStyle(QsColors.muted) }
                if let trailing { Text(trailing).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
                if enabled { QsIconView(.check).foregroundStyle(QsColors.accent).opacity(selected ? 1 : 0) }
            }
            .padding(.leading, QsSpacing.l)
            .padding(.trailing, QsSpacing.m)
            .padding(.vertical, QsSpacing.s)
            .frame(minHeight: 52)
            .contentShape(Rectangle())
        }
        .buttonStyle(QsPressStyle())
        // Full opacity: the words still have to be read.
        .disabled(!enabled)
        .accessibilityElement(children: .combine)
        .modifier(SpokenLabel(text: spoken))
        .accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton)
    }
}

/// Replaces the combined label when there's one to say.
private struct SpokenLabel: ViewModifier {
    let text: String?

    func body(content: Content) -> some View {
        if let text { content.accessibilityLabel(text) } else { content }
    }
}

/// A navigation or action row ("More categories…", "+ New category"): 48pt, optional icon, trailing value, chevron.
/// `amount` is money in ink (tabular) before the chevron (Android `NavigationRow(amount)`); at large text it moves
/// under the subtitle, left-aligned.
struct NavigationRow: View {
    let title: String
    var subtitle: String? = nil
    var icon: QsIcon? = nil
    var trailing: String? = nil
    var amount: String? = nil
    var showChevron = true
    /// In place of the chevron (a pencil on a review row).
    var trailingIcon: QsIcon? = nil
    /// Action rows: accent icon and title.
    var accent = false
    /// Only for what can't be undone (Delete account): danger icon and title.
    var destructive = false
    /// A value that can be long ("Below $2,500", a balance alert level): at large text it moves to its own muted caption
    /// line under the subtitle and the chevron stays beside the title's first line; at 1× it's inline (Android's
    /// `stackTrailing`).
    var stackTrailing = false
    /// Replaces what VoiceOver reads from the texts ("Remove label Kids", where the title is only "Kids").
    var accessibilityLabel: String? = nil
    let action: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let tint = destructive ? QsColors.danger : accent ? QsColors.accent : nil
        let stackAmount = typeSize.isLargeFontScale
        let stackValue = stackTrailing && trailing != nil && typeSize.isLargeFontScale
        Button(action: action) {
            HStack(alignment: stackValue ? .top : .center, spacing: QsSpacing.m) {
                if let icon { QsIconView(icon).foregroundStyle(tint ?? QsColors.muted) }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).qsStyle(QsType.bodyMedium).foregroundStyle(tint ?? QsColors.ink)
                    if let subtitle { Text(subtitle).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
                    if let trailing, stackValue { Text(trailing).qsStyle(QsType.caption).foregroundStyle(QsColors.muted).padding(.top, 2) }
                    if let amount, stackAmount { MoneyText(text: amount).padding(.top, 2) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if let trailing, !stackValue { Text(trailing).qsStyle(QsType.body).foregroundStyle(QsColors.muted) }
                if let amount, !stackAmount { MoneyText(text: amount) }
                if let trailingIcon {
                    QsIconView(trailingIcon, size: 18).foregroundStyle(QsColors.muted)
                } else if showChevron {
                    QsIconView(.chevronRight, size: 18).foregroundStyle(QsColors.muted).padding(.top, stackValue ? 4 : 0)
                }
            }
            .padding(.horizontal, QsSpacing.l)
            .padding(.vertical, QsSpacing.s)
            .frame(minHeight: QsSpacing.touchTarget)
            .contentShape(Rectangle())
        }
        .buttonStyle(QsPressStyle())
        .modifier(SpokenLabel(text: accessibilityLabel))
    }
}

/// One choice in a pick-one list. `key` identifies it in lists (an id can be nil: Uncategorized, "Any").
struct PickOption<ID> {
    let id: ID
    let key: String
    let name: String
    var selected = false
    var suggested = false
    var subtitle: String? = nil
}

extension PickOption where ID == String? {
    /// From a shared category option (id nil = Uncategorized, or "Any" in a filter).
    init(_ o: PickerOption<NSString>, name: String? = nil) {
        self.init(id: o.id as String?, key: (o.id as String?) ?? "∅", name: name ?? o.name, selected: o.selected, suggested: o.suggested, subtitle: o.subtitle)
    }
}

typealias CategoryPickOption = PickOption<String?>

/// A pick-one list in a card (Android `PickerList`): option rows with hairlines between them. A tap commits (no Done
/// button). `footer` adds action rows after the options ("More categories…", "+ New category").
///
/// `takenText`: why an option can't be picked ("In use": muted, with a lock), or nil when it can. `spoken`: what VoiceOver
/// reads for an option instead of its texts.
struct PickerList<ID, Footer: View>: View {
    let options: [PickOption<ID>]
    let onPick: (PickOption<ID>) -> Void
    var takenText: (PickOption<ID>) -> String? = { _ in nil }
    var spoken: (PickOption<ID>) -> String? = { _ in nil }
    @ViewBuilder var footer: Footer

    var body: some View {
        QsListCard {
            ForEach(Array(options.enumerated()), id: \.element.key) { i, o in
                let taken = takenText(o)
                OptionRow(
                    title: o.name, selected: o.selected, suggested: o.suggested, subtitle: o.subtitle,
                    enabled: taken == nil, trailing: taken, spoken: spoken(o)
                ) { onPick(o) }
                if i < options.count - 1 || Footer.self != EmptyView.self { QsDivider() }
            }
            footer
        }
    }
}

extension PickerList where Footer == EmptyView {
    init(options: [PickOption<ID>], onPick: @escaping (PickOption<ID>) -> Void) {
        self.init(options: options, onPick: onPick, footer: { EmptyView() })
    }
}

/// The box of a `QsCheckboxRow` or a transaction row while selecting: accent with a check, or a muted outline.
struct QsCheckbox: View {
    let checked: Bool

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 4).fill(checked ? QsColors.accent : Color.clear)
            RoundedRectangle(cornerRadius: 4).strokeBorder(checked ? QsColors.accent : QsColors.muted, lineWidth: 2)
            if checked { QsIconView(.check, size: 14).foregroundStyle(QsColors.onAccent) }
        }
        .frame(width: 20, height: 20)
    }
}

/// How long the checkboxes and the action bar take to fade in when selecting starts.
let qsFadeTime = 0.15

/// A checkbox row (Android `QsCheckboxRow`): the whole row toggles, at least 48pt; VoiceOver reads one element.
///
/// `amount`: money the row is about ("$612,400.12"), tabular ink after the text; at large text it moves under the
/// description. `inCard`: list-card padding (16pt in, like the other rows in a `QsListCard`). `onChange` nil: a
/// read-only row with no box (what a family member sees), still one VoiceOver stop. `accessibilityLabel` replaces what
/// VoiceOver reads from the texts (the state is still announced); `customAction` adds a VoiceOver action ("Move to Matt").
struct QsCheckboxRow: View {
    let text: String
    let checked: Bool
    var description: String? = nil
    var amount: String? = nil
    var inCard = false
    var accessibilityLabel: String? = nil
    var customAction: (name: String, run: () -> Void)? = nil
    let onChange: ((Bool) -> Void)?
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if let onChange {
            Button { onChange(!checked) } label: { row(box: true) }
                .buttonStyle(QsPressStyle())
                .accessibilityElement(children: .combine)
                .modifier(SpokenRow(label: accessibilityLabel, action: customAction))
                .accessibilityAddTraits(checked ? [.isButton, .isSelected] : .isButton)
                .accessibilityValue(checked ? "Checked" : "Not checked")
        } else {
            row(box: false)
                .accessibilityElement(children: .combine)
                .modifier(SpokenRow(label: accessibilityLabel, action: nil))
        }
    }

    private func row(box: Bool) -> some View {
        let stackAmount = amount != nil && typeSize.isLargeFontScale
        return HStack(alignment: amount != nil && !stackAmount ? .center : .top, spacing: QsSpacing.m) {
            if box {
                QsCheckbox(checked: checked)
                    .padding(.top, amount != nil && !stackAmount ? 0 : 1)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(text).qsStyle(QsType.body).foregroundStyle(QsColors.ink)
                if let description { Text(description).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
                if let amount, stackAmount { MoneyText(text: amount).padding(.top, 2) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if let amount, !stackAmount { MoneyText(text: amount) }
        }
        .padding(.horizontal, inCard ? QsSpacing.l : 0)
        .padding(.vertical, inCard ? QsSpacing.m : QsSpacing.s)
        .frame(minHeight: QsSpacing.touchTarget)
        .contentShape(Rectangle())
    }
}

/// A row's spoken label (when it replaces the texts) and one custom VoiceOver action.
private struct SpokenRow: ViewModifier {
    let label: String?
    let action: (name: String, run: () -> Void)?

    func body(content: Content) -> some View {
        let labeled = Group {
            if let label { content.accessibilityLabel(label) } else { content }
        }
        if let action { labeled.accessibilityAction(named: action.name, action.run) } else { labeled }
    }
}

/// The search box (Transactions): magnifier, placeholder, clear button; 48pt.
struct QsSearchField: View {
    @Binding var text: String
    let placeholder: String
    let label: String

    var body: some View {
        HStack(spacing: QsSpacing.s) {
            QsIconView(.search).foregroundStyle(QsColors.muted)
            TextField(placeholder, text: $text)
                .qsStyle(QsType.body)
                .foregroundStyle(QsColors.ink)
                .submitLabel(.search)
                .autocorrectionDisabled()
                .accessibilityLabel(label)
            if !text.isEmpty {
                Button { text = "" } label: { QsIconView(.close, size: 18).foregroundStyle(QsColors.muted).frame(width: 32, height: 32) }
                    .accessibilityLabel("Clear search")
            }
        }
        .padding(.horizontal, QsSpacing.m)
        .frame(minHeight: QsSpacing.touchTarget)
        .background(QsColors.surface, in: RoundedRectangle(cornerRadius: QsRadius.control))
        .overlay { RoundedRectangle(cornerRadius: QsRadius.control).strokeBorder(QsColors.hairline, lineWidth: 1) }
    }
}

/// A switch with its label and an optional line under it (Android `QsLabeledSwitch`). The whole row toggles it.
struct QsLabeledSwitch: View {
    let label: String
    @Binding var isOn: Bool
    var description: String? = nil
    var icon: QsIcon? = nil
    var enabled = true
    /// Spoken instead of the label (e.g. "Show BCU Visa ••4417 in QualitySpend").
    var accessibilityLabel: String? = nil
    /// Spoken instead of on/off (the locked last account says why).
    var accessibilityValue: String? = nil

    var body: some View {
        Toggle(isOn: $isOn) {
            HStack(alignment: .top, spacing: QsSpacing.m) {
                if let icon { QsIconView(icon).foregroundStyle(QsColors.muted).padding(.top, 1) }
                VStack(alignment: .leading, spacing: 2) {
                    Text(label).qsStyle(QsType.bodyMedium).foregroundStyle(enabled ? QsColors.ink : QsColors.muted)
                    if let description { Text(description).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
                }
            }
        }
        .tint(QsColors.accent)
        .disabled(!enabled)
        .frame(minHeight: QsSpacing.touchTarget)
        .accessibilityLabel(accessibilityLabel ?? label)
        .modifier(OptionalAccessibilityValue(value: accessibilityValue))
    }
}

private struct OptionalAccessibilityValue: ViewModifier {
    let value: String?
    func body(content: Content) -> some View {
        if let value { content.accessibilityValue(value) } else { content }
    }
}

/// A row that opens and closes its content in place (Android `ExpandableNavigationRow`): title, optional subtitle,
/// trailing count, then a chevron that turns. The content shows under it while open.
struct ExpandableRow<Leading: View, Content: View>: View {
    let title: String
    var subtitle: String? = nil
    var icon: QsIcon? = nil
    var trailing: String? = nil
    let expanded: Bool
    let onToggle: () -> Void
    /// The heading of a group of rows (account groups): the top row of its own `QsListCard`, 52pt, Space Grotesk title,
    /// caption count (under the title at accessibility sizes). It draws no line: the caller puts a full-width
    /// `QsDivider` above every row in `content`. Related group cards sit 12 apart under a title on the ground.
    var groupHeading = false
    var leadingInset: CGFloat = QsSpacing.l
    var accessibilityLabel: String? = nil
    @ViewBuilder var leading: Leading
    @ViewBuilder var content: Content
    @Environment(\.dynamicTypeSize) private var typeSize
    /// Half a group title's capital height: centers the chevron on the title's first line.
    @ScaledMetric(relativeTo: .subheadline) private var halfCapHeight: CGFloat = 5.25

    var body: some View {
        let stacked = groupHeading && typeSize.isAccessibilitySize
        VStack(alignment: .leading, spacing: 0) {
            Button(action: onToggle) {
                HStack(alignment: stacked ? .firstTextBaseline : .center, spacing: QsSpacing.m) {
                    if let icon { QsIconView(icon).foregroundStyle(QsColors.muted) }
                    leading
                    VStack(alignment: .leading, spacing: 2) {
                        Text(title).qsStyle(groupHeading ? QsType.groupTitle : QsType.bodyMedium).foregroundStyle(QsColors.ink)
                        if let subtitle { Text(subtitle).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
                        if stacked, let trailing { Text(trailing).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    if !stacked, let trailing {
                        Text(trailing).qsStyle(groupHeading ? QsType.caption : QsType.body).foregroundStyle(QsColors.muted)
                    }
                    QsIconView(expanded ? .chevronUp : .chevronDown, size: 18).foregroundStyle(QsColors.muted)
                        .alignmentGuide(.firstTextBaseline) { $0[VerticalAlignment.center] + halfCapHeight }
                }
                .padding(.leading, leadingInset)
                .padding(.trailing, groupHeading ? QsSpacing.m : QsSpacing.l)
                .padding(.vertical, QsSpacing.s)
                .frame(minHeight: groupHeading ? 52 : QsSpacing.touchTarget)
                .contentShape(Rectangle())
            }
            .buttonStyle(QsPressStyle())
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(accessibilityLabel ?? [title, subtitle, trailing].compactMap { $0 }.joined(separator: ", "))
            .accessibilityValue(expanded ? "Expanded" : "Collapsed")
            .accessibilityAddTraits(groupHeading ? [.isButton, .isHeader] : .isButton)
            if expanded { content }
        }
    }
}

extension ExpandableRow where Leading == EmptyView {
    init(
        title: String, subtitle: String? = nil, icon: QsIcon? = nil, trailing: String? = nil, expanded: Bool, onToggle: @escaping () -> Void,
        groupHeading: Bool = false, leadingInset: CGFloat = QsSpacing.l, accessibilityLabel: String? = nil, @ViewBuilder content: () -> Content
    ) {
        self.init(
            title: title, subtitle: subtitle, icon: icon, trailing: trailing, expanded: expanded, onToggle: onToggle, groupHeading: groupHeading,
            leadingInset: leadingInset, accessibilityLabel: accessibilityLabel, leading: { EmptyView() }, content: content
        )
    }
}

/// Hide balances: one peek group's Eye (48pt). Masked: Eye ("Show balance for …"); peeking: EyeOff.
struct PeekButton: View {
    let hidden: Bool
    let label: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            QsIconView(hidden ? .eye : .eyeOff, size: 20).foregroundStyle(QsColors.muted)
                .frame(width: QsSpacing.touchTarget, height: QsSpacing.touchTarget)
                .contentShape(Rectangle())
        }
        .buttonStyle(QsPressStyle())
        .accessibilityLabel(label)
    }
}
