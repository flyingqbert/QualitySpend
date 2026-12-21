import SwiftUI
@preconcurrency import Shared

/// Bills' one sheet, presented by Budgets: its content swaps (no sheet over a sheet). The walkthrough sizes itself to its
/// tallest page with its buttons pinned; the rest are sized to their content.
struct BillsSheetHost: View {
    let state: BillsUiState
    let model: BillsModel
    @Environment(AppContainer.self) private var app

    var body: some View {
        Group {
            if state.showsGuide {
                GuidePresentation { report in
                    BillsGuide(onClose: model.closeGuide, onNaturalHeight: report).qsToasts(app.toasts)
                }
            } else {
                // The sheet's own Done over the keyboard (the screen's doesn't reach a sheet): amount, name and rename fields.
                SizedSheet { BillsSheets(state: state, model: model).keyboardDone() }
            }
        }
        .onAppear { model.sheetShown() }
    }
}

/// What's in Bills' sheet: what opened in place of the card's sheet, else the card's, else the walkthrough the first time.
/// `model` nil: a picture of it (snapshots).
struct BillsSheets: View {
    let state: BillsUiState
    var model: BillsModel? = nil

    var body: some View {
        let sheet = state.sheet
        switch state.over {
        case .labelPicker:
            if let sheet, let choices = state.labelChoices {
                QsSheetContent(title: "Label for \(sheet.name)", onClose: { model?.dismissOver() }) {
                    if sheet.labelName != nil { HelperText(text: "Changing the label changes earlier months too.") }
                    BillLabelChoicesView(choices: choices, saving: sheet.labelSave, model: model, offerNone: true)
                }
            }
        case .newLabel(let text, _):
            NewLabelSheet(
                text: Binding(get: { text }, set: { model?.editNewLabel($0) }),
                saving: sheet?.labelSave != nil, savingText: "Creating…", maxLength: Int(BillsDisplayKt.BILL_LABEL_MAX), presented: false,
                onSave: { model?.saveNewLabel() }, onClose: { model?.dismissOver() }
            )
        case .rename(let form): RenameSheet(form: form, model: model)
        case .add(let form): AddBillSheet(form: form, model: model)
        case .hint(let about): HintSheet(about: about, canShowSuggestions: state.sections.hintShowSuggestions, model: model)
        case .guide: BillsGuide(onClose: { model?.closeGuide() })
        case nil:
            if let sheet, sheet.setup != nil, let choices = state.labelChoices {
                SetupSheet(sheet: sheet, choices: choices, model: model)
            } else if let sheet {
                BillSheetView(sheet: sheet, model: model)
            } else if state.guideDue {
                BillsGuide(onClose: { model?.closeGuide() })
            }
        }
    }
}

/// Right after Add: pick the label that fills in the card. Choosing one saves it and closes the sheet.
private struct SetupSheet: View {
    let sheet: BillSheetState
    let choices: BillLabelChoices
    let model: BillsModel?

    var body: some View {
        QsSheetContent(title: sheet.name, subtitle: sheet.subtitle, onClose: { model?.closeSheet() }) {
            Text("Pick a label to track this bill. When a transaction with that label posts, its amount fills in the card.")
                .qsStyle(QsType.small).foregroundStyle(QsColors.ink).fixedSize(horizontal: false, vertical: true)
            BillLabelChoicesView(choices: choices, saving: sheet.labelSave, model: model)
        } footer: {
            QsSecondaryButton(text: "Not now") { model?.closeSheet() }
        }
    }
}

/// The Create or Use button over the person's labels. One that fills in another card is shown as in use.
private struct BillLabelChoicesView: View {
    let choices: BillLabelChoices
    let saving: LabelSave?
    let model: BillsModel?
    var offerNone = false

    var body: some View {
        if let s = choices.suggested {
            VStack(alignment: .leading, spacing: 6) {
                QsPrimaryButton(text: s.button, loading: saving != nil, loadingText: saving == .saving ? "Saving…" : "Creating…") {
                    if let id = s.labelId { model?.pickLabel(id) } else { model?.createLabel(s.name) }
                }
                if let helper = s.helper { HelperText(text: helper) }
            }
        }
        // The one on the button isn't offered twice.
        let options = choices.options.filter { $0.labelId != choices.suggested?.labelId }
        let taken = Set(options.filter(\.inUse).map(\.labelId))
        let spoken = Dictionary(uniqueKeysWithValues: options.map { ($0.labelId, $0.accessibilityText) })
        let none = PickOption<String?>(id: nil, key: "∅", name: "None", selected: !choices.options.contains { $0.current })
        let rows = (offerNone ? [none] : []) + options.map {
            PickOption<String?>(id: $0.labelId, key: $0.labelId, name: $0.name, selected: $0.current, subtitle: $0.subtitle)
        }
        VStack(alignment: .leading, spacing: 6) {
            if choices.suggested != nil && !options.isEmpty { SectionHeader(text: "Or use a label you have") }
            PickerList(
                options: rows,
                onPick: { o in if !(o.id.map(taken.contains) ?? false) { model?.pickLabel(o.id) } },
                takenText: { o in o.id.map(taken.contains) == true ? "In use" : nil },
                spoken: { o in o.id.flatMap { spoken[$0] } }
            ) {
                NavigationRow(title: "New label…", icon: .plus, showChevron: false, accent: true) { model?.openNewLabel() }
            }
        }
    }
}

