import SwiftUI
import XCTest
@testable import QualitySpend

@MainActor
final class ShellSnapshotTests: XCTestCase {
    func testCatalog() {
        snap(CatalogContent(), named: "catalog", fullScreen: false)
    }
}
