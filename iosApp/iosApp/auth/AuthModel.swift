import SwiftUI
import GoogleSignIn
import AuthenticationServices
import CryptoKit
import Shared

/// The shared AuthViewModel as SwiftUI sees it: its state, mirrored on the main
/// actor, and the Google and Apple sign-in sheets, which are iOS-only.
@MainActor
final class AuthModel: ObservableObject {
    @Published private(set) var state: ProfileScreenUIState

    private let viewModel: AuthViewModel
    /// The unhashed nonce of the Apple request in flight: Apple signs its hash
    /// into the ID token, and Firebase checks the two match.
    private var appleNonce: String?

    init() {
        viewModel = IosApp.shared.authViewModel()
        state = viewModel.state.value
        Task { [weak self] in
            guard let flow = self?.viewModel.state else { return }
            for await next in flow {
                self?.state = next
            }
        }
    }

    func signIn() {
        guard let presenter = Self.topViewController() else { return }
        _ = viewModel.startLoading()
        GIDSignIn.sharedInstance.signIn(withPresenting: presenter) { [weak self] result, error in
            // Google calls back on the main thread; hop explicitly so Swift knows.
            let idToken = result?.user.idToken?.tokenString
            let accessToken = result?.user.accessToken.tokenString
            Task { @MainActor in
                self?.finishSignIn(idToken: idToken, accessToken: accessToken, error: error)
            }
        }
    }

    private func finishSignIn(idToken: String?, accessToken: String?, error: Error?) {
        if let error {
            let cancelled = (error as NSError).code == GIDSignInError.canceled.rawValue
            viewModel.onSignInFailed(
                error: String(describing: type(of: error)),
                message: error.localizedDescription,
                cancelled: cancelled,
                provider: "google"
            )
            return
        }
        guard let idToken else {
            viewModel.onSignInFailed(error: "NoIdToken", message: "Google returned no ID token", cancelled: false, provider: "google")
            return
        }
        _ = viewModel.onGoogleIdToken(idToken: idToken, accessToken: accessToken)
    }

    /// Sign in with Apple's request: name and email, and the nonce's hash.
    func prepareAppleRequest(_ request: ASAuthorizationAppleIDRequest) {
        let nonce = Self.randomNonce()
        appleNonce = nonce
        request.requestedScopes = [.fullName, .email]
        request.nonce = SHA256.hash(data: Data(nonce.utf8)).map { String(format: "%02x", $0) }.joined()
        _ = viewModel.startLoading()
    }

    func finishAppleSignIn(_ result: Swift.Result<ASAuthorization, Error>) {
        switch result {
        case .failure(let error):
            let cancelled = (error as? ASAuthorizationError)?.code == .canceled
            viewModel.onSignInFailed(
                error: String(describing: type(of: error)),
                message: error.localizedDescription,
                cancelled: cancelled,
                provider: "apple"
            )
        case .success(let authorization):
            guard let credential = authorization.credential as? ASAuthorizationAppleIDCredential,
                  let tokenData = credential.identityToken,
                  let idToken = String(data: tokenData, encoding: .utf8),
                  let nonce = appleNonce else {
                viewModel.onSignInFailed(error: "NoIdToken", message: "Apple returned no ID token",
                                         cancelled: false, provider: "apple")
                return
            }
            // Only on the first sign-in; nil after that.
            let name = credential.fullName.map {
                PersonNameComponentsFormatter.localizedString(from: $0, style: .default)
            }
            _ = viewModel.onAppleIdToken(idToken: idToken, rawNonce: nonce, fullName: name)
        }
        appleNonce = nil
    }

    private static func randomNonce(length: Int = 32) -> String {
        let charset = Array("0123456789ABCDEFGHIJKLMNOPQRSTUVXYZabcdefghijklmnopqrstuvwxyz-._")
        var bytes = [UInt8](repeating: 0, count: length)
        precondition(SecRandomCopyBytes(kSecRandomDefault, length, &bytes) == errSecSuccess)
        return String(bytes.map { charset[Int($0) % charset.count] })
    }

    func signOut() {
        GIDSignIn.sharedInstance.signOut()
        _ = viewModel.signOut()
    }

    func consumeError() {
        viewModel.consumeError()
    }

    private static func topViewController() -> UIViewController? {
        let scene = UIApplication.shared.connectedScenes.first { $0.activationState == .foregroundActive } as? UIWindowScene
        var top = scene?.windows.first { $0.isKeyWindow }?.rootViewController
        while let presented = top?.presentedViewController { top = presented }
        return top
    }
}