private struct RenameSheet: View {
    let form: BillsRenameForm
    let model: BillsModel?
    @FocusState private var focused: Bool

    var body: some View {
        QsSheetContent(title: BillsText.shared.renameTitle(cardName: form.cardName), onClose: { model?.dismissOver() }) {
            QsTextField(
                label: "Name", text: Binding(get: { form.text }, set: { model?.editRename($0) }), error: form.error?.text,
                autocapitalization: .words, onSubmit: { model?.saveRename() }
            )
            .focused($focused)
        } footer: {
            QsPrimaryButton(text: "Save", loading: form.saving, loadingText: "Saving…") { model?.saveRename() }
        }
        .onAppear { if model != nil { focused = true } }
    }
}

/// "Add a bill" (a name) and "Add withholding" (a name and this month's amount).
private struct AddBillSheet: View {
    let form: BillsAddForm
    let model: BillsModel?
    @FocusState private var field: Int?

    var body: some View {
        QsSheetContent(title: form.withholding ? "Add withholding" : "Add a bill", onClose: { model?.dismissOver() }) {
            QsTextField(
                label: form.withholding ? "Name" : "Bill name",
                text: Binding(get: { form.name }, set: { model?.editAddName($0) }),
                placeholder: form.withholding ? "e.g. Mortgage" : "e.g. Lawn care",
                error: form.nameError?.text,
                autocapitalization: .words,
                submitLabel: form.withholding ? .next : .done,
                onSubmit: { if form.withholding { field = 1 } else { model?.saveAdd() } }
            )
            .focused($field, equals: 0)
            if form.withholding {
                QsTextField(
                    label: BillsText.shared.amountField(month: form.month),
                    text: Binding(get: { form.amount }, set: { model?.editAddAmount($0) }),
                    error: form.amountError ? "Enter an amount, like 835.19" : nil,
                    keyboard: .decimalPad,
                    onSubmit: { model?.saveAdd() },
                    prefix: "$"
                )
                .focused($field, equals: 1)
                HelperText(text: "Next month starts from this amount until you change it.")
            }
        } footer: {
            QsPrimaryButton(text: form.withholding ? "Add" : "Add bill", loading: form.saving, loadingText: "Adding…") { model?.saveAdd() }
        }
        .onAppear { if model != nil { field = 0 } }
    }
}

/// What an ⓘ opens. The one for bill cards leads on to the walkthrough, and brings hidden suggestions back.
private struct HintSheet: View {
    let about: BillsHint
    let canShowSuggestions: Bool
    let model: BillsModel?

    var body: some View {
        let hint = BillsText.shared.hint(about: about)
        QsSheetContent(title: hint.title, onClose: { model?.dismissOver() }) {
            ForEach(hint.paragraphs, id: \.self) {
                Text($0).qsStyle(QsType.small).foregroundStyle(QsColors.ink).fixedSize(horizontal: false, vertical: true)
            }
            if about == .cards {
                QsListCard {
                    NavigationRow(title: BillsText.shared.GUIDE_TITLE, icon: .note) { model?.openGuide() }
                    if canShowSuggestions {
                        QsDivider()
                        NavigationRow(title: "Show suggestions", icon: .eye, showChevron: false) { model?.showSuggestions() }
                    }
                }
            }
        }
    }
}

// MARK: The card's sheet

