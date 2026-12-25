import SwiftUI
import AuthenticationServices

/// Matches Android's SignInScreen: photo with the logo badge on its lower edge,
/// name and tagline, the Apple and Google buttons at the bottom, then the terms line.
/// Apple's button comes first and is the same size: App Store rule 4.8.
struct SignInView: View {
    @EnvironmentObject private var auth: AuthModel
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        VStack(spacing: 0) {
            Spacer().frame(height: 54)
            ZStack(alignment: .bottom) {
                // In an overlay so the cropped photo cannot widen the screen's layout.
                Color.clear
                    .frame(maxWidth: .infinity)
                    .frame(height: 264)
                    .overlay(Image("SignInBackground").resizable().scaledToFill())
                    .clipShape(RoundedRectangle(cornerRadius: 24))
                    .padding(.bottom, 36)
                    .accessibilityHidden(true)
                LogoBadge()
            }
            .frame(height: 300)

            Text("ViaHimalaya")
                .font(.system(size: 28, weight: .bold))
                .foregroundStyle(Theme.onBackground)
                .padding(.top, 24)
            Text("Offline trail maps for the Himalayas")
                .font(.system(size: 14))
                .foregroundStyle(Theme.onSurfaceVariant)
                .padding(.top, 6)

            Spacer()

            if let message = auth.state.errorMessage {
                Text(message)
                    .font(.footnote)
                    .foregroundStyle(.red)
                    .multilineTextAlignment(.center)
                    .padding(.bottom, 12)
            }
            SignInWithAppleButton(.continue) { request in
                auth.prepareAppleRequest(request)
            } onCompletion: { result in
                auth.finishAppleSignIn(result)
            }
            .signInWithAppleButtonStyle(colorScheme == .dark ? .white : .black)
            .frame(height: 56)
            .clipShape(Capsule())
            .disabled(auth.state.isLoading)
            .padding(.bottom, 12)
            GoogleButton(isLoading: auth.state.isLoading) { auth.signIn() }
            Text("By continuing, you agree to our Terms & Privacy Policy.")
                .font(.system(size: 11))
                .multilineTextAlignment(.center)
                .foregroundStyle(Color(hex: 0xAAA89E))
                .padding(.horizontal, 8)
                .padding(.top, 16)
                .padding(.bottom, 28)
        }
        .padding(.horizontal, 20)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Theme.background.ignoresSafeArea())
    }
}

private struct LogoBadge: View {
    var body: some View {
        Image("LogoMark")
            .resizable()
            .scaledToFit()
            .frame(width: 72, height: 72)
            .background(Color(hex: 0x1C2416), in: Circle())
            .clipShape(Circle())
            .shadow(color: .black.opacity(0.25), radius: 6, y: 3)
            .accessibilityLabel("ViaHimalaya Logo")
    }
}

private struct GoogleButton: View {
    let isLoading: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                if isLoading {
                    ProgressView().tint(Theme.onSurface)
                } else {
                    Image("GoogleG").resizable().frame(width: 18, height: 18)
                    Text("Continue with Google")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(Theme.onSurface)
                }
            }
            .frame(maxWidth: .infinity)
            .frame(height: 56)
            .background(Theme.surface, in: Capsule())
            .overlay(Capsule().stroke(Theme.outline, lineWidth: 1.5))
            .shadow(color: .black.opacity(0.08), radius: 2, y: 1)
        }
        .buttonStyle(.plain)
        .disabled(isLoading)
    }
}
