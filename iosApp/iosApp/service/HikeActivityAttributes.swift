import ActivityKit
import AppIntents
import Foundation

/// The hike's Live Activity, shared by the app (which starts and updates it) and the
/// HikeActivity widget extension (which draws it). Android's hike notification:
/// trek name, "4.2 of 9.8 km", a progress bar, Stop.
struct HikeActivityAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        var doneKm: Double
        var routeKm: Double
        var offTrail: Bool
    }

    var trekId: String
    var trekName: String
}

extension HikeActivityAttributes.ContentState {
    /// "4.2 of 9.8 km"; "Off trail · ..." away from the route; "Recording your hike" with no route.
    var text: String {
        guard routeKm > 0 else { return "Recording your hike" }
        let of = String(format: "%.1f of %.1f km", doneKm, routeKm)
        return offTrail ? "Off trail · \(of)" : of
    }

    var fraction: Double? {
        routeKm > 0 ? min(max(doneKm / routeKm, 0), 1) : nil
    }
}

/// The Live Activity's Stop button. It runs in the app (a LiveActivityIntent), which
/// ends the hike; the extension only knows its name.
@available(iOS 17.0, *)
struct StopHikeIntent: LiveActivityIntent {
    static var title: LocalizedStringResource = "Stop hike"

    func perform() async throws -> some IntentResult {
        #if !WIDGET_EXTENSION
        await MainActor.run { HikeLiveActivity.stopFromActivity() }
        #endif
        return .result()
    }
}
