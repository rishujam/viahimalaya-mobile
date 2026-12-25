package com.via.himalaya.ios

import com.via.himalaya.domain.HikeKeepAlive

/**
 * Nothing to start on iOS: the hike keeps running with the screen off through
 * background location (IosLocationEmitter's live stream), and the lock screen shows
 * it as a Live Activity, which Swift drives from HikeRecorder.recording.
 */
internal class IosHikeKeepAlive : HikeKeepAlive {
    override fun start(trekName: String) = Unit
}
