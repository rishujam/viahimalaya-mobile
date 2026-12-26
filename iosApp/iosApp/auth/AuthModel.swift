import SwiftUI
import GoogleSignIn
import AuthenticationServices
import CryptoKit
import FirebaseAuth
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
        request.nonce = Self.sha256(nonce)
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

    // MARK: Account deletion

    /// Deletes the account after a fresh sign-in with the provider it uses (Firebase
    /// wants a recent one). An account with Apple confirms with Apple, so the app's
    /// Apple access can be cancelled too, as Apple requires.
    func deleteAccount() {
        let providers = Auth.auth().currentUser?.providerData.map(\.providerID) ?? []
        if providers.contains("apple.com") {
            Task { await deleteWithApple() }
        } else {
            deleteWithGoogle()
        }
    }

    private func deleteWithGoogle() {
        guard let presenter = Self.topViewController() else { return }
        _ = viewModel.startLoading()
        GIDSignIn.sharedInstance.signIn(withPresenting: presenter) { [weak self] result, error in
            let idToken = result?.user.idToken?.tokenString
            let accessToken = result?.user.accessToken.tokenString
            Task { @MainActor in
                guard let self else { return }
                if let error {
                    self.viewModel.onDeleteStopped(
                        step: "google",
                        error: String(describing: type(of: error)),
                        message: error.localizedDescription,
                        cancelled: (error as NSError).code == GIDSignInError.canceled.rawValue
                    )
                    return
                }
                guard let idToken else {
                    self.viewModel.onDeleteStopped(step: "google", error: "NoIdToken",
                                                   message: "Google returned no ID token", cancelled: false)
                    return
                }
                GIDSignIn.sharedInstance.signOut()
                _ = self.viewModel.deleteAccountWithGoogle(idToken: idToken, accessToken: accessToken)
            }
        }
    }

    private func deleteWithApple() async {
        _ = viewModel.startLoading()
        let nonce = Self.randomNonce()
        let credential: ASAuthorizationAppleIDCredential
        do {
            credential = try await AppleConfirm().run(nonceHash: Self.sha256(nonce))
        } catch {
            viewModel.onDeleteStopped(
                step: "apple",
                error: String(describing: type(of: error)),
                message: error.localizedDescription,
                cancelled: (error as? ASAuthorizationError)?.code == .canceled
            )
            return
        }
        guard let tokenData = credential.identityToken,
              let idToken = String(data: tokenData, encoding: .utf8) else {
            viewModel.onDeleteStopped(step: "apple", error: "NoIdToken",
                                      message: "Apple returned no ID token", cancelled: false)
            return
        }
        // Cancels the app's Apple sign-in access. Needs the Apple key in Firebase's
        // Apple provider; if that fails the account is still deleted.
        if let codeData = credential.authorizationCode,
           let code = String(data: codeData, encoding: .utf8) {
            do {
                try await Auth.auth().revokeToken(withAuthorizationCode: code)
            } catch {
                viewModel.reportDeleteProblem(step: "apple_revoke",
                                              error: String(describing: type(of: error)),
                                              message: error.localizedDescription)
            }
        } else {
            viewModel.reportDeleteProblem(step: "apple_revoke", error: "NoAuthorizationCode", message: nil)
        }
        _ = viewModel.deleteAccountWithApple(idToken: idToken, rawNonce: nonce)
    }

    private static func sha256(_ text: String) -> String {
        SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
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

/// Apple's sign-in sheet run from code (the confirm step of account deletion),
/// as an async call. Asks for no name or email: only the tokens.
@MainActor
private final class AppleConfirm: NSObject, ASAuthorizationControllerDelegate,
                                  ASAuthorizationControllerPresentationContextProviding {
    private var continuation: CheckedContinuation<ASAuthorizationAppleIDCredential, Error>?
    private var keepAlive: AppleConfirm?

    func run(nonceHash: String) async throws -> ASAuthorizationAppleIDCredential {
        let request = ASAuthorizationAppleIDProvider().createRequest()
        request.requestedScopes = []
        request.nonce = nonceHash
        let controller = ASAuthorizationController(authorizationRequests: [request])
        controller.delegate = self
        controller.presentationContextProvider = self
        keepAlive = self
        return try await withCheckedThrowingContinuation { continuation in
            self.continuation = continuation
            controller.performRequests()
        }
    }

    nonisolated func authorizationController(controller: ASAuthorizationController,
                                             didCompleteWithAuthorization authorization: ASAuthorization) {
        Task { @MainActor in
            if let credential = authorization.credential as? ASAuthorizationAppleIDCredential {
                self.finish(.success(credential))
            } else {
                self.finish(.failure(ASAuthorizationError(.failed)))
            }
        }
    }

    nonisolated func authorizationController(controller: ASAuthorizationController,
                                             didCompleteWithError error: Error) {
        Task { @MainActor in self.finish(.failure(error)) }
    }

    nonisolated func presentationAnchor(for controller: ASAuthorizationController) -> ASPresentationAnchor {
        MainActor.assumeIsolated {
            let scene = UIApplication.shared.connectedScenes
                .first { $0.activationState == .foregroundActive } as? UIWindowScene
            return scene?.windows.first { $0.isKeyWindow } ?? ASPresentationAnchor()
        }
    }

    private func finish(_ result: Swift.Result<ASAuthorizationAppleIDCredential, Error>) {
        continuation?.resume(with: result)
        continuation = nil
        keepAlive = nil
    }
}
