import SwiftUI
@preconcurrency import Shared

/// Accounts › Developer options (design/onboarding/plan.md §9): launch either walkthrough as a new person sees it
/// (never counted as seen), the debug build's tools, and on production builds the switch that hides it again.
struct DeveloperOptionsRoute: View {
    @Environment(AppContainer.self) private var app
    @Environment(WelcomeModel.self) private var welcome: WelcomeModel?
    @Environment(\.dismiss) private var dismiss
    @State private var billsGuide = false
    @State private var catalog = false

    var body: some View {
        DeveloperOptionsScreen(
            showsDebug: app.devOptions.debugBuild, showsSwitch: app.devOptions.showsSwitch, switchOn: app.devOptions.optedIn,
            actions: DeveloperOptionsActions(
                back: { dismiss() },
                showWelcome: { welcome?.replay() },
                showBillsGuide: { billsGuide = true },
                openCatalog: { catalog = true },
                setShown: { on in
                    app.devOptions.setOptedIn(on)
                    if !on { dismiss() }
                }
            )
        )
        // Bills' guide needs no Bills data (its pictures are examples); closing it saves nothing.
        .sheet(isPresented: $billsGuide) {
            GuidePresentation { report in BillsGuide(onClose: { billsGuide = false }, onNaturalHeight: report) }
        }
        #if DEBUG
        .navigationDestination(isPresented: $catalog) { CatalogScreen() }
        #endif
        .toolbar(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
    }
}

struct DeveloperOptionsActions {
    var back: () -> Void = {}
    var showWelcome: () -> Void = {}
    var showBillsGuide: () -> Void = {}
    var openCatalog: () -> Void = {}
    var setShown: (Bool) -> Void = { _ in }
}

/// Stateless: what it shows depends only on the build and the switch.
struct DeveloperOptionsScreen: View {
    /// Debug builds: the Debug build section (the design system catalog).
    let showsDebug: Bool
    /// Production builds: the Show developer options switch.
    let showsSwitch: Bool
    let switchOn: Bool
    var actions = DeveloperOptionsActions()

    var body: some View {
        let text = DevOptionsText.shared
        VStack(spacing: 0) {
            QsTopBar(title: text.TITLE, onBack: actions.back, backLabel: "Back to accounts") { EmptyView() }
            ScrollView {
                VStack(alignment: .leading, spacing: QsSpacing.s) {
                    SectionHeader(text: text.WALKTHROUGHS)
                    QsListCard {
                        NavigationRow(title: text.SHOW_WELCOME, icon: .info, action: actions.showWelcome)
                        QsDivider()
                        NavigationRow(title: text.SHOW_BILLS_GUIDE, icon: .note, action: actions.showBillsGuide)
                    }
                    HelperText(text: text.WALKTHROUGHS_HELPER)
                    if showsDebug {
                        SectionHeader(text: text.DEBUG_BUILD).padding(.top, QsSpacing.m)
                        QsListCard {
                            NavigationRow(title: "Design system catalog", icon: .settings, action: actions.openCatalog)
                        }
                    }
                    if showsSwitch {
                        QsListCard {
                            QsLabeledSwitch(
                                label: text.SHOW_SWITCH, isOn: Binding(get: { switchOn }, set: actions.setShown),
                                description: "Turn off to hide this screen again."
                            )
                            .padding(.horizontal, QsSpacing.l).padding(.vertical, QsSpacing.s)
                        }
                        .padding(.top, QsSpacing.m)
                    }
                }
                .padding(.horizontal, QsSpacing.gutter)
                .padding(.top, QsSpacing.xs)
                .padding(.bottom, QsSpacing.xl)
            }
        }
        .background(QsColors.ground)
    }
}
