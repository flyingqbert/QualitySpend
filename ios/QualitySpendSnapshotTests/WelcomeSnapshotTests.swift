import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// W3 (design/onboarding/plan.md §8): Getting started's pages (owner, member, with the invite helper), the alerts page
/// per permission state, Accounts' new rows and Developer options.
@MainActor
final class WelcomeSnapshotTests: XCTestCase {
    private func pages(owner: Bool = true, canJoin: Bool = false) -> [WelcomePage] {
        WelcomeGuideKt.welcomePages(canManageBanks: owner, canJoinFamily: canJoin, ownerName: owner ? nil : "Matt", platform: .phone)
    }

    private func guide(_ pages: [WelcomePage], page: Int, permission: PermissionStatus? = .notAsked) -> WelcomeGuide {
        WelcomeGuide(pages: pages, permission: permission, onClose: {}, onFinish: { _ in }, initialPage: page)
    }

    func testOwnerPages() {
        let p = pages()
        for i in 0..<5 { snap(guide(p, page: i), named: "welcome_\(i + 1)", fullScreen: false) }
    }

    func testMemberFirstPage() {
        snap(guide(pages(owner: false), page: 0), named: "welcome_1_member", fullScreen: false)
        snap(guide(pages(owner: false), page: 4), named: "welcome_5_member", fullScreen: false, looks: [.light])
    }

    func testOwnerWhoCanJoinAFamily() {
        snap(guide(pages(canJoin: true), page: 0), named: "welcome_1_invite", fullScreen: false)
    }

    func testAlertsPageByPermission() {
        let p = pages()
        snap(guide(p, page: 4, permission: .blocked), named: "welcome_5_blocked", fullScreen: false)
        snap(guide(p, page: 4, permission: .granted), named: "welcome_5_granted", fullScreen: false)
        snap(guide(p, page: 4, permission: .quiet), named: "welcome_5_quiet", fullScreen: false, looks: [.light])
        // Already on: plain Skip that closes, in place of Skip to alerts.
        snap(guide(p, page: 0, permission: .granted), named: "welcome_1_granted", fullScreen: false, looks: [.light])
    }

    // MARK: Accounts and Developer options

    private func accountsModel(_ app: AppContainer) async throws -> AccountsModel {
        let m = AccountsModel(app: app)
        let run = Task { await m.run() }
        defer { run.cancel() }
        let end = Date().addingTimeInterval(3)
        while m.state.devices == nil || m.state.familyPeople == nil {
            if Date() > end { XCTFail("timed out"); break }
            try await Task.sleep(for: .milliseconds(20))
        }
        try await Task.sleep(for: .milliseconds(200))
        return m
    }

    /// Getting started after Family, and (turned on) Developer options under Sign out.
    func testAccountsSettingsRows() async throws {
        let app = AppContainer.fake()
        let m = try await accountsModel(app)
        snap(
            SettingsCard(state: m.state, actions: .init(), devOptionsRow: true).padding(QsSpacing.gutter).environment(app),
            named: "accounts_settings_welcome", fullScreen: false
        )
    }

    func testDeveloperOptionsDebug() {
        snap(DeveloperOptionsScreen(showsDebug: true, showsSwitch: false, switchOn: false), named: "developer_options_debug")
    }

    func testDeveloperOptionsProduction() {
        snap(DeveloperOptionsScreen(showsDebug: false, showsSwitch: true, switchOn: true), named: "developer_options_production")
    }
}
