import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// Accounts › account settings with a balance alert (design/balance-alerts/plan.md §3, §4; Android
/// `AccountsBalanceAlertsSnapshotTest`), each light, dark and AX1: the card's Near-limit row (AX1: value stacked) and
/// its no-limit helper, checking Off, Below $500 and (AX1) Below $2,500, both level lists, the list with the "off for
/// you" note (AX1: Turn on under its text) and a failed save rolled back with its message. A member has no sheet for
/// these accounts, so there's no member state here.
@MainActor
final class AccountsBalanceAlertsSnapshotTests: XCTestCase {
    private let data = FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios)
    private let owner = NotificationSettingsRules.shared.defaults(isOwner: true, mutesMonth: "2026-11")
    private var visa: Account { data.bcuVisa }
    private var checking: Account { data.connections.flatMap(\.accounts).first { $0.id == FakeQualitySpendData.companion.ACCOUNT_SAMPLE }! }

    /// Kotlin `copy` for what these states change: `noLimit` drops the bank's limit (and its available credit).
    private func with(_ a: Account, noLimit: Bool = false, lowBalanceCents: KotlinLong?? = nil) -> Account {
        a.doCopy(
            id: a.id, name: a.name, mask: a.mask, type: a.type, subtype: a.subtype, shown: a.shown, balance: a.balance,
            available: noLimit ? nil : a.available, creditLimit: noLimit ? nil : a.creditLimit, manualCreditLimit: a.manualCreditLimit,
            inOverview: a.inOverview, pendingReversed: a.pendingReversed, setAside: a.setAside, freeToSpendFigures: a.freeToSpendFigures,
            plan529: a.plan529, creditAlertPercent: a.creditAlertPercent, lowBalanceCents: lowBalanceCents ?? a.lowBalanceCents
        )
    }

    /// `account` in place of its fake, through the real mapper.
    private func model(_ account: Account) throws -> AccountSettingsModel {
        let connections = data.connections.map { c in
            Connection(
                id: c.id, institutionName: c.institutionName, status: c.status, lastSyncedAt: c.lastSyncedAt, historyPending: c.historyPending,
                accounts: c.accounts.map { $0.id == account.id ? account : $0 }, logoUrl: c.logoUrl, brandColor: c.brandColor, bankCheckedAt: c.bankCheckedAt
            )
        }
        let form = AccountSettingsForm(
            accountId: account.id, limitText: account.manualLimitText, limitError: nil, savingLimit: false, readOnly: false,
            contributionText: nil, contributionError: nil, growthDragBp: nil, drawStartOpen: false, showPlanTable: false
        )
        return try XCTUnwrap(AccountsRowsKt.accountSettingsModel(
            form: form, connections: connections, goals: nil, hideBalances: KotlinBoolean(bool: false), peeking: nil, today: data.month,
            editable: true, ownerName: nil
        ))
    }

    private func sheet(_ account: Account, _ name: String, looks: [Look] = Look.allCases, testName: String = #function) throws {
        snap(AccountSettingsSheet(model: try model(account), onClose: {}), named: name, fullScreen: false, looks: looks, testName: testName)
    }

    private func list(_ l: AlertLevelList, _ name: String, testName: String = #function) {
        snap(
            BalanceAlertListSheet(list: l, onPick: { _ in }, onTurnOn: { _ in }, onBack: {}, onClose: {}),
            named: name, fullScreen: false, testName: testName
        )
    }

    func testCardRow() throws { try sheet(visa, "balance_alert_card") }

    func testCardNoLimit() throws { try sheet(with(visa, noLimit: true), "balance_alert_card_no_limit") }

    func testCheckingOff() throws { try sheet(checking, "balance_alert_checking_off") }

    func testCheckingBelow500() throws { try sheet(with(checking, lowBalanceCents: KotlinLong(value: 50_000)), "balance_alert_checking_500") }

    /// The longest value, Below $2,500, stacked under the subtitle at AX1.
    func testCheckingBelow2500LargeFont() throws {
        try sheet(with(checking, lowBalanceCents: KotlinLong(value: 250_000)), "balance_alert_checking_2500", looks: [.largeFont])
    }

    func testNearLimitList() {
        list(AlertLevelList(BalanceAlertDisplay.shared.nearLimitList(account: visa, settings: owner)), "balance_alert_near_limit_list")
    }

    func testLowBalanceList() {
        list(AlertLevelList(BalanceAlertDisplay.shared.lowBalanceList(account: checking, settings: owner)), "balance_alert_low_list")
    }

    /// The viewer's own Low balance switch is off: the note above the options (AX1: Turn on under it; every row still there).
    func testLowBalanceListOffForYou() {
        let account = with(checking, lowBalanceCents: KotlinLong(value: 50_000))
        let off = NotificationSwitch.lowBalance.write(s: owner, on: false)
        list(AlertLevelList(BalanceAlertDisplay.shared.lowBalanceList(account: account, settings: off)), "balance_alert_low_list_off_for_you")
    }

    /// Below $500 didn't save (offline): the row is back to Off, and the message says why.
    func testSaveFailed() throws {
        let m = try model(checking)
        let view = VStack(spacing: QsSpacing.m) {
            AccountSettingsSheet(model: m, onClose: {})
            QsToast(text: BalanceAlertDisplay.shared.saveFailed(message: AppErrorOffline.shared.message)).padding(.horizontal, QsSpacing.gutter)
        }
        snap(view, named: "balance_alert_save_failed", fullScreen: false)
    }
}
