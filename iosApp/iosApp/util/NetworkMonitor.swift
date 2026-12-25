import Foundation
import Network
import Shared

/// The shared code's connection check (Android: NetworkUtil). NWPathMonitor reports
/// changes on its own queue; the latest answer is kept for isOnline().
final class IosNetworkMonitor: NSObject, NetworkMonitor, @unchecked Sendable {
    /// One for the app: the shared code and the start screen read the same answer.
    static let shared = IosNetworkMonitor()

    private let monitor = NWPathMonitor()
    private let lock = NSLock()
    private var online = true

    private override init() {
        super.init()
        // The first answer arrives a moment after start(); without waiting for it a
        // check at launch always said online (and the app opened on Explore offline).
        let first = DispatchSemaphore(value: 0)
        var signalled = false
        monitor.pathUpdateHandler = { [weak self] path in
            guard let self else { return }
            self.lock.lock()
            self.online = path.status == .satisfied
            let signal = !signalled
            signalled = true
            self.lock.unlock()
            if signal { first.signal() }
        }
        monitor.start(queue: DispatchQueue(label: "com.via.himalaya.network"))
        _ = first.wait(timeout: .now() + 0.5)
    }

    func isOnline() -> Bool {
        lock.lock(); defer { lock.unlock() }
        return online
    }
}
