import SwiftUI
import XCTest
@preconcurrency import Shared
@testable import QualitySpend

/// The real tabs in a window: hand-offs between them, with screens pushed (what the models' own tests can't see).
@MainActor
final class TabNavigationTests: XCTestCase {
    private var app: AppContainer!
    private var window: UIWindow!

    override func setUp() async throws {
        app = AppContainer.fake()
        app.prefs.budgetsView = "bills"
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        window = UIWindow(windowScene: scene)
        window.rootViewController = UIHostingController(rootView: MainTabs().environment(app))
        window.makeKeyAndVisible()
    }

    override func tearDown() async throws {
        window.isHidden = true
        window = nil
    }

    /// How many screens the selected tab's stack shows (1 = its root).
    private func depth() -> Int? {
        func find(_ vc: UIViewController) -> UINavigationController? {
            if let nav = vc as? UINavigationController { return nav }
            if let tabs = vc as? UITabBarController { return tabs.selectedViewController.flatMap(find) }
            return vc.children.lazy.compactMap(find).first
        }
        return window.rootViewController.flatMap(find)?.viewControllers.count
    }

    func testSeeAllBudgetsLandsOnSpendingOverAPushedScreen() async throws {
        try await waitUntil { self.depth() == 1 }
        // Budgets was left on Bills with a category and one of its purchases open.
        app.router.tab = .budgets
        app.router.budgetsPath.append(BudgetsDestination.category(id: FakeQualitySpendData.companion.CAT_DINING, month: ym(2026, 11)))
        try await waitUntil { self.depth() == 2 }
        app.router.budgetsPath.append(TransactionRoute(id: "txn-chipotle", fromReview: false))
        try await waitUntil { self.depth() == 3 }
        app.router.tab = .overview
        try await waitUntil { self.depth() == 1 }

        app.router.openBudgets(.spending, month: ym(2026, 10))
        try await waitUntil { self.depth() == 1 && self.app.router.budgetsRequest == nil }
        XCTAssertEqual(app.prefs.budgetsView, "spending")
    }

    func testPoppingAPurchaseReturnsToItsCategory() async throws {
        app.router.tab = .budgets
        app.router.budgetsPath.append(BudgetsDestination.category(id: FakeQualitySpendData.companion.CAT_DINING, month: ym(2026, 11)))
        app.router.budgetsPath.append(TransactionRoute(id: "txn-chipotle", fromReview: false))
        try await waitUntil { self.depth() == 3 }
        app.router.budgetsPath.removeLast()
        try await waitUntil { self.depth() == 2 }
    }

    func testAMonthOnYearInReviewPopsBackToOverview() async throws {
        let model = OverviewModel(app: app)
        let goals = GoalsModel(app: app, loadOnStart: false)
        window.rootViewController = UIHostingController(rootView: NavigationStack { OverviewScreen(model: model, goals: goals) }.environment(app))
        try await waitUntil { self.depth() == 1 }
        model.openYear()
        try await waitUntil { self.depth() == 2 }
        model.showMonth(ym(2026, 3))
        try await waitUntil { self.depth() == 1 }
        XCTAssertEqual(model.state.monthTitle, "March 2026")
    }

    func testATopCategoryPushesItsMonthOnOverview() async throws {
        let model = OverviewModel(app: app)
        let goals = GoalsModel(app: app, loadOnStart: false)
        window.rootViewController = UIHostingController(rootView: NavigationStack { OverviewScreen(model: model, goals: goals) }.environment(app))
        try await waitUntil { self.depth() == 1 }
        let dining = FakeQualitySpendData.companion.CAT_DINING
        model.openCategory(dining)
        try await waitUntil { self.depth() == 2 }
        XCTAssertEqual(model.destination, .category(id: dining, month: model.state.month!))
        XCTAssertNil(app.router.transactionsRequest)
        XCTAssertEqual(app.router.tab, .overview)
        model.destination = nil
        try await waitUntil { self.depth() == 1 }
    }
}
