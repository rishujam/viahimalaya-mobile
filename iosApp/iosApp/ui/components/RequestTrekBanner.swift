import SwiftUI
import Shared

/// The server's "request a trek" banner (/api/app-config). Tap opens what its action
/// names; the cross or a sideways swipe hides it for this session.
struct RequestTrekBanner: View {
    let banner: AppBanner
    let onTap: () -> Void
    let onHide: () -> Void

    var body: some View {
        HStack(alignment: .top, spacing: 8) {
            VStack(alignment: .leading, spacing: 4) {
                Text(banner.title).font(.subheadline.bold())
                Text(banner.description_).font(.footnote)
            }
            Spacer(minLength: 0)
            Button(action: onHide) {
                Image(systemName: "xmark").font(.footnote.bold())
            }
            .accessibilityLabel("Hide this banner")
        }
        .padding(14)
        .background(Color.accentColor.opacity(0.15), in: RoundedRectangle(cornerRadius: 14))
        .contentShape(Rectangle())
        .onTapGesture {
            if banner.action == .requestTrekDialog { onTap() }
        }
        .gesture(DragGesture(minimumDistance: 30).onEnded { value in
            if abs(value.translation.width) > 80 { onHide() }
        })
    }
}
