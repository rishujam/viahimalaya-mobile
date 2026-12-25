import SwiftUI
import Shared

/// Android's CarouselTrekCard: the card in focus is full width and sharp; the others
/// are inset 16 pt, blurred and faded, animated over 0.3 s.
struct TrekCard: View {
    let trek: Trek
    let height: CGFloat
    var isFocused: Bool = true

    var body: some View {
        // Color.clear sizes the card; the photo is an overlay so its crop cannot
        // widen the card (which cut the name and squared the corners).
        Color.clear
            .frame(maxWidth: .infinity)
            .frame(height: height)
            .overlay(image)
            .overlay(
                LinearGradient(colors: [.clear, .black.opacity(0.7)], startPoint: .top, endPoint: .bottom)
            )
            .overlay(alignment: .bottom) {
                VStack(spacing: 4) {
                    Text(trek.name)
                        .font(.system(size: 32, weight: .bold))
                        .lineSpacing(2)
                        .multilineTextAlignment(.center)
                        .lineLimit(2)
                        .fixedSize(horizontal: false, vertical: true)
                    Text(trek.location)
                        .font(.system(size: 14))
                        .lineLimit(1)
                }
                .foregroundStyle(.white)
                .padding(.horizontal, 16)
                .padding(.bottom, 20)
            }
            .clipShape(RoundedRectangle(cornerRadius: 20))
            .shadow(color: .black.opacity(isFocused ? 0.25 : 0.12), radius: isFocused ? 8 : 4, y: 2)
            .blur(radius: isFocused ? 0 : 8)
            .opacity(isFocused ? 1 : 0.6)
            .padding(.horizontal, isFocused ? 0 : 16)
            .padding(.vertical, 8)
            .animation(.easeInOut(duration: 0.3), value: isFocused)
            .accessibilityElement(children: .combine)
    }

    @ViewBuilder private var image: some View {
        if let raw = trek.imageUrl, !raw.isEmpty, let url = URL(string: raw) {
            AsyncImage(url: url) { phase in
                switch phase {
                case .success(let image): image.resizable().scaledToFill()
                case .failure: NoImage(label: true)
                default: NoImage(label: false)
                }
            }
        } else {
            NoImage(label: true)
        }
    }
}

/// Dark box; "No image" when there is none or it failed, nothing while loading.
private struct NoImage: View {
    let label: Bool
    var body: some View {
        ZStack {
            Color(white: 0.25)
            if label {
                Text("No image").font(.system(size: 13)).foregroundStyle(.white.opacity(0.7))
            }
        }
    }
}
