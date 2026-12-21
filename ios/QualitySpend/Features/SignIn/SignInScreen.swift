import SwiftUI
@preconcurrency import Shared

/// Stateful entry: owns the model and presents the sheets.
struct SignInRoute: View {
    let signedOutMessage: String?
    @Environment(AppContainer.self) private var app
    @State private var model: SignInModel?

    var body: some View {
        Group {
            if let model {
                SignInScreen(state: model.state, onAction: model.onAction)
                    .qsSheet(item: Binding(get: { model.state.email }, set: { if $0 == nil { model.onAction(.dismissEmail) } })) { email in
                        EmailSheet(state: model.state.email ?? email, onAction: model.onAction)
                    }
                    .qsSheet(item: Binding(get: { model.state.dev }, set: { if $0 == nil { model.onAction(.dismissDev) } })) { dev in
                        DevSheet(state: model.state.dev ?? dev, busy: model.state.busy == .dev, onAction: model.onAction)
                    }
            } else {
                QsColors.ground.ignoresSafeArea()
            }
        }
        .onAppear {
            if model == nil { model = SignInModel(app: app, signedOutMessage: signedOutMessage) }
        }
    }
}

/// m-signin. Stateless: previews and snapshots render this directly. Brand block at the top, sign-in buttons at
/// the bottom; scrolls when the text is large.
struct SignInScreen: View {
    let state: SignInUiState
    let onAction: (SignInAction) -> Void
    @Environment(\.openURL) private var openURL

    private func open(_ link: String?) {
        if let link, let url = URL(string: link) { openURL(url) }
    }

