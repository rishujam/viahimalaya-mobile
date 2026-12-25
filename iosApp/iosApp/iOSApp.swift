import SwiftUI
import FirebaseCore
import GoogleSignIn
import Shared

@main
struct iOSApp: App {
    @StateObject private var auth: AuthModel
    @Environment(\.scenePhase) private var scenePhase

    init() {
        // Firebase first: the shared code reads Firebase.auth when Koin builds its
        // first user (IosApp.start() only wires; nothing is built yet).
        FirebaseApp.configure()
        if let clientID = FirebaseApp.app()?.options.clientID {
            GIDSignIn.sharedInstance.configuration = GIDConfiguration(clientID: clientID)
        }
        IosApp.shared.start(
            baseUrl: "https://viahimalaya.com",
            // From Configuration/Secrets.xcconfig (gitignored) through Info.plist.
            apiKey: Bundle.main.object(forInfoDictionaryKey: "ViaHimalayaApiKey") as? String ?? "",
            appVersion: Int32((Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String).flatMap { Int($0) } ?? 0),
            networkMonitor: IosNetworkMonitor.shared,
            offlineMaps: MapboxOffline()
        )
        _auth = StateObject(wrappedValue: AuthModel())
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(auth)
                // Google's sign-in page, or the hike's Live Activity (viahimalaya://trek/<id>).
                .onOpenURL { url in
                    if url.scheme == "viahimalaya" {
                        NotificationCenter.default.post(name: .openTrek, object: nil, userInfo: ["url": url])
                    } else {
                        GIDSignIn.sharedInstance.handle(url)
                    }
                }
                // Places added with no signal wait in the local database; every return
                // to the foreground is a chance to send them, as on Android.
                .onChange(of: scenePhase) { phase in
                    if phase == .active { IosApp.shared.syncAddedPlaces() }
                }
        }
    }
}

extension Notification.Name {
    /// A viahimalaya://trek/<id> link to open; MainTabs shows the trek.
    static let openTrek = Notification.Name("com.via.himalaya.openTrek")
}
