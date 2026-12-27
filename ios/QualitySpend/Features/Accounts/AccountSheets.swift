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
/// account shows its set-aside breakdown first, a 529 its Projection. A member sees no switches at all. The owner's
/// balance alert switch and amount (`model.balanceAlert`) sit under the credit limit for cards, after the switches for
/// checking and savings. The credit limit and the alert amount save on the keyboard's Done (its toolbar), blur and the
/// sheet closing (custom-amounts.md §3.3): no Save button.
struct AccountSettingsSheet: View {
    let model: AccountSettingsModel
    var onInOverview: (Bool) -> Void = { _ in }
    var onEditLimit: (String) -> Void = { _ in }
    /// Keyboard Done or blur on the credit limit.
    var onSaveLimit: () -> Void = {}
    var onClearLimit: () -> Void = {}
    var onPendingReversed: (Bool) -> Void = { _ in }
    var plan = Plan529Actions()
    var onTogglePeek: (AccountsPeek) -> Void = { _ in }
    /// "Counts toward retirement" (eligible accounts while Retirement has someone); nil hides the row.
    var countsToward: RetirementCountsToward? = nil
    var onOpenCountsToward: () -> Void = {}
    /// The Near-limit / Low balance switch: on saves the pre-fill, off clears it.
    var onSetBalanceAlert: (Bool) -> Void = { _ in }
    /// The alert's amount field, as typed.
    var onEditAlertAmount: (String) -> Void = { _ in }
    /// Keyboard Done or blur on the alert amount.
    var onSaveAlertAmount: () -> Void = {}
    /// The alert's "off for you" note: Turn on this person's own switch.
    var onTurnOnBalanceAlerts: (NotificationSwitch) -> Void = { _ in }
    let onClose: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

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
                // Checking and savings: right after the switches (cards: under the credit limit, which it depends on).
                if !model.canSetLimit, let alert = model.balanceAlert { alertView(alert) }
                if let ct = countsToward { countsTowardRow(ct) }
                if model.canSetLimit {
                    limit
                    if let alert = model.balanceAlert { alertView(alert) }
                }
            }
        } footer: {
            QsPrimaryButton(text: "Done", size: .medium, action: onClose)
        }
        // The decimal pad has no return key: Done over the keyboard ends editing, which saves (blur).
        .keyboardDone()
    }

    private func alertView(_ alert: BalanceAlertSheetItem) -> some View {
        BalanceAlertItemView(
            item: alert, onSet: onSetBalanceAlert, onEditAmount: onEditAlertAmount, onSaveAmount: onSaveAlertAmount, onTurnOn: onTurnOnBalanceAlerts
        )
    }

    /// The person it counts for ("Matt" / "No"); opens the picker. Read-only (no chevron) for whoever can't change it.
    @ViewBuilder private func countsTowardRow(_ ct: RetirementCountsToward) -> some View {
        QsListCard {
            if ct.canChange {
                NavigationRow(title: ct.title, subtitle: ct.subtitle, action: onOpenCountsToward)
            } else {
                QsCheckboxRow(text: ct.title, checked: false, description: ct.subtitle, inCard: true, onChange: nil)
            }
        }
    }

    /// Saves on Done and blur like the alert amount (custom-amounts.md §3.3); Remove limit beside the helper (under it at
    /// large sizes) once a limit is typed in.
    private var limit: some View {
        VStack(alignment: .leading, spacing: QsSpacing.s) {
            QsTextField(
                label: "Credit limit", text: Binding(get: { model.form.limitText }, set: onEditLimit),
                placeholder: model.bankLimit.map { String($0.drop(while: { $0 == "$" })) } ?? "5,000.00", error: model.form.limitError,
                keyboard: .decimalPad, onSubmit: onSaveLimit, prefix: "$",
                onFocusChange: { on in if !on { onSaveLimit() } }
            )
            let helper = HelperText(text: model.bankLimit.map { "Your bank reports \($0). Enter a different limit to use yours instead." }
                ?? "Your bank doesn't report a limit. Enter it to see how much credit is left.")
            if model.savedLimit == nil {
                helper.frame(maxWidth: .infinity, alignment: .leading)
            } else if typeSize.isLargeFontScale {
                VStack(alignment: .leading, spacing: 0) {
                    helper
                    // The button's own 12pt inset: its label lines up with the helper's text.
                    QsTextButton(text: "Remove limit", muted: true, action: onClearLimit).padding(.leading, QsSpacing.xs - QsSpacing.m)
                }
            } else {
                HStack(spacing: QsSpacing.s) {
                    helper.frame(maxWidth: .infinity, alignment: .leading)
                    QsTextButton(text: "Remove limit", muted: true, action: onClearLimit).fixedSize()
                }
            }
        }
    }
}

/// "Counts toward retirement" (design/retirement-balances §3.5): the people as plain names (no person squares: their
/// colors are Retirement's own) and "Not counted". A tap saves and goes back to the account's sheet; no Done.
struct CountsTowardSheet: View {
    let model: RetirementCountsToward
    let onPick: (String?) -> Void
    let onClose: () -> Void

    var body: some View {
        QsSheetContent(title: model.sheetTitle, subtitle: model.sheetSubtitle, onClose: onClose) {
            PickerList(
                options: model.options.map { PickOption<String?>(id: $0.personId, key: $0.personId ?? "none", name: $0.label, selected: $0.selected) },
                onPick: { onPick($0.id) }
            )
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
