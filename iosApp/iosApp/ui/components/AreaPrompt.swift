import SwiftUI

/// Android's AreaPrompt: "You are not in the trekking area", shown once each time
/// `show` turns true (on entry outside the area, and later on Start Hike pressed
/// outside it). Fades out after 3 s, or swipe it away either side; either way
/// `onGone` clears the flag so the next time can set it again.
struct AreaPrompt: View {
    let show: Bool
    let onGone: () -> Void
    @State private var visible = false
    @State private var dragX: CGFloat = 0

    var body: some View {
        ZStack {
            if visible {
                Text("You are not in the trekking area")
                    .font(.system(size: 14, weight: .medium))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 16).padding(.vertical, 12)
                    .background(Color(hex: 0xFF9800), in: RoundedRectangle(cornerRadius: 12))
                    .offset(x: dragX)
                    .gesture(
                        DragGesture()
                            .onChanged { dragX = $0.translation.width }
                            .onEnded { value in
                                if abs(value.translation.width) > 80 {
                                    // Slide off the side it was pushed, then go.
                                    withAnimation(.easeOut(duration: 0.2)) {
                                        dragX = value.translation.width > 0 ? 500 : -500
                                    }
                                    finish()
                                } else {
                                    withAnimation(.spring()) { dragX = 0 }
                                }
                            }
                    )
                    .transition(.opacity)
            }
        }
        .animation(.easeInOut(duration: 0.3), value: visible)
        // Keyed on show, and onGone only at the end: clearing the flag straight
        // away would restart this and cancel the timer.
        .task(id: show) {
            guard show else { return }
            dragX = 0
            visible = true
            try? await Task.sleep(nanoseconds: 3_000_000_000)
            if !Task.isCancelled, visible { finish() }
        }
    }

    private func finish() {
        visible = false
        onGone()
    }
}
