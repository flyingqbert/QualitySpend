import SwiftUI
@preconcurrency import Shared

/// A person's Balance sheet (design/retirement-balances/plan.md §3.2; Android `RetirementBalanceSheetContent`), drawn
/// from shared `RetirementBalanceSheet`:
/// - Typed: the field first with the keyboard up, the accounts to tick below it, Save.
/// - Released: the one-time note, then the accounts, then "Or type it in" (keyboard down).
/// - Linked: the read-only total, the accounts (ticks save; no Save).
/// - Paused: why (re-auth: the warning line, body and Fix), the prefilled field, "A newer sync replaces this.", the accounts.
/// - Member: no ticks (plain rows) and no Fix; the field and Save stay.
/// The editor always shows real amounts (Hide balances doesn't mask it). `model` is nil in snapshots.
struct RetirementBalanceSheetView: View {
    let sheet: RetirementSheetUiBalance
    /// Nil until the plan is loaded: today's typed sheet.
    let balance: RetirementBalanceSheet?
    var fixPreparing = false
    var model: RetirementModel? = nil

    var body: some View {
        let title = balance?.title ?? sheet.title
        let subtitle = balance?.subtitle ?? sheet.subtitle
        if balance?.showSave == false {
            QsSheetContent(title: title, subtitle: subtitle, onClose: close) { content }
        } else {
            QsSheetContent(title: title, subtitle: subtitle, onClose: close) { content } footer: {
                QsPrimaryButton(text: "Save") { model?.saveBalance() }
            }
        }
    }

    private func close() { model?.closeSheet() }

    @ViewBuilder private var content: some View {
        if let b = balance {
            if let note = b.note { InfoNote(text: note, icon: .info) }
            if let paused = b.paused { RetirementPausedBlock(paused: paused, preparing: fixPreparing) { model?.fix(paused.itemId) } }
            if let total = b.total {
                RetirementTotalCard(total: total)
                sections(b)
            } else if b.order == .accountsFirst {
                sections(b)
                field(b)
            } else {
                field(b)
                sections(b)
            }
            if let helper = b.helper { HelperText(text: helper) }
        } else {
            FieldLabel(text: RetirementBalanceDisplay.shared.TYPED_FIELD_LABEL)
            RetirementBalanceField(text: sheet.text, error: sheet.error, autoFocus: model != nil) { model?.editBalance($0) }
        }
    }

    private func sections(_ b: RetirementBalanceSheet) -> some View {
        RetirementAccountSections(sections: b.sections) { id, checked in model?.toggleAccount(id, checked) }
    }

    /// The typed field (Typed, Released, Paused). The keyboard comes up only where the sheet says (a typed person who has
    /// typed before), never over accounts that come first.
    @ViewBuilder private func field(_ b: RetirementBalanceSheet) -> some View {
        if let label = b.fieldLabel {
            VStack(alignment: .leading, spacing: 6) {
                FieldLabel(text: label)
                RetirementBalanceField(text: sheet.text, error: sheet.error, autoFocus: model != nil && b.focusField) { model?.editBalance($0) }
                if let helper = b.fieldHelper { HelperText(text: helper) }
            }
        }
    }
}

/// Why a linked balance isn't syncing. Re-auth: the warning status line (icon + words; the only warning color here), the
/// muted body and, for the owner, "Fix Vanguard" (full width at large text). Other reasons: one muted note.
struct RetirementPausedBlock: View {
    let paused: RetirementPausedView
    var preparing = false
    let onFix: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if paused.isReauth {
            QsCard {
                VStack(alignment: .leading, spacing: QsSpacing.xs) {
                    ConnectionStatusText(state: .needsReauth, label: paused.title)
                    if let body = paused.body {
                        Text(body).qsStyle(QsType.caption).foregroundStyle(QsColors.muted).fixedSize(horizontal: false, vertical: true)
                    }
                    if let fix = paused.fixLabel {
                        QsSecondaryButton(text: fix, emphasis: true, loading: preparing, loadingText: "Opening Plaid…", action: onFix)
                            .fixedSize(horizontal: !typeSize.isLargeFontScale, vertical: false)
                            .padding(.top, QsSpacing.s)
                    }
                }
                .accessibilityElement(children: .contain)
            }
        } else {
            InfoNote(text: paused.title, icon: paused.hiddenIcon ? .eyeOff : .info)
        }
    }
}

/// "Balance today / From 2 accounts   $1,007,700.58": read-only (Linked, and the wizard with ticks). Wraps at large text.
struct RetirementTotalCard: View {
    let total: RetirementBalanceTotal

    var body: some View {
        QsCard { AtRow(label: total.label, detail: total.detail, amount: total.amount, spoken: total.spoken) }
    }
}

/// Each group's header and its accounts as checkbox rows with amounts (`onToggle` with the new state). A row that isn't
/// checkable (a member's) is plain; another person's account offers "Move to Matt" to VoiceOver.
struct RetirementAccountSections: View {
    let sections: [RetirementAccountSection]
    let onToggle: (_ accountId: String, _ checked: Bool) -> Void

    var body: some View {
        ForEach(sections, id: \.header) { section in
            VStack(alignment: .leading, spacing: 6) {
                SectionHeader(text: section.header)
                QsListCard {
                    ForEach(Array(section.rows.enumerated()), id: \.element.accountId) { i, row in
                        if i > 0 { QsDivider() }
                        QsCheckboxRow(
                            text: row.title, checked: row.checked, description: row.subtitle, amount: row.amount, inCard: true,
                            accessibilityLabel: row.spoken,
                            customAction: row.moveAction.map { name in (name: name, run: { onToggle(row.accountId, true) }) },
                            onChange: row.checkable ? { onToggle(row.accountId, $0) } : nil
                        )
                    }
                }
            }
        }
    }
}
