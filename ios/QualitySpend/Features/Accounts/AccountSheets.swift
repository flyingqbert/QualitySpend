import SwiftUI
@preconcurrency import Shared

/// Manage Plaid accounts: every account grouped by bank, a switch each; changes apply at once (optimistic).
struct ManageAccountsSheet: View {
    let state: AccountsUiState
    let onSetShown: (String, Bool) -> Void
    let onClose: () -> Void

    var body: some View {
        QsSheetContent(title: "Manage Plaid accounts", subtitle: state.activeSummary, onClose: onClose) {
            ForEach(state.connections.filter { !$0.accounts.isEmpty }, id: \.id) { conn in
                VStack(alignment: .leading, spacing: 0) {
                    Text(conn.name).qsStyle(QsType.label).foregroundStyle(QsColors.muted).accessibilityAddTraits(.isHeader).padding(.bottom, 2)
                    ForEach(Array(conn.accounts.enumerated()), id: \.element.id) { i, a in
                        if i > 0 { QsDivider() }
                        QsLabeledSwitch(
                            label: a.title, isOn: Binding(get: { a.shown }, set: { onSetShown(a.id, $0) }), description: a.typeLabel,
                            enabled: a.canToggle, accessibilityLabel: a.accessibilityLabel, accessibilityValue: a.stateDescription
                        )
                        .padding(.vertical, 4)
                    }
                }
            }
        } footer: {
            Text("Hidden accounts keep syncing but are left out of transactions and budgets.")
                .qsStyle(QsType.caption).foregroundStyle(QsColors.muted).frame(maxWidth: .infinity, alignment: .leading)
            QsPrimaryButton(text: "Done", size: .medium, action: onClose).padding(.top, 6)
        }
    }
}

/// One account's settings: Count in Overview & budgets and (cards, credit lines) a typed-in credit limit. A savings
/// account shows its set-aside breakdown first, a 529 its Projection. A member sees no switches at all.
struct AccountSettingsSheet: View {
    let model: AccountSettingsModel
    var onInOverview: (Bool) -> Void = { _ in }
    var onEditLimit: (String) -> Void = { _ in }
    var onSaveLimit: () -> Void = {}
    var onClearLimit: () -> Void = {}
    var onPendingReversed: (Bool) -> Void = { _ in }
    var plan = Plan529Actions()
    var onTogglePeek: (AccountsPeek) -> Void = { _ in }
    let onClose: () -> Void

    var body: some View {
        QsSheetContent(title: model.title, subtitle: model.typeLabel, onClose: onClose) {
            if let plan529 = model.plan529 {
                ProjectionSection(model: plan529, actions: plan) { onTogglePeek(AccountsPeekProjection(accountId: model.accountId)) }
            }
            if let b = model.breakdown, let value = b.value {
                SetAsideBreakdownCard(b: value, hidden: b.hidden, peekable: b.peekable) {
                    onTogglePeek(AccountsPeekBreakdown(accountId: model.accountId))
                }
            }
            if !model.readOnly {
                QsListCard {
                    QsLabeledSwitch(
                        label: "Count in Overview & budgets", isOn: Binding(get: { model.shown && model.inOverview }, set: onInOverview),
                        description: "Off: still in Transactions and search, left out of Overview and budget totals", enabled: model.shown
                    )
                    .padding(.horizontal, QsSpacing.l).padding(.vertical, QsSpacing.m)
                    if model.canReversePending {
                        QsDivider()
                        QsLabeledSwitch(
                            label: "Pending charges come in reversed", isOn: Binding(get: { model.pendingReversed }, set: onPendingReversed),
                            description: "For banks that send pending purchases as credits. On: they count as spending until they post"
                        )
                        .padding(.horizontal, QsSpacing.l).padding(.vertical, QsSpacing.m)
                    }
                }
                if model.canSetLimit { limit }
            }
        } footer: {
            QsPrimaryButton(text: "Done", size: .medium, action: onClose)
        }
    }

