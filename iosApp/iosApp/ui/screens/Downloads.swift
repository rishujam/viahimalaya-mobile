import SwiftUI
import UserNotifications
import Shared

/// The iOS side of a trek download (Android's TrekDownloadService): runs the shared
/// TrekDownloader in the app's scope, so it carries on after the trek screen closes,
/// and asks iOS for extra time when the app goes to the background. iOS gives a few
/// minutes at most; if it runs out the download pauses until the app is opened again.
/// The end is a notification, as on Android: "Download complete!" or why it failed.
@MainActor
final class Downloads: NSObject, ObservableObject, UNUserNotificationCenterDelegate {
    static let shared = Downloads()

    /// Percent of the running download, or nil.
    @Published private(set) var progress: Int?

    private var backgroundTask: UIBackgroundTaskIdentifier = .invalid

    private override init() {
        super.init()
        UNUserNotificationCenter.current().delegate = self
        Task { [weak self] in
            for await value in IosApp.shared.downloader().progress {
                self?.progress = value?.intValue
            }
        }
    }

    func start(trekId: String, trekName: String) {
        // Asked once; the download goes ahead either way (on Android it needs the
        // permission because the progress lives in the notification).
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
        beginBackgroundTime()
        IosApp.shared.download(trekId: trekId) { [weak self] message in
            Task { @MainActor in
                self?.notify(trekName: trekName, failure: message)
                self?.endBackgroundTime()
            }
        }
    }

    private func beginBackgroundTime() {
        guard backgroundTask == .invalid else { return }
        backgroundTask = UIApplication.shared.beginBackgroundTask(withName: "trek-download") { [weak self] in
            Task { @MainActor in self?.endBackgroundTime() }
        }
    }

    private func endBackgroundTime() {
        guard backgroundTask != .invalid else { return }
        UIApplication.shared.endBackgroundTask(backgroundTask)
        backgroundTask = .invalid
    }

    private func notify(trekName: String, failure: String?) {
        let content = UNMutableNotificationContent()
        content.title = trekName
        content.body = failure ?? "Download complete!"
        let request = UNNotificationRequest(identifier: "trek-download", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request)
    }

    /// Shown with the app open too, as Android's notification is.
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter,
                                            willPresent notification: UNNotification,
                                            withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        completionHandler([.banner, .list])
    }
}

/// The shared DownloadedTrekViewModel for one Downloads screen.
@MainActor
final class DownloadsModel: ObservableObject {
    @Published private(set) var state: DownloadedTrekUIState
    private let viewModel: DownloadedTrekViewModel
    private let scope = ScreenScope()

    init() {
        viewModel = IosApp.shared.downloadedTrekViewModel(scope: scope)
        state = viewModel.state.value
        Task { [weak self] in
            guard let flow = self?.viewModel.state else { return }
            for await next in flow { self?.state = next }
        }
    }

    deinit { scope.clear() }

    func delete(_ trek: Trek) { _ = viewModel.deleteDownloadedTrek(trek: trek) }
}

/// Android's DownloadedTrekScreen: "Downloads", "Your offline treks", the treks as
/// Explore's cards with a delete button, or "No items".
struct DownloadsView: View {
    @StateObject private var model = DownloadsModel()
    @State private var focusedIndex = 0

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("Downloads")
                .font(.system(size: 26, weight: .bold))
                .foregroundStyle(Theme.onBackground)
            Text("Your offline treks")
                .font(.system(size: 14))
                .foregroundStyle(Theme.onSurfaceVariant)
                .padding(.top, 2)
                .padding(.bottom, 28)

            if model.state.treks.isEmpty {
                Text(model.state.isLoading ? "" : "No items")
                    .font(.system(size: 16))
                    .foregroundStyle(Theme.onSurfaceVariant)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                GeometryReader { geo in
                    let cardHeight = max(geo.size.height - 120, 200)
                    ScrollView(showsIndicators: false) {
                        LazyVStack(spacing: 0) {
                            ForEach(Array(model.state.treks.enumerated()), id: \.element.id) { index, trek in
                                NavigationLink {
                                    TrekDetailView(trekId: trek.id, source: "downloads")
                                } label: {
                                    TrekCard(trek: trek, height: cardHeight, isFocused: index == focusedIndex)
                                        .overlay(alignment: .topTrailing) {
                                            Button { model.delete(trek) } label: {
                                                Image(systemName: "trash.fill")
                                                    .foregroundStyle(Color(hex: 0x410002))
                                                    .frame(width: 48, height: 48)
                                                    .background(Color(hex: 0xFFDAD6), in: Circle())
                                            }
                                            .accessibilityLabel("Delete trek")
                                            .padding(24)
                                            .opacity(index == focusedIndex ? 1 : 0)
                                        }
                                }
                                .buttonStyle(.plain)
                                .background(GeometryReader { card in
                                    Color.clear.preference(
                                        key: DownloadCardCentres.self,
                                        value: [index: card.frame(in: .named("downloads")).midY])
                                })
                            }
                        }
                    }
                    .coordinateSpace(name: "downloads")
                    .onPreferenceChange(DownloadCardCentres.self) { centres in
                        let middle = geo.size.height / 2
                        if let nearest = centres.min(by: { abs($0.value - middle) < abs($1.value - middle) })?.key,
                           nearest != focusedIndex {
                            focusedIndex = nearest
                        }
                    }
                }
            }
        }
        .padding(16)
        .background(Theme.background)
        .onChange(of: model.state.treks.count) { _ in focusedIndex = 0 }
    }
}

private struct DownloadCardCentres: PreferenceKey {
    static var defaultValue: [Int: CGFloat] = [:]
    static func reduce(value: inout [Int: CGFloat], nextValue: () -> [Int: CGFloat]) {
        value.merge(nextValue()) { $1 }
    }
}
