import XCTest
@preconcurrency import Shared
@testable import QualitySpend

@MainActor
final class ShellAndSessionTests: XCTestCase {
    func testReviewBadgeFollowsTheSharedQueue() async throws {
        let app = AppContainer.fake()
        let shell = app.shell
        let run = Task { await shell.run() }
        defer { run.cancel() }
        try await waitUntil { shell.needsReviewCount == 6 }
        // The sample data's re-auth example ("Checking ••0000 · Sample bank").
        try await waitUntil { shell.needsReauthCount == 1 }

        // Categorizing anywhere drops the badge at once (optimistic queue).
        let first = try XCTUnwrap(app.repos.transactions.reviewQueue.value.items.first)
        _ = try await app.repos.transactions.categorize(id: first.id, categoryId: FakeQualitySpendData.companion.CAT_DINING, markReviewed: true)
        try await waitUntil { shell.needsReviewCount == 5 }
    }

    func testSignOutOfThisDeviceReturnsToSignInWithoutAMessage() async {
        let app = AppContainer.fake(signedIn: true)
        XCTAssertEqual(app.auth.state, .signedIn(method: .dev, displayName: "matt"))
        await app.session.signOutThisDevice()
        XCTAssertEqual(app.auth.state, .signedOut(message: nil))
    }

    func testFakeDataMakesTheIPhoneThisDevice() async throws {
        let app = AppContainer.fake()
        _ = try await app.repos.session.refreshMe()
        XCTAssertEqual(app.repos.session.me.value.value?.deviceId, FakeQualitySpendData.companion.DEVICE_IPHONE)
    }

    private func waitUntil(timeout: TimeInterval = 3, _ condition: @MainActor () -> Bool) async throws {
        let end = Date().addingTimeInterval(timeout)
        while !condition() {
            if Date() > end { XCTFail("timed out"); return }
            try await Task.sleep(for: .milliseconds(20))
        }
    }
}
