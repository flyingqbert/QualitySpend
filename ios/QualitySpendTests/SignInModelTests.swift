import XCTest
@testable import QualitySpend

@MainActor
final class SignInModelTests: XCTestCase {
    func testEmailNeedsAnAddressShape() {
        var email = EmailSheetState()
        XCTAssertFalse(email.canSend)
        email.address = "matt@example"
        XCTAssertFalse(email.canSend)
        email.address = " matt@example.com "
        XCTAssertTrue(email.canSend)
        email.sending = true
        XCTAssertFalse(email.canSend)
    }

    func testContinueAsDevSignsInAndClosesTheSheet() async throws {
        let app = AppContainer.fake(signedIn: false)
        let model = SignInModel(app: app, signedOutMessage: "This device was signed out. Sign in again.")
        XCTAssertEqual(model.state.message, "This device was signed out. Sign in again.")
        model.onAction(.openDev)
        XCTAssertNil(model.state.message)
        XCTAssertEqual(model.state.dev?.serverUrl, "http://localhost:8080")
        model.onAction(.devNameChanged("Kelly"))
        model.onAction(.continueAsDev)
        for _ in 0..<50 where model.state.dev != nil { try await Task.sleep(for: .milliseconds(10)) }
        XCTAssertNil(model.state.dev)
        XCTAssertEqual(app.auth.state, .signedIn(method: .dev, displayName: "kelly"))
    }

    func testEmailWithoutFirebaseShowsNotSetUpOnTheField() async throws {
        let app = AppContainer.fake(signedIn: false)
        let model = SignInModel(app: app, signedOutMessage: nil)
        model.onAction(.openEmail)
        model.onAction(.emailChanged("matt@example.com"))
        model.onAction(.sendEmailLink)
        for _ in 0..<50 where model.state.email?.error == nil { try await Task.sleep(for: .milliseconds(10)) }
        XCTAssertEqual(model.state.email?.error, "Email sign-in isn't set up in this build yet.")
        XCTAssertNil(model.state.email?.sentTo)
    }
}
