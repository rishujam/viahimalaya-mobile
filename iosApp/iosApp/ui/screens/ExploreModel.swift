import SwiftUI
import Shared

/// The shared ExploreViewModel as SwiftUI sees it.
@MainActor
final class ExploreModel: ObservableObject {
    @Published private(set) var state: ExploreScreenUIState
    private let viewModel: ExploreViewModel

    init() {
        viewModel = IosApp.shared.exploreViewModel()
        state = viewModel.state.value
        Task { [weak self] in
            guard let flow = self?.viewModel.state else { return }
            for await next in flow { self?.state = next }
        }
    }

    func loadMore() { viewModel.onEvent(event: ExploreScreenUIEvent.OnLoadMore.shared) }
    func search(_ query: String) { viewModel.onEvent(event: ExploreScreenUIEvent.OnSearchTrek(query: query)) }
    func clearSearch() { viewModel.onEvent(event: ExploreScreenUIEvent.OnClearSearch.shared) }
    func hideBanner() { viewModel.onEvent(event: ExploreScreenUIEvent.OnHideBanner.shared) }
    func requestTrek(_ text: String) { viewModel.onEvent(event: ExploreScreenUIEvent.OnRequestTrek(text: text)) }
    func clearError() { viewModel.onEvent(event: ExploreScreenUIEvent.ClearErrorToast.shared) }
    func clearMessage() { viewModel.onEvent(event: ExploreScreenUIEvent.ClearMessageDisplay.shared) }
}
