import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// I5: Family (invite, withdraw, remove, leave) and Join a family (code, scan, link) against FakeBackend.
@MainActor
final class FamilyTests: XCTestCase {
    private var app: AppContainer!
    private var backend: FakeBackend!
    private var runs: [Task<Void, Never>] = []

    private func make(family: (FakeQualitySpendData) -> Family = { $0.family }) {
        let data = FakeQualitySpendData(includeReauthExample: true, includeBcuChecking: false, include529Example: false, includeRetirementExample: false, thisDevice: .ios)
        backend = FakeBackend(data: data)
        backend.setFamily(f: family(data))
        app = AppContainer.fake(backend: backend)
    }

    private func model() async throws -> FamilyModel {
        let m = FamilyModel(app: app)
        runs.append(Task { await m.run() })
        try await waitUntil { m.state.rows != nil }
        return m
    }

    override func tearDown() async throws {
        runs.forEach { $0.cancel() }
        runs = []
    }

    func testOwnerSeesPeopleInvitesAndCanInvite() async throws {
        make()
        let m = try await model()
        let rows = try XCTUnwrap(m.state.rows)
        XCTAssertTrue(rows.canManageFamily)
        XCTAssertEqual(rows.invites.count, 1)
        XCTAssertTrue(rows.people.contains { $0.canRemove })
    }

    func testInviteNeedsAnEmailThenShowsTheCode() async throws {
        make()
        let m = try await model()
        m.openInvite()
        m.createInvite()
        XCTAssertEqual(m.state.invite?.error, "Enter their email address.")
        m.editInviteEmail("pat@example.com")
        XCTAssertNil(m.state.invite?.error)
        m.createInvite()
        try await waitUntil { m.state.invite?.created != nil }
        let created = try XCTUnwrap(m.state.invite?.created)
        XCTAssertNotNil(InviteCodes.shared.normalize(raw: created.code))
        XCTAssertTrue(created.joinUrl.hasPrefix(InviteCodes.shared.JOIN_URL))
        XCTAssertTrue(m.state.rows?.invites.contains { $0.email == "pat@example.com" } ?? false)
        m.closeInvite()
        XCTAssertNil(m.state.invite)
    }

    func testWithdrawRemovesTheInvite() async throws {
        make()
        let m = try await model()
        let id = try XCTUnwrap(m.state.rows?.invites.first?.id)
        m.withdraw(id)
        try await waitUntil { m.state.rows?.invites.isEmpty == true }
    }

    func testRemoveAsksFirstThenRemoves() async throws {
        make()
        let m = try await model()
        let person = try XCTUnwrap(m.state.rows?.people.first { $0.canRemove })
        m.requestRemove(person.id)
        guard case .remove(_, let name)? = m.state.confirm else { return XCTFail("expected a remove confirm") }
        XCTAssertEqual(name, person.name)
        m.confirm()
        XCTAssertNil(m.state.confirm)
        try await waitUntil { m.state.rows?.people.contains { $0.id == person.id } == false }
    }

    func testMemberLeavesAndTheAppGoesToOverview() async throws {
        make { $0.memberFamily }
        app.router.tab = .accounts
        let m = try await model()
        let rows = try XCTUnwrap(m.state.rows)
        XCTAssertTrue(rows.canLeave)
        XCTAssertFalse(rows.canManageFamily)
        m.requestLeave()
        guard case .leave? = m.state.confirm else { return XCTFail("expected a leave confirm") }
        m.confirm()
        try await waitUntil { app.router.familyChanges == 1 }
        XCTAssertEqual(app.router.tab, .overview)
        XCTAssertFalse(m.state.leaving)
    }

    // MARK: Join

    func testTypedCodeIsFormattedAndContinueNeedsAWholeCode() {
        make()
        let j = JoinFamilyModel(app: app, code: nil)
        j.editCode("kbsf3")
        XCTAssertEqual(j.state.code, "KBSF-3")
        j.next()
        XCTAssertEqual(j.state.step, .enter)
        XCTAssertEqual(j.state.error, JoinFamilyModel.invalid)
        j.editCode("kbsf3hfk")
        XCTAssertNil(j.state.error)
        j.next()
        XCTAssertEqual(j.state.step, .confirm)
        j.back()
        XCTAssertEqual(j.state.step, .enter)
    }

    func testLinkOpensTheSheetOnTheConfirmStep() throws {
        make()
        XCTAssertFalse(app.router.handleInviteLink(URL(string: "https://qualityspend.web.app/budgets")!))
        XCTAssertTrue(app.router.handleInviteLink(URL(string: "https://qualityspend.web.app/join?code=KBSF3HFK")!))
        let request = try XCTUnwrap(app.router.joinFamily)
        let j = JoinFamilyModel(app: app, code: request.code)
        XCTAssertEqual(j.state.step, .confirm)
        XCTAssertEqual(j.state.code, "KBSF-3HFK")
    }

    func testScanReadsAnInviteOrSaysWhyNot() {
        make()
        let j = JoinFamilyModel(app: app, code: nil)
        j.scanned(.scanned("https://example.com/menu"))
        XCTAssertEqual(j.state.error, "That QR code isn't a QualitySpend invite.")
        j.scanned(.unavailable)
        XCTAssertEqual(j.state.step, .enter)
        j.scanned(.scanned(InviteCodes.shared.JOIN_URL + "KBSF3HFK"))
        XCTAssertEqual(j.state.step, .confirm)
        XCTAssertNil(j.state.error)
    }

    func testJoinWithABankLinkedSaysUnlinkFirst() async throws {
        make { $0.soloFamily }
        let j = JoinFamilyModel(app: app, code: "KBSF3HFK")
        j.join()
        try await waitUntil { !j.state.joining }
        XCTAssertEqual(j.state.step, .confirm)
        XCTAssertTrue(j.state.error?.hasPrefix("Unlink your banks first") ?? false)
    }

    func testJoinWithoutBanksJoinsAndClosesTheSheet() async throws {
        make { $0.soloFamily }
        let loaded = app.repos.connections.connections.value
        let ids: [String] = ((loaded.value as? [Connection]) ?? []).map(\.id)
        XCTAssertFalse(ids.isEmpty)
        for id in ids { _ = try await app.repos.connections.remove(itemId: id) }
        app.router.openJoinFamily(code: "KBSF3HFK")
        let j = JoinFamilyModel(app: app, code: "KBSF3HFK")
        j.join()
        try await waitUntil { app.router.familyChanges == 1 }
        XCTAssertNil(app.router.joinFamily)
        XCTAssertEqual(app.router.tab, .overview)
    }
}
