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
     * path is added to or swapped into the route (RouteNetwork.tap).
     */
    data class OnMapTap(val lon: Double, val lat: Double, val toleranceM: Double) : TrekDetailScreenUIEvent()
}
