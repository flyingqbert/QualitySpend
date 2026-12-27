import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// Accounts › account settings with a balance alert (design/balance-alerts/custom-amounts.md §3, phase C1: the switch;
/// the amount field comes in C3; Android `AccountsBalanceAlertsSnapshotTest`), each light, dark and AX1: the card on at
/// $500, off, Paused under a lowered limit, its no-limit helper; checking off, and on with the "off for you" note (AX1:
/// Turn on under its text); a failed save rolled back with its message. A member has no sheet for these accounts.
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

    /// `account` in place of its fake, through the real mapper.
    private func model(_ account: Account, settings: NotificationSettingsDto? = nil) throws -> AccountSettingsModel {
        let connections = data.connections.map { c in
            Connection(
                id: c.id, institutionName: c.institutionName, status: c.status, lastSyncedAt: c.lastSyncedAt, historyPending: c.historyPending,
                accounts: c.accounts.map { $0.id == account.id ? account : $0 }, logoUrl: c.logoUrl, brandColor: c.brandColor, bankCheckedAt: c.bankCheckedAt
            )
        }
        let form = AccountSettingsForm(
            accountId: account.id, limitText: account.manualLimitText, limitError: nil, alertText: nil, alertError: nil,
            rememberedAlertCents: nil, readOnly: false,
            contributionText: nil, contributionError: nil, growthDragBp: nil, drawStartOpen: false, showPlanTable: false
        )
        let m = try XCTUnwrap(AccountsRowsKt.accountSettingsModel(
            form: form, connections: connections, goals: nil, hideBalances: KotlinBoolean(bool: false), peeking: nil, today: data.month,
            editable: true, ownerName: nil
        ))
        return m.withAlertSettings(settings: settings ?? owner)
    }

    private func sheet(_ account: Account, _ name: String, settings: NotificationSettingsDto? = nil, looks: [Look] = Look.allCases, testName: String = #function) throws {
        snap(AccountSettingsSheet(model: try model(account, settings: settings), onClose: {}), named: name, fullScreen: false, looks: looks, testName: testName)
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
}