/// A card: its amount, its last 12 months (bars, dashed: no amount that month; the tapped month's caption; average / high /
/// low; where an older card's months come from), its name and label, and Remove. A removed card has none of those three.
struct BillSheetView: View {
    let sheet: BillSheetState
    var model: BillsModel? = nil
    @FocusState private var amountFocused: Bool
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        QsSheetContent(title: sheet.name, subtitle: sheet.subtitle, onClose: { model?.closeSheet() }) {
            if sheet.editable { amountEditor }
            if sheet.posted { PostedNote(labelName: sheet.labelName) }
            chart
            if sheet.actions.nameAndLabel { nameAndLabel }
            if sheet.actions.remove {
                QsListCard {
                    NavigationRow(
                        title: BillsText.shared.removeTitle(month: sheet.month),
                        subtitle: BillsText.shared.removeHelp(kind: sheet.card.kind, month: sheet.month),
                        icon: .trash, showChevron: false
                    ) { model?.removeCard() }
                }
                .padding(.top, QsSpacing.m)
            }
        }
        .onAppear { if model != nil && sheet.editable && sheet.amountText.isEmpty { amountFocused = true } }
    }

    @ViewBuilder private var chart: some View {
        // Just added, not saved yet: no chart to ask for.
        if sheet.card.pending {
            EmptyView()
        } else if sheet.loading {
            SkeletonList(rows: 2)
        } else if let error = sheet.error {
            Text(error).qsStyle(QsType.small).foregroundStyle(QsColors.muted)
        } else {
            if sheet.hasAmounts {
                Text(sheet.caption ?? "").qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink).monospacedDigit()
                    .accessibilityLabel(sheet.spokenCaption ?? "")
                    .accessibilityAddTraits(.updatesFrequently)
                BillBarChart(sheet: sheet, onSelect: { model?.selectBar($0) })
                HStack(spacing: QsSpacing.s) {
                    Stat(label: "12-mo average", value: sheet.stats.average)
                    Stat(label: "High", value: sheet.stats.high)
                    Stat(label: "Low", value: sheet.stats.low)
                }
                // Same height when a label wraps at large text.
                .fixedSize(horizontal: false, vertical: true)
            } else {
                Text("No amounts yet").qsStyle(QsType.small).foregroundStyle(QsColors.muted)
            }
            ForEach(sheet.cardLines, id: \.self) { HelperText(text: $0) }
        }
    }

    /// Withholding has no label: its amounts are set by hand.
    @ViewBuilder private var nameAndLabel: some View {
        // At large text, or for a long one, the value goes under its row's title instead of beside it.
        let under = { (s: String) in typeSize.isLargeFontScale || s.count > 28 }
        let label = sheet.labelName ?? "None"
        QsListCard {
            NavigationRow(title: "Name", subtitle: under(sheet.name) ? sheet.name : nil, icon: .edit, trailing: under(sheet.name) ? nil : sheet.name) {
                model?.openRename()
            }
            if !sheet.withholding {
                QsDivider()
                NavigationRow(title: "Label", subtitle: under(label) ? label : nil, icon: .tag, trailing: under(label) ? nil : label) {
                    model?.openLabelPicker()
                }
            }
        }
        if !sheet.withholding {
            HelperText(text: "Posted transactions with this label fill in this card and replace an amount you typed. Imported amounts stay.")
        }
    }

    @ViewBuilder private var amountEditor: some View {
        QsTextField(
            label: BillsText.shared.amountField(month: sheet.month),
            text: Binding(get: { sheet.amountText }, set: { model?.editAmount($0) }),
            error: sheet.amountError ? "Enter an amount, like 835.19" : nil,
            keyboard: .decimalPad,
            onSubmit: { model?.saveAmount() },
            prefix: "$"
        )
        .focused($amountFocused)
        QsPrimaryButton(text: "Save", loading: sheet.saving, loadingText: "Saving…") { model?.saveAmount() }
        if sheet.typed {
            QsSecondaryButton(text: "Remove amount", size: .large, loading: sheet.removing, loadingText: "Removing…") { model?.removeAmount() }
                .disabled(sheet.saving)
        }
        Text(
            sheet.withholding ? "Next month starts from this amount until you change it."
                : sheet.labelName.map { "Enter what you're paying. When the \($0) transaction posts, the card switches to its amount." }
                ?? "Enter what you're paying. Pick a label below so the posted transaction replaces it."
        )
        .qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
    }
}

/// A bill whose labeled transaction posted: the amount comes from it and can't be changed here.
private struct PostedNote: View {
    let labelName: String?

    var body: some View {
        HStack(alignment: .top, spacing: QsSpacing.s) {
            QsIconView(.checkCircle, size: 16).foregroundStyle(QsColors.muted).padding(.top, 1)
            Text(labelName.map { "The \($0) transaction has posted, so this card shows its amount. It can't be changed here." }
                 ?? "The transaction has posted, so this card shows its amount. It can't be changed here.")
                .qsStyle(QsType.small).foregroundStyle(QsColors.ink)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, QsSpacing.m)
        .padding(.vertical, 10)
        .background(QsColors.surface, in: RoundedRectangle(cornerRadius: QsRadius.control))
        .overlay { RoundedRectangle(cornerRadius: QsRadius.control).strokeBorder(QsColors.hairline) }
        .accessibilityElement(children: .combine)
    }
}

