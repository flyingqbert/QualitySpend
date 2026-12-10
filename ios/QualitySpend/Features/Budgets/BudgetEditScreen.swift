import SwiftUI
@preconcurrency import Shared

/// Edit budgets (Android `BudgetEditViewModel`): every category's monthly amount and rollover, saved together.
@MainActor @Observable
final class BudgetEditModel {
    /// "November 2026"
    let monthTitle: String
    var rows: [BudgetEditRow] = []
    private(set) var loading = true
    private(set) var error: String?
    private(set) var saving = false
    private(set) var done = false

    private let categories: CategoriesRepository
    private let toasts: ToastCenter

    init(app: AppContainer, month: Kotlinx_datetimeYearMonth) {
        categories = app.repos.categories
        toasts = app.toasts
        monthTitle = Formatters.shared.monthTitle(ym: month)
        if let cached = categories.categories.value.value as? [QsCategory] {
            rows = BudgetsRowsKt.budgetEditRows(categories: cached)
            loading = false
        }
    }

    /// The footer's sums of what's typed (shared, so both apps add up the same way).
    var totals: TypedBudgetTotals {
        BudgetDisplayKt.typedBudgetTotals(rows: rows.map { TypedBudget(amountText: $0.amountText, rollover: $0.rollover) })
    }

    func load() async {
        if rows.isEmpty { loading = true }
        error = nil
        guard let r = try? await categories.refresh() else {
            if rows.isEmpty { loading = false; error = AppErrorOffline.shared.readMessage }
            return
        }
        switch onEnum(of: r) {
        // Fresh values, unless the person already started typing.
        case .ok(let ok): if loading || rows.isEmpty, let list = ok.value as? [QsCategory] { rows = BudgetsRowsKt.budgetEditRows(categories: list) }
        case .err(let e): if rows.isEmpty { error = e.error.readMessage }
        }
        loading = false
    }

    func setAmount(_ id: String, _ text: String) { edit(id) { $0.doCopy(id: $0.id, name: $0.name, amountText: text, rollover: $0.rollover, error: false) } }
    func setRollover(_ id: String, _ on: Bool) { edit(id) { $0.doCopy(id: $0.id, name: $0.name, amountText: $0.amountText, rollover: on, error: $0.error) } }

    private func edit(_ id: String, _ f: (BudgetEditRow) -> BudgetEditRow) {
        rows = rows.map { $0.id == id ? f($0) : $0 }
    }

