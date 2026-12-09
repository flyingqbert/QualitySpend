import SwiftUI
import XCTest
@testable import QualitySpend

@MainActor
final class SignInSnapshotTests: XCTestCase {
    func testSignIn() {
        snap(SignInScreen(state: SignInUiState(showDevOption: true, showApple: true), onAction: { _ in }), named: "signin")
    }

    func testSignInAfterBeingSignedOut() {
        let state = SignInUiState(message: "This device was signed out. Sign in again.", showApple: true)
        snap(SignInScreen(state: state, onAction: { _ in }), named: "signin_signed_out", looks: [.light, .dark])
    }

    func testSignInBusyWithGoogle() {
        snap(SignInScreen(state: SignInUiState(busy: .google, showApple: true), onAction: { _ in }), named: "signin_busy", looks: [.light])
    }

    func testEmailSheet() {
        snap(EmailSheet(state: EmailSheetState(address: "matt@example.com"), onAction: { _ in }), named: "email_enter", fullScreen: false)
        snap(
            EmailSheet(state: EmailSheetState(address: "matt", error: "Email sign-in isn't set up in this build yet."), onAction: { _ in }),
            named: "email_error", fullScreen: false, looks: [.light]
        )
        snap(
            EmailSheet(state: EmailSheetState(address: "matt@example.com", sentTo: "matt@example.com", resendInSeconds: 24), onAction: { _ in }),
            named: "email_sent", fullScreen: false
        )
    }

    func testDevSheet() {
        snap(DevSheet(state: DevSheetState(name: "matt", serverUrl: "http://localhost:8080"), busy: false, onAction: { _ in }), named: "dev", fullScreen: false)
    }
}
