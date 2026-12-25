import SwiftUI
import Shared

/// Android's ElevationSlider: a vertical height profile you can scrub. Distance runs
/// bottom (trailhead) to top (far end); each sample reaches left in proportion to
/// the height, so the silhouette is the climb and the pass is the widest bulge.
/// Only the right-hand column draws the terrain and takes touches; the readout and
/// thumb sit beside it, centred on the finger.
struct ElevationSlider: View {
    let points: [TrekElevationPoint]
    @Binding var index: Int
    @Binding var isEngaged: Bool

    private let sliderWidth: CGFloat = 56
    private let thumbSize: CGFloat = 26
    /// Held in points while dragging, so the thumb follows the finger exactly
    /// instead of stepping between samples.
    @State private var thumbY: CGFloat?

    var body: some View {
        if points.count >= 2 {
            GeometryReader { geo in
                let track = max(geo.size.height - thumbSize, 1)
                let last = points.count - 1
                let y = thumbY ?? (1 - CGFloat(index) / CGFloat(last)) * track
                let elevations = points.map { Int($0.elevationM) }

                ZStack(alignment: .topTrailing) {
                    // The profile column: the full silhouette, then the walked part over it.
                    ZStack {
                        ProfileShape(elevations: elevations, upTo: last)
                            .fill(Theme.onSurfaceVariant.opacity(0.6))
                        ProfileShape(elevations: elevations, upTo: index)
                            .fill(Theme.primary)
                    }
                    .padding(.vertical, thumbSize / 2)
                    .frame(width: sliderWidth, height: geo.size.height)
                    .contentShape(Rectangle())
                    .gesture(
                        // One gesture for press, drag and release, as on Android.
                        DragGesture(minimumDistance: 0)
                            .onChanged { value in
                                if !isEngaged { isEngaged = true }
                                let clamped = min(max(value.location.y - thumbSize / 2, 0), track)
                                thumbY = clamped
                                let fromBottom = 1 - clamped / track
                                index = min(max(Int(fromBottom * CGFloat(last)), 0), last)
                            }
                            .onEnded { _ in
                                isEngaged = false
                            }
                    )
                    .accessibilityElement()
                    .accessibilityLabel("Elevation profile")
                    .accessibilityValue("\(elevations[min(index, last)]) metres")
                    .accessibilityAdjustableAction { direction in
                        let step = max(points.count / 20, 1)
                        index = direction == .increment ? min(index + step, last) : max(index - step, 0)
                        thumbY = nil
                    }

                    // Readout and thumb, packed against the right edge; no touches.
                    HStack(spacing: 8) {
                        Text("\(elevations[min(index, last)]) m")
                            .font(.system(size: 12, weight: .semibold))
                            .lineLimit(1)
                            .foregroundStyle(isEngaged ? .white : Theme.onSurface)
                            .padding(8)
                            .background(isEngaged ? Theme.primary : Theme.surface, in: RoundedRectangle(cornerRadius: 8))
                            .shadow(color: .black.opacity(0.2), radius: 3, y: 1)
                        Circle()
                            .fill(isEngaged ? Theme.primary : Theme.onSurfaceVariant)
                            .padding(5)
                            .background(Theme.surface, in: Circle())
                            .frame(width: thumbSize, height: thumbSize)
                            .shadow(color: .black.opacity(0.25), radius: 4, y: 2)
                    }
                    .padding(.trailing, (sliderWidth - thumbSize) / 2)
                    .frame(height: thumbSize)
                    .offset(y: y)
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
                }
                .frame(width: geo.size.width, height: geo.size.height, alignment: .topTrailing)
            }
            .onChange(of: points.count) { _ in thumbY = nil }
        }
    }
}

/// The silhouette from the trailhead up to `upTo`, anchored on the right edge so the
/// peaks reach in towards the map. The flattest stretch keeps 18 % of the width.
private struct ProfileShape: Shape {
    let elevations: [Int]
    let upTo: Int

    func path(in rect: CGRect) -> Path {
        var path = Path()
        guard upTo > 0, elevations.count >= 2 else { return path }
        let lowest = elevations.min()!, highest = elevations.max()!
        let span = CGFloat(max(highest - lowest, 1))
        let last = CGFloat(elevations.count - 1)
        let minWidth = rect.width * 0.18
        let range = rect.width - minWidth
        func x(_ e: Int) -> CGFloat { rect.maxX - (minWidth + CGFloat(e - lowest) / span * range) }
        func y(_ i: Int) -> CGFloat { rect.minY + (1 - CGFloat(i) / last) * rect.height }
        path.move(to: CGPoint(x: rect.maxX, y: y(0)))
        for i in 0...min(upTo, elevations.count - 1) { path.addLine(to: CGPoint(x: x(elevations[i]), y: y(i))) }
        path.addLine(to: CGPoint(x: rect.maxX, y: y(min(upTo, elevations.count - 1))))
        path.closeSubpath()
        return path
    }
}
