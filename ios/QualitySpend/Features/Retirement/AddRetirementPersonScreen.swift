import SwiftUI
@preconcurrency import Shared

/// The Add person wizard (Android `AddRetirementPersonViewModel`): the answers and step logic are shared; this adds the
/// save. Next on the review creates the person once (not optimistic: the server assigns the id).
@MainActor @Observable
final class AddRetirementPersonModel {
    private(set) var answers = RetirementWizard.shared.start()
    private(set) var saving = false
    private(set) var done = false
    private let repos: SharedRepositories
    private let toasts: ToastCenter

    init(app: AppContainer) {
        repos = app.repos
        toasts = app.toasts
    }

    private var today: Kotlinx_datetimeYearMonth { repos.clock.currentMonth() }

    /// The step to draw; the review's projection uses the household's saved returns and tax.
    var view: RetirementWizardView {
        RetirementWizardDisplayKt.retirementWizardView(
            a: answers, settings: repos.retirement.retirement.value.value?.settings ?? RetirementUiState.defaultSettings, today: today
        )
    }

    /// The returns and tax may not be loaded yet (opened straight from Overview).
    func load() async { if repos.retirement.retirement.value.value == nil { _ = try? await repos.retirement.refresh() } }

    func act(_ action: any RetirementWizardAction) {
        // Nothing changes while the save is in flight or after it (a second tap on Save doesn't add twice).
        guard !saving, !done else { return }
        let wasReview = answers.step == .review
        answers = RetirementWizard.shared.reduce(a: answers, action: action, today: today)
        if action is RetirementWizardActionNext, wasReview, answers.step == .review { save() }
    }

    private func save() {
        guard let draft = RetirementWizard.shared.readyToSave(a: answers, today: today) else { return }
        saving = true
        Task {
            let r = try? await repos.retirement.addPerson(draft: draft)
            saving = false
            if let r, case .ok = onEnum(of: r) {
                done = true
            } else {
                let error: AppError = if let r, case .err(let e) = onEnum(of: r) { e.error } else { AppErrorOffline.shared }
                toasts.show(error.writeMessage)
            }
        }
    }
}

struct AddRetirementPersonRoute: View {
    /// Returns to Retirement once the person is created.
    let onSaved: () -> Void
    @Environment(AppContainer.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var model: AddRetirementPersonModel?

    var body: some View {
        Group {
            if let model {
                AddRetirementPersonContent(view: model.view, saving: model.saving, autoFocus: true, onAction: model.act, onClose: { dismiss() })
                    // Swiping back would drop every answer: only Close (step 1) leaves; Back goes a step back.
                    .navigationBarBackButtonHidden()
                    .task { await model.load() }
                    .onChange(of: model.done) { _, done in if done { onSaved() } }
            } else {
                Color.clear
            }
        }
        .onAppear { if model == nil { model = AddRetirementPersonModel(app: app) } }
    }
}

/// One question per step: "Step 2 of 5" and the progress bar, the step's question (the only place the name appears), its
/// control, and Next (Save on the review) pinned at the bottom. Stateless; snapshots render this.
struct AddRetirementPersonContent: View {
    let view: RetirementWizardView
    var saving = false
    var autoFocus = false
    var onAction: (any RetirementWizardAction) -> Void = { _ in }
    var onClose: () -> Void = {}

    var body: some View {
        VStack(spacing: 0) {
            QsTopBar(
                title: "Add a person", onBack: { if view.closes { onClose() } else { onAction(RetirementWizardActionBack.shared) } },
                backLabel: view.closes ? "Close" : "Back", backIcon: view.closes ? .close : .chevronLeft
            ) {
                Text(view.stepLabel).qsStyle(QsType.caption).foregroundStyle(QsColors.muted).padding(.trailing, QsSpacing.m)
            }
            QsStepProgress(done: min(Int(view.step.number), count), total: count).padding(.horizontal, QsSpacing.gutter)
            ScrollView {
                VStack(alignment: .leading, spacing: QsSpacing.l) {
                    Text(view.title).qsStyle(QsType.detailTitle).foregroundStyle(QsColors.ink).accessibilityAddTraits(.isHeader)
                    step
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, QsSpacing.gutter)
                .padding(.top, 20)
                .padding(.bottom, QsSpacing.l)
                .contentShape(Rectangle())
                // Number pads have no Done key: a tap off the field closes the keyboard.
                .onTapGesture { UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil) }
            }
            .scrollDismissesKeyboard(.interactively)
            // Each step starts at the top.
            .id(view.step)
        }
        .qsScreenBackground()
        .toolbar(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            QsPrimaryButton(text: view.primary, loading: saving, loadingText: "Saving…") { onAction(RetirementWizardActionNext.shared) }
                .disabled(!view.primaryEnabled)
                .padding(.horizontal, QsSpacing.gutter)
                .padding(.vertical, QsSpacing.m)
                .background(QsColors.surface)
                .overlay(alignment: .top) { QsDivider() }
                .qsToastsStayAbove()
        }
    }

