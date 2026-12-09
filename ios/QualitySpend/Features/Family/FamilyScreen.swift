import CoreImage.CIFilterBuiltins
import SwiftUI
import VisionKit
@preconcurrency import Shared

/// Accounts › Family: owns its model while shown.
struct FamilyRoute: View {
    @Environment(AppContainer.self) private var app
    @State private var model: FamilyModel?

    var body: some View {
        Group {
            if let model {
                FamilyScreen(model: model).task { await model.run() }
            } else {
                Color.clear
            }
        }
        .onAppear { if model == nil { model = FamilyModel(app: app) } }
    }
}

struct FamilyActions {
    var retry: () -> Void = {}
    var openInvite: () -> Void = {}
    var withdraw: (String) -> Void = { _ in }
    var requestRemove: (String) -> Void = { _ in }
    var requestLeave: () -> Void = {}
    var join: () -> Void = {}
}

struct FamilyScreen: View {
    @Bindable var model: FamilyModel
    @Environment(AppContainer.self) private var app

    var body: some View {
        let s = model.state
        FamilyContent(state: s, actions: FamilyActions(
            retry: model.retry, openInvite: model.openInvite, withdraw: model.withdraw, requestRemove: model.requestRemove,
            requestLeave: model.requestLeave, join: { app.router.openJoinFamily() }
        ))
        .qsSheet(isPresented: Binding(get: { s.invite != nil }, set: { if !$0 { model.closeInvite() } })) {
            if let form = model.state.invite {
                InviteSheet(form: form, onEmail: model.editInviteEmail, onCreate: model.createInvite, onClose: model.closeInvite)
            }
        }
        .alert(s.confirm?.title ?? "", isPresented: Binding(get: { s.confirm != nil }, set: { if !$0 { model.dismissConfirm() } }), presenting: s.confirm) { c in
            Button("Cancel", role: .cancel) { model.dismissConfirm() }
            // Neither can't-be-undone (they can be invited again): no destructive role.
            Button(c.confirmLabel) { model.confirm() }
        } message: { Text($0.message) }
    }
}

/// m-family: people (You / Owner chips), pending invites, Invite someone, the note, then Join or Leave.
struct FamilyContent: View {
    let state: FamilyUiState
    let actions: FamilyActions

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: QsSpacing.m) {
                if state.loading {
                    SkeletonList(rows: 3)
                } else if let error = state.error {
                    ErrorState(message: error, onRetry: actions.retry)
                } else if let rows = state.rows {
                    if let stale = state.staleError { InlineErrorBanner(message: stale, onRetry: actions.retry) }
                    SectionHeader(text: "People")
                    QsListCard {
                        ForEach(Array(rows.people.enumerated()), id: \.element.id) { i, p in
                            if i > 0 { QsDivider() }
                            PersonRow(person: p) { actions.requestRemove(p.id) }
                        }
                    }
                    if !rows.invites.isEmpty {
                        SectionHeader(text: "Invites").padding(.top, QsSpacing.xs)
                        QsListCard {
                            ForEach(Array(rows.invites.enumerated()), id: \.element.id) { i, invite in
                                if i > 0 { QsDivider() }
                                InviteRow(invite: invite) { actions.withdraw(invite.id) }
                            }
                        }
                    }
                    if rows.canManageFamily {
                        QsPrimaryButton(text: "Invite someone", icon: .plus, size: .medium, action: actions.openInvite)
                    }
                    InfoNote(
                        text: rows.canManageFamily
                            ? "Everyone in the family sees and edits the same purchases, budgets and goals. Only you link banks, change account settings and invite people."
                            : "\(rows.ownerName) links banks, changes account settings and invites people. Everything else you both can do.",
                        icon: .people
                    )
                    if rows.showJoin {
                        QsListCard {
                            NavigationRow(title: "Join a family", subtitle: "Have an invite code from someone else?", icon: .qrCode, action: actions.join)
                        }
                        .padding(.top, QsSpacing.m)
                    }
                    if rows.canLeave {
                        QsListCard {
                            NavigationRow(title: "Leave family", icon: .signOut, showChevron: false) { if !state.leaving { actions.requestLeave() } }
                        }
                        .padding(.top, QsSpacing.m)
                    }
                }
            }
            .padding(.horizontal, QsSpacing.gutter)
            .padding(.bottom, QsSpacing.xl)
        }
        .qsScreenBackground()
        .navigationTitle("Family")
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// A person: name with You / Owner chips, email, "Joined Dec 6", and (owner, others) Remove. Stacks at AX sizes.
private struct PersonRow: View {
    let person: FamilyPersonRow
    let onRemove: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let details = HStack(spacing: QsSpacing.m) {
            QsIconView(.person, size: 20).foregroundStyle(QsColors.muted)
            VStack(alignment: .leading, spacing: 2) {
                ChipFlow(spacing: QsSpacing.s) {
                    Text(person.name).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                    if person.isYou { NeutralChip(text: "You") }
                    if person.isOwner { NeutralChip(text: "Owner") }
                }
                if let email = person.email { Text(email).qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
                if let joined = person.joined { Text("Joined \(joined)").qsStyle(QsType.caption).foregroundStyle(QsColors.muted) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .combine)
        }
        let remove = QsSecondaryButton(text: "Remove", size: .small, accessibilityLabel: "Remove \(person.name) from the family", action: onRemove).fixedSize()
        Group {
            if person.canRemove && typeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: QsSpacing.s) { details; remove.padding(.leading, 32) }
            } else {
                HStack(spacing: QsSpacing.s) {
                    details
                    if person.canRemove { remove }
                }
            }
        }
        .padding(.leading, QsSpacing.l).padding(.trailing, QsSpacing.m).padding(.vertical, 10)
        .frame(minHeight: 56)
    }
}

