@preconcurrency import Shared

/// Helpers for reading `:shared` from Swift. Repositories expose Kotlin StateFlows, which SKIE turns into
/// `AsyncSequence`s; models collect them in a `.task` tied to the view, so collection stops when the view goes
/// (Android's lifecycle-aware collect).
extension SkieSwiftStateFlow {
    /// Calls `apply` on the main actor with the current value and every change, until the surrounding task is cancelled.
    @MainActor
    func observe(_ apply: @MainActor (T) -> Void) async {
        for await value in self {
            apply(value)
        }
    }
}

extension AppError {
    /// The device was signed out (here or elsewhere), the token was rejected, or the account is gone: back to Sign in.
    var endsSession: Bool {
        switch onEnum(of: self) {
        case .unauthorized, .deviceSignedOut, .accountDeleted: true
        default: false
        }
    }
}

// Shared names that clash with SwiftUI's (`Transaction`, `Label`) or are ambiguous across modules.
typealias QsTransaction = Shared.Transaction
typealias QsLabel = Shared.Label
typealias QsCategory = Shared.Category
