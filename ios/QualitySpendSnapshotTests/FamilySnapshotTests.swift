import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I5: Family (owner and member views), the invite sheet (email, then code + QR) and Join a family (enter, confirm).
@MainActor
final class FamilySnapshotTests: XCTestCase {
    private var run: Task<Void, Never>?

    override func tearDown() async throws { run?.cancel() }

    private func app(_ family: (FakeQualitySpendData) -> Family) -> AppContainer {
        let data = FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios)
        let backend = FakeBackend(data: data)
        backend.setFamily(f: family(data))
        return AppContainer.fake(backend: backend)
    }

    private func state(_ app: AppContainer) async throws -> FamilyUiState {
        let m = FamilyModel(app: app)
        run = Task { await m.run() }
        let end = Date().addingTimeInterval(3)
        while m.state.rows == nil {
            if Date() > end { XCTFail("timed out"); break }
            try await Task.sleep(for: .milliseconds(20))
        }
        return m.state
    }

    func testFamilyOwner() async throws {
        let app = app { $0.family }
        snap(FamilyContent(state: try await state(app), actions: .init()).environment(app), named: "family")
    }

    func testFamilyMember() async throws {
        let app = app { $0.memberFamily }
        snap(FamilyContent(state: try await state(app), actions: .init()).environment(app), named: "family_member")
    }

    func testInviteSheetEmail() {
        let app = app { $0.family }
        snap(InviteSheet(form: InviteForm(email: "", error: "Enter their email address."), onClose: {}).environment(app), named: "family_invite", fullScreen: false)
    }

    func testInviteSheetReady() {
        let app = app { $0.family }
        let created = CreatedInviteModel(
            email: "kelly@example.com", code: "K7MP-2QXR", joinUrl: InviteCodes.shared.JOIN_URL + "K7MP2QXR", expiry: "Expires in 7 days"
        )
        snap(InviteSheet(form: InviteForm(email: "kelly@example.com", created: created), onClose: {}).environment(app), named: "family_invite_ready", fullScreen: false)
    }

    func testJoinSheetEnter() {
        let app = app { $0.soloFamily }
        let j = JoinFamilyModel(app: app, code: "K7MP")
        snap(JoinFamilySheet(model: j, onClose: {}).environment(app), named: "family_join", fullScreen: false)
    }

    func testJoinSheetConfirm() {
        let app = app { $0.soloFamily }
        let j = JoinFamilyModel(app: app, code: "K7MP2QXR")
        snap(JoinFamilySheet(model: j, onClose: {}).environment(app), named: "family_join_confirm", fullScreen: false)
    }
}
