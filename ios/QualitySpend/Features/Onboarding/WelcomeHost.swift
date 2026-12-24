import SwiftUI
@preconcurrency import Shared

extension View {
    /// The shell's Getting started (`WelcomeModel`): its sheet, sized to its tallest page, and what it waits on.
    func welcomeHost(_ model: WelcomeModel?, app: AppContainer) -> some View {
        modifier(WelcomeHost(model: model, app: app))
    }
}

private struct WelcomeHost: ViewModifier {
    let model: WelcomeModel?
    let app: AppContainer
    @Environment(\.scenePhase) private var scenePhase

    /// Join a family and Plaid Link come first; a notification tap or Fix connection skips it for this run.
    private struct Shell: Equatable {
        var joinFamily: Bool
        var plaidBusy: Bool
        var notificationRoute: Bool
        var fixing: Bool
    }

    private var shell: Shell {
        Shell(
            joinFamily: app.router.joinFamily != nil, plaidBusy: app.plaid.preparing != nil || app.plaid.linkOpen,
            notificationRoute: app.router.openedFromNotification, fixing: app.plaid.fixStarted
        )
    }

    func body(content: Content) -> some View {
        if let model {
            content
                .task(id: ObjectIdentifier(model)) { await model.run() }
                .onChange(of: shell, initial: true) { _, s in
                    model.shellChanged(joinFamily: s.joinFamily, plaidBusy: s.plaidBusy, notificationRoute: s.notificationRoute, fixing: s.fixing)
                }
                .onChange(of: scenePhase) { _, phase in if phase == .active { model.resumed() } }
                // A swipe down leaves it (and so counts as seen).
                .sheet(item: Binding(get: { model.showing }, set: { if $0 == nil { model.close() } })) { showing in
                    GuidePresentation { report in
                        WelcomeGuide(
                            pages: showing.pages, permission: model.permission, onClose: model.close, onFinish: model.finish,
                            onPage: model.pageOpened, onNaturalHeight: report
                        )
                    }
                }
        } else {
            content
        }
    }
}
