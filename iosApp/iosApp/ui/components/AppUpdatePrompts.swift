import SwiftUI
import Shared

/// The server's iOS update row (app_update_ios, iOS build numbers), as Android's
/// MainActivity reads app_update.
@MainActor
final class UpdateModel: ObservableObject {
    @Published private(set) var need: UpdateNeed = .none
    @Published private(set) var message: String?
    @Published var offerDismissed = false

    init() {
        Task { [weak self] in
            for await config in IosApp.shared.appConfig() {
                self?.need = IosApp.shared.updateNeed(config: config)
                self?.message = config.update?.message
            }
        }
    }
}

/// The App Store id, from App Store Connect once the app is created there. Until
/// then Update opens the App Store's updates page.
let appStoreId = "6852180285"

func openAppStore() {
    let link = appStoreId.isEmpty
        ? "itms-apps://apps.apple.com/updates"
        : "itms-apps://apps.apple.com/app/id\(appStoreId)"
    if let url = URL(string: link) { UIApplication.shared.open(url) }
}

/// Android's UpdateRequiredScreen: the whole screen, no way past it.
struct UpdateRequiredView: View {
    let message: String?

    var body: some View {
        VStack(spacing: 0) {
            Text("Update required")
                .font(.system(size: 24, weight: .bold))
                .foregroundStyle(Theme.onSurface)
            Text(message ?? "This version of ViaHimalaya is no longer supported. Please update to keep using the app.")
                .font(.system(size: 15))
                .multilineTextAlignment(.center)
                .foregroundStyle(Theme.onSurfaceVariant)
                .padding(.top, 12)
            Button(action: openAppStore) {
                Text("Update")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity, minHeight: 52)
                    .background(Theme.primary, in: Capsule())
            }
            .buttonStyle(.plain)
            .padding(.top, 28)
        }
        .padding(.horizontal, 32)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Theme.background)
    }
}
