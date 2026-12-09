import SwiftUI
import XCTest
@testable import QualitySpend

@MainActor
final class ShellSnapshotTests: XCTestCase {
    func testCatalog() {
        snap(CatalogContent(), named: "catalog", fullScreen: false)
    }

    /// A tab's root screen (the shell's tab bar is iOS's own glass bar, which doesn't render in snapshots: the badges
    /// are covered by ShellAndSessionTests and checked on the simulator).
    func testAccountsTabRoot() {
        let app = AppContainer.fake()
        snap(TabRootScreen(tab: .accounts).environment(app), named: "tab_accounts")
    }
}
