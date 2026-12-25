import ActivityKit
import Foundation
import Shared

/// Keeps the hike's Live Activity in step with the shared HikeRecorder, as Android's
/// HikeRecordingService keeps its notification: started when a hike starts, a new
/// state each 0.1 km or on/off the trail, ended when the hike stops.
///
/// iOS ends a Live Activity after 8 hours; the recording itself carries on.
@MainActor
final class HikeLiveActivity {
    static let shared = HikeLiveActivity()

    private var lastKey: String?

    private init() {}

    /// Called once at launch: watches the recorder for the app's life.
    func watch() {
        guard #available(iOS 16.2, *) else { return }
        // A Live Activity left from a run the system ended has no hike behind it.
        for activity in Activity<HikeActivityAttributes>.activities where IosApp.shared.hikeRecorder().recording.value == nil {
            Task { await activity.end(nil, dismissalPolicy: .immediate) }
        }
        Task {
            for await recording in IosApp.shared.hikeRecorder().recording {
                self.apply(recording)
            }
        }
    }

    static func stopFromActivity() { IosApp.shared.stopHike() }

    @available(iOS 16.2, *)
    private func apply(_ recording: HikeRecording?) {
        guard let recording else {
            lastKey = nil
            for activity in Activity<HikeActivityAttributes>.activities {
                Task { await activity.end(nil, dismissalPolicy: .immediate) }
            }
            return
        }
        let state = HikeActivityAttributes.ContentState(
            doneKm: recording.doneKm, routeKm: recording.routeKm, offTrail: recording.offTrail)
        let key = "\(recording.navigatorTrekId)|\(Int((recording.doneKm * 10).rounded()))|\(recording.offTrail)"
        guard key != lastKey else { return }
        lastKey = key

        if let activity = Activity<HikeActivityAttributes>.activities.first(where: { $0.attributes.trekId == recording.trekId }) {
            Task { await activity.update(ActivityContent(state: state, staleDate: nil)) }
        } else if ActivityAuthorizationInfo().areActivitiesEnabled {
            _ = try? Activity.request(
                attributes: HikeActivityAttributes(trekId: recording.trekId, trekName: recording.trekName),
                content: ActivityContent(state: state, staleDate: nil))
        }
    }
}
