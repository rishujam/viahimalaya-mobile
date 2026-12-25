import SwiftUI
import Shared

/// How long the route hint stays up (the user's choice, 2026-11-27, as on Android).
let routeHintSeconds: Double = 3
private let fadeSeconds: Double = 0.3

/// Android's RouteHintPin: a bubble saying the lighter path can be added, over a pin
/// standing on it. Fades in, stays 3 s, fades out, then calls `onGone`.
struct RouteHintPin: View {
    let onGone: () -> Void
    @State private var visible = false

    var body: some View {
        VStack(spacing: 0) {
            Text("Tap to add this to your route")
                .font(.system(size: 13, weight: .medium))
                .foregroundStyle(.white)
                .padding(.horizontal, 12).padding(.vertical, 8)
                .background(Color.black.opacity(0.78), in: RoundedRectangle(cornerRadius: 12))
            Image(systemName: "mappin")
                .font(.system(size: 30, weight: .bold))
                .foregroundStyle(Color(hex: 0x4285F4))
                .frame(height: 36)
        }
        .fixedSize()
        .opacity(visible ? 1 : 0)
        .allowsHitTesting(false)
        .task {
            withAnimation(.easeInOut(duration: fadeSeconds)) { visible = true }
            try? await Task.sleep(nanoseconds: UInt64(routeHintSeconds * 1e9))
            withAnimation(.easeInOut(duration: fadeSeconds)) { visible = false }
            try? await Task.sleep(nanoseconds: UInt64(fadeSeconds * 1e9))
            onGone()
        }
    }
}

/// Android's TrailheadSheet: after a tap on a path to a road head, "Use this route
/// as" with Start route / End route (each only when it applies), and Cancel below.
/// A tap outside cancels.
struct TrailheadSheet: View {
    let canStart: Bool
    let canFinish: Bool
    let onStart: () -> Void
    let onFinish: () -> Void
    let onCancel: () -> Void

    var body: some View {
        ZStack(alignment: .bottom) {
            Color.black.opacity(0.32)
                .ignoresSafeArea()
                .onTapGesture(perform: onCancel)
                .accessibilityHidden(true)
            VStack(spacing: 8) {
                VStack(spacing: 0) {
                    Text("Use this route as")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(Theme.onSurfaceVariant)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 14)
                    if canStart {
                        Divider()
                        action("Start route", Theme.primary, action: onStart)
                    }
                    if canFinish {
                        Divider()
                        action("End route", Color(hex: 0x9C4032), action: onFinish)
                    }
                }
                .background(Theme.surface, in: RoundedRectangle(cornerRadius: 14))
                action("Cancel", Color(hex: 0xB00020), bold: true, action: onCancel)
                    .background(Theme.surface, in: RoundedRectangle(cornerRadius: 14))
            }
            .padding(10)
        }
        .transition(.opacity)
    }

    private func action(_ label: String, _ color: Color, bold: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: 18, weight: bold ? .semibold : .regular))
                .foregroundStyle(color)
                .frame(maxWidth: .infinity, minHeight: 56)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}
