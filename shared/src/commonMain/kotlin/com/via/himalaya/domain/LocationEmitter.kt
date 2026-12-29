package com.via.himalaya.domain

import com.via.himalaya.data.models.Loc
import com.via.himalaya.domain.model.LocationResponse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

interface LocationEmitter {

    fun getLocation(
        locationCallback: (LocationResponse) -> Unit
    )

    fun getLiveLocationStream(): Flow<Loc>

    /**
     * The trail recorder's stream: a fix every few seconds while moving, the GPS
     * off while the phone lies still. The default is the hike stream, so a
     * platform without its own (iOS for now) still records.
     */
    fun getTrailLocationStream(): Flow<TrailUpdate> =
        getLiveLocationStream().map { TrailUpdate.Fix(it) }

    /**
     * A periodic wake-up from the recorder's alarm, while the CPU may have been
     * asleep: a chance to re-check standing still. Nothing by default.
     */
    fun onWakeTick() {}

}