    var body: some View {
        GeometryReader { geo in
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    VStack(alignment: .leading, spacing: QsSpacing.xl) {
                        LogoTile()
                        VStack(alignment: .leading, spacing: QsSpacing.m) {
                            Text("QualitySpend").qsStyle(QsType.brand).foregroundStyle(QsColors.ink).accessibilityAddTraits(.isHeader)
                            Text(Strings.tagline).qsStyle(QsType.lead).foregroundStyle(QsColors.muted)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    .padding(.top, 56)
                    .padding(.bottom, 40)
                    Spacer(minLength: 0)
                    buttons
                }
                .padding(.horizontal, QsSpacing.xl)
                .padding(.vertical, 40)
                .frame(minHeight: geo.size.height, alignment: .top)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
        .qsScreenBackground()
    }

    private var buttons: some View {
        let idle = state.busy == nil
        return VStack(spacing: 0) {
            if let message = state.message {
                // Information, not an error: a plain note, announced.
                HStack(alignment: .top, spacing: QsSpacing.s) {
                    QsIconView(.signOut, size: 18).padding(.top, 1)
                    Text(message).qsStyle(QsType.small).frame(maxWidth: .infinity, alignment: .leading)
                }
                .foregroundStyle(QsColors.ink)
                .accessibilityElement(children: .combine)
                .padding(.bottom, QsSpacing.l)
            }
            VStack(spacing: QsSpacing.m) {
                // Apple's and Google's official marks, from their sign-in kits (Assets › Logos; never redrawn).
                if state.showApple {
                    QsInkButton(text: Strings.apple, logo: Image("Logos/AppleLogo"), loading: state.busy == .apple) { onAction(.apple) }
                        .disabled(!idle && state.busy != .apple)
                }
                QsSecondaryButton(text: Strings.google, logo: Image("Logos/GoogleLogo"), size: .large, loading: state.busy == .google) { onAction(.google) }
                    .disabled(!idle && state.busy != .google)
                QsSecondaryButton(text: Strings.email, icon: .mail, size: .large) { onAction(.openEmail) }
                    .disabled(!idle)
            }
            HStack(spacing: QsSpacing.s) {
                QsIconView(.devices, size: 18).foregroundStyle(QsColors.muted)
                Text(Strings.sameAccount).qsStyle(QsType.label).foregroundStyle(QsColors.ink).multilineTextAlignment(.center)
            }
            .frame(maxWidth: .infinity)
            .padding(.top, QsSpacing.l)
            if Legal.shared.showAgreement {
                Text(Strings.terms).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
                    .padding(.top, QsSpacing.l)
                // Two links of their own (not spans in the sentence): each gets a 44pt target and a VoiceOver stop.
                HStack(spacing: 0) {
                    QsTextButton(text: Strings.termsLink) { open(Legal.shared.termsUrl) }.fixedSize()
                    QsTextButton(text: Strings.privacyLink) { open(Legal.shared.privacyUrl) }.fixedSize()
                }
                .frame(maxWidth: .infinity)
            }
            if state.showDevOption {
                QsTextButton(text: Strings.dev) { onAction(.openDev) }
                    .fixedSize()
                    .disabled(!idle)
                    .padding(.top, QsSpacing.s)
            }
        }
    }
}

/// Continue with email: address → "Check your email" with resend.
struct EmailSheet: View {
    let state: EmailSheetState
    let onAction: (SignInAction) -> Void

    var body: some View {
        QsSheetContent(title: state.sentTo == nil ? Strings.email : Strings.checkEmail, onClose: { onAction(.dismissEmail) }) {
            if let sentTo = state.sentTo {
                VStack(alignment: .leading, spacing: QsSpacing.s) {
                    Text(Strings.sent(sentTo)).qsStyle(QsType.body).foregroundStyle(QsColors.ink)
                    InfoNote(text: Strings.linkNote, icon: .clock)
                    if let error = state.error { InfoNote(text: error, icon: .warning) }
                }
                QsPrimaryButton(text: Strings.openEmailApp, icon: .mail) { onAction(.openEmailApp) }
                VStack(spacing: 0) {
                    let wait = state.resendInSeconds
                    QsTextButton(
                        text: wait > 0 ? Strings.resendIn(wait) : state.sending ? Strings.sending : Strings.resend,
                        mutedWhenDisabled: true
                    ) { onAction(.resendEmailLink) }
                    .disabled(wait > 0 || state.sending)
                    QsTextButton(text: Strings.differentEmail, muted: true) { onAction(.openEmail) }
                }
                .frame(maxWidth: .infinity)
            } else {
                Text(Strings.emailIntro).qsStyle(QsType.small).foregroundStyle(QsColors.muted)
                QsTextField(
                    label: Strings.emailLabel,
                    text: Binding(get: { state.address }, set: { onAction(.emailChanged($0)) }),
                    placeholder: "you@example.com", error: state.error, keyboard: .emailAddress, contentType: .emailAddress,
                    autocapitalization: .never, autocorrect: false, submitLabel: .send, onSubmit: { onAction(.sendEmailLink) }
                )
                QsPrimaryButton(text: Strings.sendLink, loading: state.sending, loadingText: Strings.sending) { onAction(.sendEmailLink) }
                    .disabled(!(state.canSend || state.sending))
            }
        }
    }
}

/// Debug: Continue as dev user (`Bearer dev-<name>`), with the server address.
struct DevSheet: View {
    let state: DevSheetState
    let busy: Bool
    let onAction: (SignInAction) -> Void

    var body: some View {
        QsSheetContent(title: Strings.dev, subtitle: Strings.devSubtitle, onClose: { onAction(.dismissDev) }) {
            QsTextField(
                label: Strings.devUser, text: Binding(get: { state.name }, set: { onAction(.devNameChanged($0)) }),
                placeholder: "matt", autocapitalization: .never, autocorrect: false, submitLabel: .next
            )
            QsTextField(
                label: Strings.devServer, text: Binding(get: { state.serverUrl }, set: { onAction(.devUrlChanged($0)) }),
                placeholder: "http://localhost:8080", keyboard: .URL, autocapitalization: .never, autocorrect: false
            )
            InfoNote(text: Strings.devNote(state.name.isEmpty ? "matt" : state.name), icon: .devices)
            QsPrimaryButton(text: Strings.continueLabel, loading: busy) { onAction(.continueAsDev) }
        }
    }
}

/// Sign-in copy: the same words as Android's strings_signin.xml.
private enum Strings {
    static let tagline = String(localized: "signin.tagline", defaultValue: "Your household budget, synced from your bank and sorted in seconds.")
    static let apple = String(localized: "signin.apple", defaultValue: "Continue with Apple")
    static let google = String(localized: "signin.google", defaultValue: "Continue with Google")
    static let email = String(localized: "signin.email", defaultValue: "Continue with email")
    static let sameAccount = String(localized: "signin.same_account", defaultValue: "Same account on phone and web")
    static let terms = String(localized: "signin.terms", defaultValue: "By continuing you agree to the Terms of Use and Privacy Policy.")
    static let termsLink = String(localized: "signin.termsLink", defaultValue: "Terms of Use")
    static let privacyLink = String(localized: "signin.privacyLink", defaultValue: "Privacy Policy")
    static let dev = String(localized: "signin.dev", defaultValue: "Continue as dev user")
    static let checkEmail = String(localized: "signin.check_email", defaultValue: "Check your email")
    static let emailIntro = String(localized: "signin.email_intro", defaultValue: "We'll email you a sign-in link. No password needed.")
    static let emailLabel = String(localized: "signin.email_label", defaultValue: "Email address")
    static let sendLink = String(localized: "signin.send_link", defaultValue: "Send sign-in link")
    static let sending = String(localized: "signin.sending", defaultValue: "Sending…")
    static let linkNote = String(localized: "signin.link_note", defaultValue: "The link can be used once. Not there? Check spam, or resend it.")
    static let openEmailApp = String(localized: "signin.open_email_app", defaultValue: "Open email app")
    static let resend = String(localized: "signin.resend", defaultValue: "Resend link")
    static let differentEmail = String(localized: "signin.different_email", defaultValue: "Use a different email")
    static let devSubtitle = String(localized: "signin.dev_subtitle", defaultValue: "Debug builds only. The backend must run with DEV_AUTH_ENABLED=true.")
    static let devUser = String(localized: "signin.dev_user", defaultValue: "User name")
    static let devServer = String(localized: "signin.dev_server", defaultValue: "Server")
    static let continueLabel = String(localized: "signin.continue", defaultValue: "Continue")

    static func sent(_ address: String) -> String {
        String(localized: "signin.sent", defaultValue: "We sent a link to \(address). Open it on this phone to finish signing in.")
    }

    static func resendIn(_ seconds: Int) -> String {
        String(localized: "signin.resend_in", defaultValue: "Resend in 0:\(String(format: "%02d", seconds))")
    }

    static func devNote(_ name: String) -> String {
        String(localized: "signin.dev_note", defaultValue: "Signs in as Bearer dev-\(name). A new server address applies right away when you continue.")
    }
}
