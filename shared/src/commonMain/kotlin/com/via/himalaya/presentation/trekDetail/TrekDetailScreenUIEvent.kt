package com.via.himalaya.presentation.trekDetail

sealed class TrekDetailScreenUIEvent {

    /** Start Hike, once location permission is granted. */
    data class OnStartHike(val trekId: String) : TrekDetailScreenUIEvent()

    data object OnStopHike : TrekDetailScreenUIEvent()

    data object ClearErrorToast : TrekDetailScreenUIEvent()

    /** The "not in the trekking area" prompt has been shown and is gone. */
    data object ClearAreaPrompt : TrekDetailScreenUIEvent()

    /** The one-time route hint is on screen: never show it again. */
    data object RouteHintShown : TrekDetailScreenUIEvent()

    /** The route hint has gone, or was skipped. */
    data object ClearRouteHint : TrekDetailScreenUIEvent()

    /**
     * A tap on bare map. If it lands within [toleranceM] metres of a path, that
     * path is added to or swapped into the route (RouteNetwork.tap), or, when it
     * leads to a trailhead, the screen asks whether to start or finish there.
     */
    data class OnMapTap(val lon: Double, val lat: Double, val toleranceM: Double) : TrekDetailScreenUIEvent()

    /** The trailhead question's answer: start the walk there, or finish it there. */
    data class PickTrailhead(val start: Boolean) : TrekDetailScreenUIEvent()

    /** The trailhead question was cancelled: the route stays as it is. */
    data object DismissTrailhead : TrekDetailScreenUIEvent()

    /**
     * The GPS button, once location permission is granted: a fresh fix, then the
     * camera on the user if they are in the trekking area (recenterOn), or the
     * "not in the trekking area" prompt if not.
     */
    data object LocateMe : TrekDetailScreenUIEvent()

    /** The camera has moved to recenterOn. */
    data object ClearRecenter : TrekDetailScreenUIEvent()
}
