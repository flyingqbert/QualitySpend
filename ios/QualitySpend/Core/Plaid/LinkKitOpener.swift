import LinkKit
import UIKit
@preconcurrency import Shared

/// Plaid Link through LinkKit, presented over the top view controller. The handler is kept until Link finishes.
@MainActor
final class LinkKitOpener: PlaidLinkOpening {
    private var handler: Handler?

    func open(token: String, completion: @escaping (PlaidLinkOutcome) -> Void) {
        var config = LinkTokenConfiguration(token: token) { [weak self] success in
            self?.handler = nil
            completion(.success(
                publicToken: success.publicToken,
                institutionId: success.metadata.institution.id,
                institutionName: success.metadata.institution.name,
                accounts: Self.accounts(success.metadata.metadataJSON)
            ))
        }
        config.onExit = { [weak self] exit in
            self?.handler = nil
            completion(.exited(exit.error.map { $0.displayMessage ?? $0.errorMessage }))
        }
        switch Plaid.create(config) {
        case .success(let handler):
            guard let top = Self.topViewController() else {
                completion(.exited("Couldn't open Plaid. Try again."))
                return
            }
            self.handler = handler
            handler.open(presentUsing: .viewController(top))
        case .failure(let error):
            completion(.exited(error.localizedDescription))
        }
    }

    /// The accounts picked in Link (last four, type, subtype) from Link's raw metadata: the server uses them to refuse
    /// a login that's already linked.
    private static func accounts(_ json: String?) -> [LinkedAccountDto] {
        guard let data = json?.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = root["accounts"] as? [[String: Any]] else { return [] }
        return list.map { LinkedAccountDto(mask: $0["mask"] as? String, type: $0["type"] as? String, subtype: $0["subtype"] as? String) }
    }

    private static func topViewController() -> UIViewController? {
        let window = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap(\.windows).first { $0.isKeyWindow }
        var top = window?.rootViewController
        while let presented = top?.presentedViewController { top = presented }
        return top
    }
}
