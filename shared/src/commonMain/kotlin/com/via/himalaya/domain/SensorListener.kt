package com.via.himalaya.domain

import com.via.himalaya.domain.model.SensorData

interface SensorListener {

    fun getSensorData(): SensorData

    fun startListening()

    /**
     * Only the barometer (for height), for the trail recorder: the motion
     * sensors are not needed to draw a trail. Everything by default.
     */
    fun startPressureOnly() = startListening()

    fun stopListening()

}
