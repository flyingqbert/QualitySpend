import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// Accounts › account settings with a balance alert (design/balance-alerts/custom-amounts.md §3, §9; Android
/// `AccountsBalanceAlertsSnapshotTest`), each light, dark and AX1 (sheets are drawn at full height, so AX1 shows the
/// field, its error and every line under it): the card on at $500 with its amount field and the credit limit without
/// Save, a typed limit with Remove limit beside its helper (AX1: under it), off, Paused under a lowered limit (plain
/// field, the switch says why), its no-limit helper; checking off, on with its field, and on with the "off for you" note
/// (AX1: Turn on under its text); field errors (empty, above the limit); a failed save rolled back with its message; bad
/// text on close: Accounts with its message. A member has no sheet for these accounts.
@MainActor
final class AccountsBalanceAlertsSnapshotTests: XCTestCase {
    private let data = FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios)
    private let owner = NotificationSettingsRules.shared.defaults(isOwner: true, mutesMonth: "2026-11")
    private var visa: Account { data.bcuVisa }
    private var checking: Account { data.connections.flatMap(\.accounts).first { $0.id == FakeQualitySpendData.companion.ACCOUNT_SAMPLE }! }

    /// Kotlin `copy` for what these states change: `noLimit` drops the bank's limit (and its available credit).
    private func with(
        _ a: Account, noLimit: Bool = false, creditAlertLeftCents: KotlinLong?? = nil, lowBalanceCents: KotlinLong?? = nil
    ) -> Account {
        a.doCopy(
            id: a.id, name: a.name, mask: a.mask, type: a.type, subtype: a.subtype, shown: a.shown, balance: a.balance,
            available: noLimit ? nil : a.available, creditLimit: noLimit ? nil : a.creditLimit, manualCreditLimit: a.manualCreditLimit,
            inOverview: a.inOverview, pendingReversed: a.pendingReversed, setAside: a.setAside, freeToSpendFigures: a.freeToSpendFigures,
            plan529: a.plan529, creditAlertLeftCents: creditAlertLeftCents ?? a.creditAlertLeftCents, lowBalanceCents: lowBalanceCents ?? a.lowBalanceCents
        )
    }

    /// `account` in place of its fake, through the real mapper; `alertText` / `alertError`: what's typed in the amount.
    private func model(
        _ account: Account, settings: NotificationSettingsDto? = nil, alertText: String? = nil, alertError: String? = nil
    ) throws -> AccountSettingsModel {
        let connections = data.connections.map { c in
            Connection(
                id: c.id, institutionName: c.institutionName, status: c.status, lastSyncedAt: c.lastSyncedAt, historyPending: c.historyPending,
                accounts: c.accounts.map { $0.id == account.id ? account : $0 }, logoUrl: c.logoUrl, brandColor: c.brandColor, bankCheckedAt: c.bankCheckedAt
            )
        }
        let form = AccountSettingsForm(
            accountId: account.id, limitText: account.manualLimitText, limitError: nil, alertText: alertText, alertError: alertError,
            rememberedAlertCents: nil, readOnly: false,
            contributionText: nil, contributionError: nil, growthDragBp: nil, drawStartOpen: false, showPlanTable: false
        )
        let m = try XCTUnwrap(AccountsRowsKt.accountSettingsModel(
            form: form, connections: connections, goals: nil, hideBalances: KotlinBoolean(bool: false), peeking: nil, today: data.month,
            editable: true, ownerName: nil
        ))
        return m.withAlertSettings(settings: settings ?? owner)
    }

    private func sheet(
        _ account: Account, _ name: String, settings: NotificationSettingsDto? = nil, alertText: String? = nil, alertError: String? = nil,
        looks: [Look] = Look.allCases, testName: String = #function
    ) throws {
        let m = try model(account, settings: settings, alertText: alertText, alertError: alertError)
        snap(AccountSettingsSheet(model: m, onClose: {}), named: name, fullScreen: false, looks: looks, testName: testName)
    }

    func testCardOn() throws { try sheet(visa, "balance_alert_card") }

    func testCardOff() throws { try sheet(with(visa, creditAlertLeftCents: .some(nil)), "balance_alert_card_off") }

    /// The amount ($6,000) isn't less than the $5,000 limit (lowered after it was set): kept, and the switch says it's paused.
    func testCardPaused() throws {
        try sheet(with(visa, creditAlertLeftCents: KotlinLong(value: 600_000)), "balance_alert_card_paused")
    }

    func testCardNoLimit() throws { try sheet(with(visa, noLimit: true), "balance_alert_card_no_limit") }

    func testCheckingOff() throws { try sheet(checking, "balance_alert_checking_off") }

    /// Below $500, and the viewer's own Low balance switch is off: the note under the switch (AX1: Turn on under its text).
    func testCheckingOnOffForYou() throws {
        let off = NotificationSwitch.lowBalance.write(s: owner, on: false)
        try sheet(with(checking, lowBalanceCents: KotlinLong(value: 50_000)), "balance_alert_checking_off_for_you", settings: off)
    }

    /// Turning it on didn't save (offline): the switch is back off, and the message says why.
    func testSaveFailed() throws {
        let m = try model(checking)
        let view = VStack(spacing: QsSpacing.m) {
            AccountSettingsSheet(model: m, onClose: {})
            QsToast(text: BalanceAlertDisplay.shared.saveFailed(message: AppErrorOffline.shared.message)).padding(.horizontal, QsSpacing.gutter)
        }
        snap(view, named: "balance_alert_save_failed", fullScreen: false)
    }

    /// A typed-in $4,000 limit: Remove limit beside the bank's helper (under it at AX1).
    func testCardTypedLimit() throws {
        try sheet(AccountsRowsKt.accountWithManualLimit(account: visa, cents: KotlinLong(value: 400_000)), "balance_alert_card_typed_limit")
    }

    /// Keyboard Done on an empty field: its error, ink border; the description still shows the saved $500.
    func testFieldErrorEmpty() throws {
        try sheet(visa, "balance_alert_field_error_empty", alertText: "", alertError: BalanceAlertLevels.Errors.shared.EMPTY)
    }

    func testFieldErrorAboveLimit() throws {
        try sheet(visa, "balance_alert_field_error_above_limit", alertText: "6000", alertError: BalanceAlertLevels.Errors.shared.belowLimit(limitCents: 500_000))
    }

    /// Checking on at $500, the viewer's own switch on: the field and the help lines.
    func testCheckingOn() throws { try sheet(with(checking, lowBalanceCents: KotlinLong(value: 50_000)), "balance_alert_checking_on") }

    /// Closed with "abc" in the field: the sheet is gone, and Accounts' message says the amount wasn't saved and why.
    func testNotSavedOnClose() async throws {
        let app = AppContainer.fake(backend: FakeBackend(data: data))
        let m = AccountsModel(app: app)
        let run = Task { await m.run() }
        defer { run.cancel() }
        let end = Date().addingTimeInterval(3)
        while m.state.rows?.activeAccounts.isEmpty != false || !m.state.canEditAccountSettings || m.state.devices == nil || m.state.familyPeople == nil {
            if Date() > end { XCTFail("timed out"); break }
            try await Task.sleep(for: .milliseconds(20))
        }
        try await Task.sleep(for: .milliseconds(200))
        let view = ZStack(alignment: .bottom) {
            AccountsContent(state: m.state, actions: .init())
            QsToast(text: BalanceAlertDisplay.shared.amountNotSaved(error: BalanceAlertLevels.Errors.shared.NOT_A_NUMBER))
                .padding(.horizontal, QsSpacing.gutter).padding(.bottom, QsSpacing.l)
        }
        snap(view.environment(app), named: "balance_alert_not_saved_on_close")
    }
}
