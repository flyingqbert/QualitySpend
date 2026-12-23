import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// Accounts › Notifications sheet (design/push-notifications/settings-sheet.md §Snapshots, Android
/// `NotificationsSnapshotTest`), each light, dark and AX1, plus the Accounts row with its "Off".
@MainActor
final class NotificationsSnapshotTests: XCTestCase {
    private let owner = NotificationSettingsRules.shared.defaults(isOwner: true, mutesMonth: "2026-11")
    private let member = NotificationSettingsRules.shared.defaults(isOwner: false, mutesMonth: "2026-11")
    private let granted = NotificationPermission.companion.Granted

    private func loaded(_ s: NotificationSettingsDto) -> Loadable<NotificationSettingsDto> { Loadable(value: s, loading: false, error: nil) }
    private func permission(_ status: PermissionStatus) -> NotificationPermission { NotificationPermission(status: status, blockedChannels: []) }

    private func sheet(_ name: String, _ state: NotificationsUiState, file: StaticString = #filePath, testName: String = #function, line: UInt = #line) {
        snap(NotificationsSheet(state: state), named: name, fullScreen: false, file: file, testName: testName, line: line)
    }

    func testOwnerDefaults() {
        sheet("notifications_owner_defaults", .map(settings: loaded(owner), permission: granted, is24Hour: false))
    }

    func testMember() {
        sheet("notifications_member", .map(settings: loaded(member), permission: granted, is24Hour: false))
    }

    func testEverythingOn() {
        sheet("notifications_everything_on", .map(settings: loaded(NotificationSwitch.reviewDigest.write(s: owner, on: true)), permission: granted, is24Hour: false))
    }

    func testQuietHoursOff() {
        sheet("notifications_quiet_off", .map(settings: loaded(NotificationSwitch.quietHours.write(s: owner, on: false)), permission: granted, is24Hour: false))
    }

    func testTimeList() {
        sheet("notifications_time_list", .map(settings: loaded(owner), permission: granted, is24Hour: false, timeEdge: .start))
    }

    func testPermissionNotAsked() {
        sheet("notifications_permission_not_asked", .map(settings: loaded(owner), permission: permission(.notAsked), is24Hour: false))
    }

    func testPermissionBlocked() {
        sheet("notifications_permission_blocked", .map(settings: loaded(owner), permission: permission(.blocked), is24Hour: false))
    }

    /// Deliver Quietly / provisional (iOS only): "Turn on alerts".
    func testPermissionQuiet() {
        sheet("notifications_permission_quiet", .map(settings: loaded(owner), permission: permission(.quiet), is24Hour: false))
    }

    func testLoading() {
        sheet("notifications_loading", .map(settings: Loadable(value: nil, loading: true, error: nil), permission: granted, is24Hour: false))
    }

    func testLoadError() {
        sheet("notifications_error", .map(settings: Loadable(value: nil, loading: false, error: AppErrorOffline.shared), permission: granted, is24Hour: false))
    }

    /// Accounts' settings card with the Notifications row saying "Off" (this phone can't show them).
    func testAccountsRowOff() async throws {
        let app = AppContainer.fake()
        let m = AccountsModel(app: app)
        let run = Task { await m.run() }
        defer { run.cancel() }
        let end = Date().addingTimeInterval(3)
        while m.state.devices == nil || m.state.familyPeople == nil {
            if Date() > end { XCTFail("timed out"); break }
            try await Task.sleep(for: .milliseconds(20))
        }
        try await Task.sleep(for: .milliseconds(200))
        let trailing = NotificationsUiState.map(settings: loaded(owner), permission: permission(.blocked), is24Hour: false).entryTrailing
        XCTAssertEqual(trailing, "Off")
        snap(
            SettingsCard(state: m.state, actions: .init(), notificationsTrailing: trailing).padding(QsSpacing.gutter).environment(app),
            named: "accounts_notifications_off", fullScreen: false
        )
    }
}