/// The bars, one column per month; where an older card's months end, a hairline from the top of the bars past the month
/// letters (VoiceOver skips it: the month's caption says it).
private struct BillBarChart: View {
    let sheet: BillSheetState
    let onSelect: (Int) -> Void

    private static let gap: CGFloat = 4
    /// 4pt, the 1pt line and 4pt.
    private static let dividerGap: CGFloat = 9

    var body: some View {
        let points = sheet.points
        let heights = sheet.heights
        let dividers = sheet.dividers
        VStack(spacing: 0) {
            // Payee changes, above the bar where the new one starts (left half starts over it, right half ends over it).
            if !sheet.changes.isEmpty {
                HStack(spacing: 0) {
                    ForEach(points.indices, id: \.self) { i in
                        let late = i >= points.count / 2
                        Color.clear.frame(maxWidth: .infinity, maxHeight: 16)
                            .overlay(alignment: late ? .trailing : .leading) {
                                if let p = sheet.changes[i] {
                                    Text(p).qsStyle(QsType.caption).foregroundStyle(QsColors.muted).lineLimit(1).fixedSize()
                                }
                            }
                        gap(after: i, count: points.count, dividers: dividers, line: false)
                    }
                }
                .padding(.bottom, 2)
                .accessibilityHidden(true)
            }
            HStack(alignment: .bottom, spacing: 0) {
                ForEach(points.indices, id: \.self) { i in
                    VStack(spacing: 0) {
                        bar(i, height: heights.indices.contains(i) ? heights[i] : nil)
                        QsDivider()
                        Text(points[i].monthInitial).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                            .padding(.top, 4).accessibilityHidden(true)
                    }
                    gap(after: i, count: points.count, dividers: dividers, line: true)
                }
            }
            .padding(.bottom, dividers.isEmpty ? 0 : 4)
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("\(sheet.name), last 12 months")
    }

    private func bar(_ i: Int, height: Float?) -> some View {
        let on = i == sheet.selected
        return Button { onSelect(i) } label: {
            GeometryReader { g in
                VStack(spacing: 0) {
                    Spacer(minLength: 0)
                    if let height {
                        UnevenRoundedRectangle(topLeadingRadius: 4, topTrailingRadius: 4)
                            .fill(on ? QsColors.accent : QsColors.accent.opacity(0.55))
                            .frame(height: g.size.height * CGFloat(height))
                    } else {
                        // No amount that month: a dashed stub, unlike a $0 bill.
                        HStack(spacing: 2) { ForEach(0..<3, id: \.self) { _ in Rectangle().fill(QsColors.hairline) } }.frame(height: 2)
                    }
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .frame(height: 140)
        .accessibilityLabel(BillsDisplayKt.spokenCaption(sheet.points, index: Int32(i), cardName: sheet.name))
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    /// The space after month `i`: wider, with a line, where an older card's months end. The axis runs under it.
    @ViewBuilder private func gap(after i: Int, count: Int, dividers: Set<Int>, line: Bool) -> some View {
        if i < count - 1 {
            let divider = dividers.contains(i)
            let width = divider ? Self.dividerGap : Self.gap
            if line {
                // As tall as a month's column: its bar, the axis and its letter.
                VStack(spacing: 0) {
                    Color.clear.frame(height: 140)
                    QsDivider()
                    Text(" ").qsStyle(QsType.caption).padding(.top, 4).hidden()
                }
                .frame(width: width)
                .overlay { if divider { Rectangle().fill(QsColors.hairline).frame(width: 1).padding(.bottom, -4) } }
                .accessibilityHidden(true)
            } else {
                Color.clear.frame(width: width, height: 1)
            }
        }
    }
}

private struct Stat: View {
    let label: String
    let value: String

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(label).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
            Text(value).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink).monospacedDigit().lineLimit(1).minimumScaleFactor(0.8)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, QsSpacing.s)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        // iOS sheets sit on ground (Android's sit on surface), so the tile is surface with a hairline.
        .background(QsColors.surface, in: RoundedRectangle(cornerRadius: QsRadius.control))
        .overlay { RoundedRectangle(cornerRadius: QsRadius.control).strokeBorder(QsColors.hairline) }
        .accessibilityElement(children: .combine)
    }
}