    private var limit: some View {
        VStack(alignment: .leading, spacing: QsSpacing.s) {
            QsTextField(
                label: "Credit limit", text: Binding(get: { model.form.limitText }, set: onEditLimit),
                placeholder: model.bankLimit.map { String($0.drop(while: { $0 == "$" })) } ?? "5,000.00", error: model.form.limitError,
                keyboard: .decimalPad, onSubmit: { if model.limitChanged { onSaveLimit() } }, prefix: "$"
            )
            HelperText(text: model.bankLimit.map { "Your bank reports \($0). Enter a different limit to use yours instead." }
                ?? "Your bank doesn't report a limit. Enter it to see how much credit is left.")
            HStack(spacing: QsSpacing.s) {
                QsSecondaryButton(text: "Save limit", size: .small, loading: model.form.savingLimit, loadingText: "Saving…", action: onSaveLimit)
                    .fixedSize()
                    .disabled(!model.limitChanged || model.form.limitText.trimmingCharacters(in: .whitespaces).isEmpty)
                if model.savedLimit != nil {
                    QsTextButton(text: "Remove limit", muted: true, action: onClearLimit)
                }
            }
        }
    }
}

/// The balance, then what's taken off it (pending, each goal: muted), a hairline, then Free to spend (warning below $0).
struct SetAsideBreakdownCard: View {
    let b: SetAsideBreakdown
    var hidden = false
    var peekable = false
    var onTogglePeek: () -> Void = {}

    var body: some View {
        QsCard(spacing: QsSpacing.s) {
            ForEach(Array(b.lines.enumerated()), id: \.offset) { i, line in
                let muted = line.kind != .balance
                HStack(spacing: QsSpacing.m) {
                    Text(line.label).qsStyle(QsType.body).foregroundStyle(muted ? QsColors.muted : QsColors.ink).frame(maxWidth: .infinity, alignment: .leading)
                    Text(line.amountText).qsStyle(QsType.body).monospacedDigit().foregroundStyle(muted ? QsColors.muted : QsColors.ink)
                    if peekable {
                        if i == 0 {
                            PeekButton(hidden: hidden, label: hidden ? "Show amounts" : "Hide amounts", action: onTogglePeek).padding(.trailing, -QsSpacing.m)
                        } else {
                            Color.clear.frame(width: QsSpacing.touchTarget - QsSpacing.m, height: 1)
                        }
                    }
                }
                .accessibilityElement(children: i == 0 && peekable ? .contain : .ignore)
            }
            QsDivider()
            HStack(spacing: QsSpacing.m) {
                Text(b.freeLabel).qsStyle(QsType.bodyStrong).foregroundStyle(QsColors.ink).frame(maxWidth: .infinity, alignment: .leading)
                Text(b.freeText).qsStyle(QsType.bodyStrong).monospacedDigit().foregroundStyle(b.over ? QsColors.warning : QsColors.ink)
                if peekable { Color.clear.frame(width: QsSpacing.touchTarget - QsSpacing.m, height: 1) }
            }
            if let over = b.overText { OverByText(text: over) }
        }
        .accessibilityElement(children: peekable ? .contain : .ignore)
        .accessibilityLabel(b.accessibilityText)
    }
}

/// Delete account: what goes, that it can't be undone, one danger button.
struct DeleteAccountSheet: View {
    let form: DeleteAccountForm
    let onConfirm: () -> Void
    let onClose: () -> Void

    var body: some View {
        QsSheetContent(title: "Delete your account?", onClose: onClose) {
            Text(form.body).qsStyle(QsType.small).foregroundStyle(QsColors.ink)
            Text("You can sign in again later to start a new, empty account.").qsStyle(QsType.small).foregroundStyle(QsColors.muted)
        } footer: {
            QsPrimaryButton(
                text: "Delete my account", icon: .trash, size: .medium, loading: form.deleting, loadingText: "Deleting…", destructive: true, action: onConfirm
            )
        }
    }
}