    func save() {
        guard !saving else { return }
        // Empty = no budget (track only); anything else must parse.
        let checked = rows.map { $0.doCopy(id: $0.id, name: $0.name, amountText: $0.amountText, rollover: $0.rollover, error: $0.amountInvalid) }
        if checked.contains(where: \.error) {
            rows = checked
            toasts.show("Fix the highlighted amounts.")
            return
        }
        let original = Dictionary(((categories.categories.value.value as? [QsCategory]) ?? []).map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        saving = true
        Task {
            for row in checked {
                guard let c = original[row.id] else { continue }
                if row.budgetDiffers(category: c) {
                    if let message = await Self.failure(try? await categories.setBudget(id: c.id, monthlyBudget: row.budget)) { return fail(message) }
                }
                if row.rollover != c.rollover {
                    if let message = await Self.failure(try? await categories.setRollover(id: c.id, rollover: row.rollover)) { return fail(message) }
                }
            }
            saving = false
            toasts.show("Budgets saved.")
            done = true
        }
    }

    private static func failure(_ r: ApiResult?) async -> String? {
        guard let r else { return AppErrorOffline.shared.message }
        if case .err(let e) = onEnum(of: r) { return e.error.message }
        return nil
    }

    private func fail(_ message: String) {
        saving = false
        toasts.show(message)
    }
}

struct BudgetEditRoute: View {
    let month: Kotlinx_datetimeYearMonth
    @Environment(AppContainer.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var model: BudgetEditModel?

    var body: some View {
        Group {
            if let model {
                BudgetEditScreen(model: model, onBack: { dismiss() })
                    .task { await model.load() }
                    .onChange(of: model.done) { if model.done { dismiss() } }
            } else {
                Color.clear
            }
        }
        .onAppear { if model == nil { model = BudgetEditModel(app: app, month: month) } }
    }
}

/// m-budget-edit.
struct BudgetEditScreen: View {
    @Bindable var model: BudgetEditModel
    let onBack: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(spacing: 0) {
            QsTopBar(title: "Edit budgets", onBack: onBack, backLabel: "Cancel and go back to budgets")
            ScrollView {
                VStack(alignment: .leading, spacing: QsSpacing.m) {
                    HelperText(text: "Monthly amounts for \(model.monthTitle) onward. Leave an amount empty for no budget (track only). Rollover: unused budget carries forward; overspend reduces next month.")
                    if model.loading {
                        SkeletonList(rows: 7)
                    } else if let error = model.error {
                        ErrorState(message: error, onRetry: { Task { await model.load() } })
                    } else {
                        table
                    }
                }
                .padding(.horizontal, QsSpacing.gutter)
                .padding(.top, QsSpacing.xs)
                .padding(.bottom, QsSpacing.xl)
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .qsScreenBackground()
        .toolbar(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            // Large text: Save above Cancel, full width, so neither label breaks mid-word.
            let layout = stacked ? AnyLayout(VStackLayout(spacing: QsSpacing.s)) : AnyLayout(QsWeightedRow(weights: [1, 2]))
            layout {
                if stacked { save }
                QsSecondaryButton(text: "Cancel", size: .large, action: onBack)
                if !stacked { save }
            }
            .padding(.horizontal, QsSpacing.gutter)
            .padding(.vertical, QsSpacing.m)
            .background(QsColors.surface)
            .overlay(alignment: .top) { QsDivider() }
            .qsToastsStayAbove()
        }
    }

    private var stacked: Bool { typeSize.isLargeFontScale }

    private var save: some View {
        QsPrimaryButton(text: "Save budgets", loading: model.saving, loadingText: "Saving…", action: model.save)
            .disabled(model.loading || model.error != nil)
    }

    private var table: some View {
        QsListCard {
            // Large text: each row stacks (name above amount + switch), so the 3-column header goes.
            if !stacked {
                HStack {
                    Text("Category").frame(maxWidth: .infinity, alignment: .leading)
                    Text("Monthly budget").frame(width: 128, alignment: .trailing)
                    Text("Rollover").frame(width: 72, alignment: .trailing)
                }
                .qsStyle(QsType.captionStrong).foregroundStyle(QsColors.muted)
                .padding(.horizontal, QsSpacing.l)
                .padding(.top, 10)
                .padding(.bottom, 6)
                .accessibilityHidden(true)
                QsDivider()
            }
            ForEach(Array(model.rows.enumerated()), id: \.element.id) { i, row in
                rowView(row, isLast: i == model.rows.count - 1, index: i)
                QsDivider()
            }
            let t = model.totals
            HStack {
                Text("Total").qsStyle(QsType.bodyStrong).foregroundStyle(QsColors.ink).frame(maxWidth: .infinity, alignment: .leading)
                MoneyText(text: t.totalText).frame(width: stacked ? nil : 128, alignment: .trailing)
                Text("\(t.rolloverCount) of \(t.budgetedCount)").qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                    .frame(width: stacked ? nil : 72, alignment: .trailing)
                    .accessibilityLabel("\(t.rolloverCount) of \(t.budgetedCount) roll over")
            }
            .padding(.horizontal, QsSpacing.l)
            .frame(minHeight: QsSpacing.touchTarget)
            .accessibilityElement(children: .combine)
        }
    }

    @ViewBuilder private func rowView(_ row: BudgetEditRow, isLast: Bool, index: Int) -> some View {
        let name = Text(row.name).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink).accessibilityHidden(true)
        VStack(alignment: .leading, spacing: QsSpacing.xs) {
            if stacked { name.padding(.vertical, 4) }
            HStack(spacing: 0) {
                if stacked { Spacer(minLength: 0) } else { name.frame(maxWidth: .infinity, alignment: .leading) }
                QsTextField(
                    label: "Monthly budget for \(row.name)",
                    text: Binding(get: { row.amountText }, set: { model.setAmount(row.id, $0) }),
                    placeholder: "No budget",
                    error: row.error ? "Enter an amount like 250 or 49.99." : nil,
                    keyboard: .decimalPad,
                    submitLabel: isLast ? .done : .next,
                    showLabel: false,
                    prefix: "$"
                )
                .frame(width: stacked ? 168 : 128)
                // No budget (track only): nothing to roll over, so the switch is off and disabled.
                Toggle("Rollover for \(row.name)", isOn: Binding(get: { row.rollover && row.hasBudget }, set: { model.setRollover(row.id, $0) }))
                    .labelsHidden()
                    .tint(QsColors.accent)
                    .disabled(!row.hasBudget)
                    .accessibilityValue(row.hasBudget ? (row.rollover ? "On" : "Off") : "Not available without a budget")
                    .frame(width: 72, alignment: .trailing)
            }
        }
        .padding(.horizontal, QsSpacing.l)
        .padding(.vertical, 6)
    }
}
