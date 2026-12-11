import Foundation

/// Tasks that live as long as their owner: cancelled when it goes away. For a pushed screen's model that keeps watching
/// while another screen is on top (a `.task` stops then), so it's current on the way back.
final class Observers: @unchecked Sendable {
    private let lock = NSLock()
    private var tasks: [String: Task<Void, Never>] = [:]

    /// Starts `work` under `key`, replacing (and cancelling) the one before it.
    func start(_ key: String, _ work: @escaping @MainActor () async -> Void) {
        let task = Task { @MainActor in await work() }
        lock.withLock { tasks.updateValue(task, forKey: key) }?.cancel()
    }

    deinit { tasks.values.forEach { $0.cancel() } }
}