/// A pending invite: email, "Expires in 6 days", Withdraw. Stacks at AX sizes.
private struct InviteRow: View {
    let invite: FamilyInviteRow
    let onWithdraw: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let details = HStack(spacing: QsSpacing.m) {
            QsIconView(.mail, size: 20).foregroundStyle(QsColors.muted)
            VStack(alignment: .leading, spacing: 2) {
                Text(invite.email).qsStyle(QsType.bodyMedium).foregroundStyle(QsColors.ink)
                Text(invite.expiry).qsStyle(QsType.caption).foregroundStyle(QsColors.muted)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .combine)
        }
        let withdraw = QsSecondaryButton(text: "Withdraw", size: .small, accessibilityLabel: "Withdraw the invite for \(invite.email)", action: onWithdraw).fixedSize()
        Group {
            if typeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: QsSpacing.s) { details; withdraw.padding(.leading, 32) }
            } else {
                HStack(spacing: QsSpacing.s) { details; withdraw }
            }
        }
        .padding(.leading, QsSpacing.l).padding(.trailing, QsSpacing.m).padding(.vertical, 10)
        .frame(minHeight: 56)
    }
}

// MARK: Invite

/// Invite someone: their email, then the code (large), its QR (the join link) and Share. The code shows only here, once.
struct InviteSheet: View {
    let form: InviteForm
    var onEmail: (String) -> Void = { _ in }
    var onCreate: () -> Void = {}
    let onClose: () -> Void

    var body: some View {
        if let created = form.created {
            QsSheetContent(title: "Invite ready", subtitle: "For \(created.email)", onClose: onClose) {
                VStack(spacing: QsSpacing.m) {
                    VStack(spacing: 4) {
                        FieldLabel(text: "Invite code")
                        Text(created.code).qsStyle(QsType.heroAmount).tracking(2).foregroundStyle(QsColors.ink)
                    }
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel("Invite code \(created.code.filter { $0 != "-" }.map(String.init).joined(separator: " "))")
                    QrCodeImage(payload: created.joinUrl)
                        .accessibilityLabel("QR code for the invite link")
                    Text(created.expiry).qsStyle(QsType.captionMedium).foregroundStyle(QsColors.ink)
                    Text("On their phone: Accounts › Family › Join a family, or open the link you share.")
                        .qsStyle(QsType.caption).foregroundStyle(QsColors.muted).multilineTextAlignment(.center)
                }
                .frame(maxWidth: .infinity)
            } footer: {
                ShareLink(
                    item: "Join my family on QualitySpend: \(created.joinUrl)\nOr enter the code \(created.code) in the app (Accounts › Family › Join a family). It works for 7 days.",
                    subject: Text("Share invite")
                ) {
                    HStack(spacing: QsSpacing.s) {
                        QsIconView(.share, size: 20)
                        Text("Share invite").qsStyle(QsType.button)
                    }
                    .foregroundStyle(QsColors.onAccent)
                    .frame(maxWidth: .infinity, minHeight: QsSpacing.touchTarget)
                    .background(QsColors.accent, in: RoundedRectangle(cornerRadius: QsRadius.control))
                }
                .buttonStyle(QsPressStyle())
                QsSecondaryButton(text: "Done", action: onClose)
            }
        } else {
            QsSheetContent(title: "Invite someone", onClose: onClose) {
                Text("They sign in with this email, then enter the code or scan the QR code. It works for 7 days, only for that email.")
                    .qsStyle(QsType.small).foregroundStyle(QsColors.muted)
                QsTextField(
                    label: "Email", text: Binding(get: { form.email }, set: { onEmail($0) }), placeholder: "name@example.com", error: form.error,
                    keyboard: .emailAddress, contentType: .emailAddress, autocapitalization: .never, autocorrect: false, onSubmit: onCreate
                )
            } footer: {
                QsPrimaryButton(text: "Create invite", size: .medium, loading: form.creating, loadingText: "Creating…", action: onCreate)
            }
        }
    }
}

/// The join link as a QR code (CoreImage), drawn crisp in ink on white with a quiet zone, same in light and dark.
struct QrCodeImage: View {
    let payload: String
    var size: CGFloat = 188

