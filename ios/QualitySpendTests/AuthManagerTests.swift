import XCTest
@testable import QualitySpend

@MainActor
final class AuthManagerTests: XCTestCase {
    private func prefs() -> AppPreferences {
        AppPreferences(defaults: UserDefaults(suiteName: "qs-test-\(UUID().uuidString)")!)
    }

    func testDevNameIsCleanedLikeAndroid() {
        XCTAssertEqual(AuthManager.devName("  Matt "), "matt")
        XCTAssertEqual(AuthManager.devName("Kelly H."), "kelly-h-")
        XCTAssertEqual(AuthManager.devName("a_b-c9"), "a_b-c9")
        XCTAssertEqual(AuthManager.devName("   "), "matt")
    }

    func testStartsSignedOutWithoutCredentials() {
        let auth = AuthManager(prefs: prefs(), firebase: nil, devAuthEnabled: true)
        XCTAssertEqual(auth.state, .signedOut(message: nil))
        XCTAssertFalse(auth.firebaseConfigured)
    }

    func testDevSignInGivesTheDevTokenAndSurvivesRelaunch() async throws {
        let p = prefs()
        let auth = AuthManager(prefs: p, firebase: nil, devAuthEnabled: true)
        auth.signInAsDev("Matt")
        XCTAssertEqual(auth.state, .signedIn(method: .dev, displayName: "matt"))
        let token = try await auth.tokens.token(forceRefresh: false)
        XCTAssertEqual(token, "dev-matt")

        let relaunched = AuthManager(prefs: p, firebase: nil, devAuthEnabled: true)
        XCTAssertEqual(relaunched.state, .signedIn(method: .dev, displayName: "matt"))
    }

    func testDevUserIsIgnoredWhenDevAuthIsOff() {
        let p = prefs()
        p.devUser = "matt"
        let auth = AuthManager(prefs: p, firebase: nil, devAuthEnabled: false)
        XCTAssertEqual(auth.state, .signedOut(message: nil))
    }

    func testSignOutLocallyDropsTheTokenAndKeepsTheReason() async throws {
        let auth = AuthManager(prefs: prefs(), firebase: nil, devAuthEnabled: true)
        auth.signInAsDev("matt")
        auth.signOutLocally(message: "This device was signed out. Sign in again.")
        XCTAssertEqual(auth.state, .signedOut(message: "This device was signed out. Sign in again."))
        let token = try await auth.tokens.token(forceRefresh: false)
        XCTAssertNil(token)
    }

    func testFirebaseMethodsSayTheyAreNotSetUpWithoutThePlist() async {
        let auth = AuthManager(prefs: prefs(), firebase: nil, devAuthEnabled: true)
        do {
            try await auth.signInWithApple()
            XCTFail("expected notConfigured")
        } catch {
            XCTAssertEqual((error as? SignInFailure)?.message, "Apple sign-in isn't set up in this build yet.")
        }
    }
}
