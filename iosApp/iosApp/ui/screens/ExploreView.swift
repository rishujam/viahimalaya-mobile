import SwiftUI
import Shared

struct ExploreView: View {
    @ObservedObject var model: ExploreModel
    @State private var query = ""
    @State private var showRequest = false
    // Kept when the dialog closes: a failed send should not lose what was typed.
    @State private var requestText = ""
    @FocusState private var searchFocused: Bool
    @State private var focusedIndex = 0

    private var state: ExploreScreenUIState { model.state }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text("Explore").font(.system(size: 26, weight: .bold))
                Text("Find your next adventure").font(.system(size: 14)).foregroundStyle(.secondary)
            }
            searchBar
            if let banner = state.banner, !state.isBannerHidden {
                RequestTrekBanner(banner: banner, onTap: { showRequest = true }, onHide: model.hideBanner)
            }
            content
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .toolbar(.hidden, for: .navigationBar)
        .navigationDestination(for: String.self) { trekId in TrekDetailView(trekId: trekId) }
        // A second after typing stops, like Android; each keystroke restarts the wait.
        .task(id: query) {
            let trimmed = query.trimmingCharacters(in: .whitespaces)
            if trimmed.isEmpty { model.clearSearch(); return }
            try? await Task.sleep(nanoseconds: 1_000_000_000)
            if !Task.isCancelled && trimmed != state.searchQuery { model.search(trimmed) }
        }
        .onChange(of: state.isSearchLoading) { loading in
            if !loading { searchFocused = false }
        }
        .alert("Request a trek", isPresented: $showRequest) {
            TextField("e.g. Miyar Valley, Lahaul", text: $requestText)
            Button("Submit") {
                let text = requestText.trimmingCharacters(in: .whitespacesAndNewlines)
                if !text.isEmpty { model.requestTrek(text) }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Which trek would you like us to add? A name is enough, and the region helps if you know it.")
        }
        .overlay(alignment: .bottom) { toast }
        .onChange(of: state.messageDisplay) { message in
            // The send worked: the draft can go now.
            if message != nil { requestText = "" }
        }
    }

    private var searchBar: some View {
        HStack {
            Image(systemName: "magnifyingglass").foregroundStyle(.secondary)
            TextField("Search treks or filter by place", text: $query)
                .focused($searchFocused)
                .submitLabel(.search)
                .autocorrectionDisabled()
                .lineLimit(1)
            if !query.isEmpty {
                Button { query = "" } label: {
                    Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
                }
                .accessibilityLabel("Clear search")
            }
        }
        .padding(12)
        .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 14))
    }

    @ViewBuilder private var content: some View {
        if state.isSearchLoading {
            ProgressView().frame(maxWidth: .infinity).padding(.top, 32)
            Spacer()
        } else {
            GeometryReader { geo in
                // Card height leaves 60 pt of the next card in view, as on Android.
                let cardHeight = max(geo.size.height - 60, 200)
                ScrollView(showsIndicators: false) {
                    LazyVStack(spacing: 0) {
                        ForEach(Array(state.treks.enumerated()), id: \.element.id) { index, trek in
                            NavigationLink(value: trek.id) {
                                TrekCard(trek: trek, height: cardHeight - 16, isFocused: index == focusedIndex)
                            }
                            .buttonStyle(.plain)
                                .background(GeometryReader { card in
                                    Color.clear.preference(
                                        key: CardCentres.self,
                                        value: [index: card.frame(in: .named("explore")).midY]
                                    )
                                })
                                .onAppear {
                                    // Three cards before the end, the next page (Android's threshold).
                                    if index >= state.treks.count - 3, !state.isLoading,
                                       state.hasNextPage, !state.isSearching {
                                        model.loadMore()
                                    }
                                }
                        }
                        if state.isLoading {
                            ProgressView().padding()
                        }
                    }
                    .pagingIfAvailable()
                }
                .coordinateSpace(name: "explore")
                .pagingScrollIfAvailable()
                // The card whose centre is nearest the list's centre is in focus.
                .onPreferenceChange(CardCentres.self) { centres in
                    let middle = geo.size.height / 2
                    if let nearest = centres.min(by: { abs($0.value - middle) < abs($1.value - middle) })?.key,
                       nearest != focusedIndex {
                        focusedIndex = nearest
                    }
                }
                .onChange(of: state.searchQuery) { _ in focusedIndex = 0 }
            }
        }
    }

    @ViewBuilder private var toast: some View {
        if let text = state.errorToast ?? state.messageDisplay {
            let isError = state.errorToast != nil
            Text(text)
                .font(.callout)
                .lineLimit(3)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 16).padding(.vertical, 12)
                .background(isError ? Color.red.opacity(0.9) : Color.black.opacity(0.85), in: Capsule())
                .foregroundStyle(.white)
                .padding(.bottom, 16)
                .task(id: text) {
                    try? await Task.sleep(nanoseconds: 3_000_000_000)
                    if isError { model.clearError() } else { model.clearMessage() }
                }
        }
    }
}

/// Each visible card's centre in the list, by index.
private struct CardCentres: PreferenceKey {
    static var defaultValue: [Int: CGFloat] = [:]
    static func reduce(value: inout [Int: CGFloat], nextValue: () -> [Int: CGFloat]) {
        value.merge(nextValue()) { $1 }
    }
}

private extension View {
    /// One card at a time on iOS 17+, like Android's snapping list; free scroll on 16.
    @ViewBuilder func pagingIfAvailable() -> some View {
        if #available(iOS 17, *) { self.scrollTargetLayout() } else { self }
    }
    @ViewBuilder func pagingScrollIfAvailable() -> some View {
        if #available(iOS 17, *) { self.scrollTargetBehavior(.viewAligned) } else { self }
    }
}
