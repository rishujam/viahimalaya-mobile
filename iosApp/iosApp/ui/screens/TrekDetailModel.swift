import SwiftUI
import Shared

/// The shared TrekDetailViewModel for one trek screen. Its ScreenScope is cleared
/// when the screen goes, which stops the ViewModel's work, as Android's back stack does.
@MainActor
final class TrekDetailModel: ObservableObject {
    @Published private(set) var state: TrekDetailScreenUIState
    let viewModel: TrekDetailViewModel
    private let scope = ScreenScope()

    init(trekId: String, source: String) {
        viewModel = IosApp.shared.trekDetailViewModel(scope: scope)
        state = viewModel.state.value
        _ = viewModel.setInitialData(trekId: trekId, source: source)
        // Asks for location permission the first time (iOS's own prompt).
        _ = viewModel.getInitialLocation()
        Task { [weak self] in
            guard let flow = self?.viewModel.state else { return }
            for await next in flow { self?.state = next }
        }
    }

    deinit { scope.clear() }

    func send(_ event: TrekDetailScreenUIEvent) { viewModel.onEvent(event: event) }

    /// The shared checks first (one at a time, already downloaded, at most 3),
    /// each with its own message; then the download itself.
    func download() {
        _ = viewModel.validateAndStartDownload { trek in
            Task { @MainActor in Downloads.shared.start(trekId: trek.id, trekName: trek.name) }
        }
    }
}
