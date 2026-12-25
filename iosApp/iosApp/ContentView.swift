import SwiftUI
import Shared

struct ContentView: View {
    @EnvironmentObject private var auth: AuthModel

    /// Debug builds only: launched with -previewWithoutSignIn (simulator checks of
    /// the screens behind sign-in). Never in release builds.
    #if DEBUG
    private static let previewWithoutSignIn = ProcessInfo.processInfo.arguments.contains("-previewWithoutSignIn")
    #else
    private static let previewWithoutSignIn = false
    #endif

    @StateObject private var updates = UpdateModel()

    var body: some View {
        // A required update replaces the whole app, sign-in included, as on Android.
        // NONE until config arrives, so offline at launch nobody is blocked.
        if updates.need == .required {
            UpdateRequiredView(message: updates.message)
        } else {
            Group {
                if auth.state.initialAuthCheckRunning {
                    ProgressView()
                } else if auth.state.userProfile != nil || Self.previewWithoutSignIn {
                    MainTabs()
                } else {
                    SignInView()
                }
            }
            // Once per launch: "Later" holds until the app is next started.
            .alert("Update available", isPresented: Binding(
                get: { updates.need == .optional && !updates.offerDismissed },
                set: { if !$0 { updates.offerDismissed = true } }
            )) {
                Button("Update") { updates.offerDismissed = true; openAppStore() }
                Button("Later", role: .cancel) { updates.offerDismissed = true }
            } message: {
                Text(updates.message ?? "A new version of ViaHimalaya is available.")
            }
        }
    }
}