    var body: some View {
        Group {
            if let image = Self.image(payload) {
                Image(uiImage: image).interpolation(.none).resizable().scaledToFit()
            } else {
                Color.clear
            }
        }
        .frame(width: size, height: size)
        .padding(QsSpacing.m)
        .background(Color.white, in: RoundedRectangle(cornerRadius: QsRadius.control))
        .overlay { RoundedRectangle(cornerRadius: QsRadius.control).strokeBorder(QsColors.hairline) }
        .accessibilityAddTraits(.isImage)
    }

    static func image(_ payload: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(payload.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage, let cg = CIContext().createCGImage(output, from: output.extent) else { return nil }
        return UIImage(cgImage: cg)
    }
}

// MARK: Join

/// Join a family (the shell's sheet): type the code (formatted as you type) or scan the QR, then confirm that this
/// account's data is replaced.
struct JoinFamilySheet: View {
    @Bindable var model: JoinFamilyModel
    let onClose: () -> Void
    @State private var scanning = false

    var body: some View {
        let s = model.state
        Group {
            if s.step == .confirm {
                QsSheetContent(title: "Join this family?", subtitle: "Code \(s.code)", onClose: onClose) {
                    Text("You'll see and edit the family's purchases, budgets and goals. This account's own categories, budgets, rules and labels are replaced, and they don't come back if you leave.")
                        .qsStyle(QsType.small).foregroundStyle(QsColors.ink)
                } footer: {
                    if let error = s.error { FieldError(text: error).frame(maxWidth: .infinity, alignment: .leading).padding(.bottom, 6) }
                    QsPrimaryButton(text: "Join family", size: .medium, loading: s.joining, loadingText: "Joining…", action: model.join)
                    QsTextButton(text: "Change code", muted: true, action: model.back).disabled(s.joining)
                }
            } else {
                QsSheetContent(title: "Join a family", onClose: onClose) {
                    Text("Enter the code from your invite, or scan its QR code.").qsStyle(QsType.small).foregroundStyle(QsColors.muted)
                    QsTextField(
                        label: "Invite code", text: Binding(get: { s.code }, set: { model.editCode($0) }), placeholder: "ABCD-EFGH", error: s.error,
                        keyboard: .asciiCapable, autocapitalization: .characters, autocorrect: false, onSubmit: model.next,
                        format: { InviteCodes.shared.typed(raw: $0) }
                    )
                } footer: {
                    QsPrimaryButton(text: "Continue", size: .medium, action: model.next).disabled(!s.codeComplete)
                    QsSecondaryButton(text: "Scan QR code", icon: .qrCode) {
                        if QrScannerView.isAvailable { scanning = true } else { model.scanned(.unavailable) }
                    }
                }
            }
        }
        .fullScreenCover(isPresented: $scanning) {
            QrScannerView { outcome in
                scanning = false
                model.scanned(outcome)
            }
            .ignoresSafeArea()
        }
    }
}

/// VisionKit's live QR scanner; the first QR code found ends the scan. Not on the simulator (no camera).
struct QrScannerView: UIViewControllerRepresentable {
    let onResult: (QrScanOutcome) -> Void

    @MainActor static var isAvailable: Bool { DataScannerViewController.isSupported && DataScannerViewController.isAvailable }

    func makeUIViewController(context: Context) -> UINavigationController {
        let scanner = DataScannerViewController(
            recognizedDataTypes: [.barcode(symbologies: [.qr])], qualityLevel: .balanced, isHighlightingEnabled: true
        )
        scanner.delegate = context.coordinator
        scanner.navigationItem.leftBarButtonItem = UIBarButtonItem(
            systemItem: .cancel, primaryAction: UIAction { _ in context.coordinator.finish(.cancelled) }
        )
        try? scanner.startScanning()
        return UINavigationController(rootViewController: scanner)
    }

    func updateUIViewController(_ controller: UINavigationController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(onResult: onResult) }

    @MainActor
    final class Coordinator: NSObject, DataScannerViewControllerDelegate {
        private let onResult: (QrScanOutcome) -> Void
        private var done = false

        init(onResult: @escaping (QrScanOutcome) -> Void) { self.onResult = onResult }

        func finish(_ outcome: QrScanOutcome) {
            guard !done else { return }
            done = true
            onResult(outcome)
        }

        func dataScanner(_ scanner: DataScannerViewController, didAdd items: [RecognizedItem], allItems: [RecognizedItem]) {
            for case .barcode(let code) in items {
                if let text = code.payloadStringValue {
                    scanner.stopScanning()
                    finish(.scanned(text))
                    return
                }
            }
        }

        func dataScanner(_ scanner: DataScannerViewController, becameUnavailableWithError error: DataScannerViewController.ScanningUnavailable) {
            finish(.unavailable)
        }
    }
}

/// Hosts Join a family over the signed-in shell.
struct JoinFamilyRoute: View {
    let request: JoinFamilyRequest
    @Environment(AppContainer.self) private var app
    @State private var model: JoinFamilyModel?

    var body: some View {
        Group {
            if let model {
                JoinFamilySheet(model: model) { if !model.state.joining { app.router.closeJoinFamily() } }
            } else {
                Color.clear.frame(height: 200)
            }
        }
        .onAppear { if model == nil { model = JoinFamilyModel(app: app, code: request.code) } }
    }
}