    private var count: Int { Int(RetirementWizardStep.companion.COUNT) }

    @ViewBuilder private var step: some View {
        switch onEnum(of: view.content) {
        case .who(let s):
            RetirementNameField(text: s.name, error: s.nameError, onChange: { onAction(RetirementWizardActionNameText(text: $0)) })
            VStack(alignment: .leading, spacing: QsSpacing.s) {
                FieldLabel(text: "Birth month and year")
                MonthGridPicker(selected: s.birth, initialYear: s.startYear, rangeStart: s.earliest, rangeEnd: s.latest) {
                    onAction(RetirementWizardActionPickBirth(month: $0))
                }
                if let error = s.birthError { FieldError(text: error) }
                Text(s.help).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
            }
        case .pay(let s): RetirementPayFields(form: s.form, summary: s.summary) { onAction(RetirementWizardActionPayChange(form: $0)) }
        case .balance(let s):
            Text("All retirement accounts together. Update it every month or so from the Retirement screen.").qsStyle(QsType.body).foregroundStyle(QsColors.muted)
            RetirementBalanceField(text: s.text, error: s.error, autoFocus: autoFocus) { onAction(RetirementWizardActionBalanceText(text: $0)) }
        case .dates(let s):
            MonthGridPicker(selected: s.stop, initialYear: s.stop.year, rangeStart: s.earliest, rangeEnd: s.latest) {
                onAction(RetirementWizardActionPickStop(month: $0))
            }
            // Stepping the age moves a stop month nobody picked: the grid follows it.
            .id(s.stop.year)
            VStack(alignment: .leading, spacing: QsSpacing.xs) {
                FieldLabel(text: "Withdrawals start at")
                RetirementAgeField(age: s.age, startText: s.startText, canDecrease: s.canDecrease, canIncrease: s.canIncrease) {
                    onAction(RetirementWizardActionStepWithdrawalAge(delta: $0))
                }
            }
            if let fix = s.fix {
                RetirementFixView(fix: fix) { onAction(RetirementWizardActionFixWithdrawalAge.shared) }
            } else if let summary = s.summary {
                InfoNote(text: summary, icon: .calendar)
            }
        case .years(let s):
            RetirementYearsField(years: s.years, presets: s.presets, untilText: s.untilText, canDecrease: s.canDecrease, canIncrease: s.canIncrease) {
                onAction(RetirementWizardActionSetYears(years: $0))
            }
        case .review(let s):
            QsListCard {
                ForEach(Array(s.rows.enumerated()), id: \.offset) { i, row in
                    if i > 0 { QsDivider() }
                    NavigationRow(title: row.title, subtitle: row.value, trailingIcon: .edit) { onAction(RetirementWizardActionGoTo(step: row.step)) }
                        .accessibilityHint("Edit")
                }
            }
            QsCard(background: QsColors.accentSoft) {
                Text(Self.emphasized(s.projection, s.emphasis)).qsStyle(QsType.body).foregroundStyle(QsColors.ink).accessibilityLabel(s.projection)
            }
        }
    }

    /// `text` with each of `bold` in semibold; "$4,402/mo" never breaks after the slash (word joiner).
    static func emphasized(_ text: String, _ bold: [String]) -> AttributedString {
        func keep(_ s: String) -> String { s.replacingOccurrences(of: "/", with: "/\u{2060}") }
        var out = AttributedString(keep(text))
        for part in bold { if let r = out.range(of: keep(part)) { out[r].font = QsType.bodyStrong.font } }
        return out
    }
}
