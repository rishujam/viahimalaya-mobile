import ActivityKit
import SwiftUI
import WidgetKit

@main
struct HikeActivityBundle: WidgetBundle {
    var body: some Widget { HikeActivityWidget() }
}

private let trailGreen = Color(red: 0x2E / 255, green: 0x7D / 255, blue: 0x32 / 255)

/// The hike on the lock screen and in the Dynamic Island. A tap opens the trek
/// (viahimalaya://trek/<id>), as Android's notification does.
struct HikeActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: HikeActivityAttributes.self) { context in
            LockScreenView(context: context)
                .widgetURL(trekURL(context.attributes.trekId))
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Image(systemName: "figure.hiking").foregroundStyle(trailGreen)
                }
                DynamicIslandExpandedRegion(.trailing) {
                    Text(String(format: "%.1f km", context.state.doneKm)).font(.headline)
                }
                DynamicIslandExpandedRegion(.center) {
                    Text(context.attributes.trekName).font(.headline).lineLimit(1)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(context.state.text).font(.subheadline)
                        if let fraction = context.state.fraction {
                            ProgressView(value: fraction).tint(trailGreen)
                        }
                        StopButton()
                    }
                }
            } compactLeading: {
                Image(systemName: "figure.hiking").foregroundStyle(trailGreen)
            } compactTrailing: {
                Text(String(format: "%.1f km", context.state.doneKm)).font(.caption2.monospacedDigit())
            } minimal: {
                Image(systemName: "figure.hiking").foregroundStyle(trailGreen)
            }
            .widgetURL(trekURL(context.attributes.trekId))
        }
    }

    private func trekURL(_ id: String) -> URL? {
        URL(string: "viahimalaya://trek/\(id.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? id)")
    }
}

private struct LockScreenView: View {
    let context: ActivityViewContext<HikeActivityAttributes>

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Image(systemName: "figure.hiking").foregroundStyle(trailGreen)
                Text(context.attributes.trekName).font(.headline).lineLimit(1)
                Spacer()
                StopButton()
            }
            Text(context.state.text).font(.subheadline).foregroundStyle(.secondary)
            if let fraction = context.state.fraction {
                ProgressView(value: fraction).tint(trailGreen)
            }
        }
        .padding(16)
    }
}

/// Stop, on iOS 17 and later (buttons in a Live Activity need it); earlier, a tap
/// opens the trek, where Stop Hike is.
private struct StopButton: View {
    var body: some View {
        if #available(iOS 17.0, *) {
            Button(intent: StopHikeIntent()) {
                Text("Stop").font(.subheadline.weight(.semibold))
            }
            .tint(.red)
        }
    }
}
