import SwiftUI
import Shared

/// The two tabs Android has. Downloaded treks hang off Profile, as on Android.
struct MainTabs: View {
    private enum Tab { case explore, profile }

    @StateObject private var explore = ExploreModel()
    // Offline at launch opens on Profile, where the downloads are, as on Android.
    @State private var tab: Tab = IosNetworkMonitor.shared.isOnline() ? .explore : .profile
    /// Explore's stack of trek ids, so the hike's Live Activity can open its trek.
    @State private var explorePath: [String] = []

    var body: some View {
        TabView(selection: $tab) {
            NavigationStack(path: $explorePath) { ExploreView(model: explore) }
                .tabItem { Label("Explore", systemImage: "magnifyingglass") }
                .tag(Tab.explore)
            NavigationStack { ProfileView() }
                .tabItem { Label("Profile", systemImage: "person") }
                .tag(Tab.profile)
        }
        // viahimalaya://trek/<id>: a tap on the hike's Live Activity, as Android's
        // notification opens the trek being recorded, unless it is already on screen.
        .onReceive(NotificationCenter.default.publisher(for: .openTrek)) { note in
            guard let url = note.userInfo?["url"] as? URL, url.host == "trek",
                  let id = url.pathComponents.dropFirst().first, !id.isEmpty else { return }
            tab = .explore
            if explorePath.last != id { explorePath = [id] }
        }
        .task { HikeLiveActivity.shared.watch() }
    }
}
