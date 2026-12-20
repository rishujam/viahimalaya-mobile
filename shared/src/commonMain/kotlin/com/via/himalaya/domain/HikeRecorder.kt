package com.via.himalaya.domain

import com.via.himalaya.data.models.Loc
import com.via.himalaya.data.models.NavigatorTrek
import com.via.himalaya.data.models.Point
import com.via.himalaya.data.models.RawSensors
import com.via.himalaya.domain.repo.TrekRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock

/** The hike being recorded, as the screens and the notification see it. */
data class HikeRecording(
    val trekId: String,
    val trekName: String,
    val navigatorTrekId: String,
    val lastLocation: Loc? = null,
    /** The way in's distance (start to finish, or to the goal); 0 when unknown. */
    val routeKm: Double = 0.0,
    /** How far along it the hiker has got; only goes forward. */
    val doneKm: Double = 0.0,
    /** The last fix was over 200 m from the route. */
    val offTrail: Boolean = false,
)

/**
 * Keeps the platform alive while a hike records: on Android, a foreground
 * service of type location. Recording itself is [HikeRecorder]'s.
 */
interface HikeKeepAlive {
    fun start(trekName: String)
}

/**
 * Records a hike, app-wide. It used to live in the trek screen's ViewModel, so
 * it stopped when the screen went away (leaving the trek, Android reclaiming the
 * app in the background), and opening the app again started a new hike: the
 * many hikes of one to six points (HANDOFF, navigator analysis). Owned here, the
 * screen only shows it, and [HikeKeepAlive] keeps the process running with the
 * screen off.
 */
class HikeRecorder(
    private val trekRepository: TrekRepository,
    private val locationEmitter: LocationEmitter,
    private val sensorListener: SensorListener,
    private val keepAlive: HikeKeepAlive,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _recording = MutableStateFlow<HikeRecording?>(null)
    val recording: StateFlow<HikeRecording?> = _recording.asStateFlow()

    private var locationJob: Job? = null

    /**
     * Starts recording [trekId] for [user]. False if a hike is already recording
     * (on any trek): it carries on, and no second one starts.
     */
    fun start(
        trekId: String,
        trekName: String,
        user: String,
        routeLine: List<List<Double>> = emptyList(),
        routeKm: Double = 0.0,
    ): Boolean {
        val now = Clock.System.now().toEpochMilliseconds()
        val navigatorTrek = NavigatorTrek(id = "$user/$now", trekId = trekId, user = user)
        val progress = RouteProgress(routeLine, routeKm)
        val started = HikeRecording(
            trekId, trekName, navigatorTrek.id,
            routeKm = if (progress.isUsable) routeKm else 0.0
        )
        if (!_recording.compareAndSet(null, started)) return false

        sensorListener.startListening()
        keepAlive.start(trekName)
        locationJob = scope.launch { record(navigatorTrek, progress) }
        return true
    }

    /**
     * One hike's recording, until cancelled. Each write carries [navigatorTrek]
     * (id, user, trek), so a hike uploaded and deleted from the phone mid-recording
     * (a sync can run while it records) is started again rather than its new
     * points dropped.
     *
     * Points wait in [pending] before a write: each write rewrites the whole hike
     * (the points are one column of its row), so they go [POINTS_PER_WRITE] at a
     * time. A process killed mid-hike loses at most that many. The list is this
     * hike's own, so a Stop and a quick Start cannot mix two hikes' points.
     */
    private suspend fun record(navigatorTrek: NavigatorTrek, progress: RouteProgress) {
        val pending = mutableListOf<Point>()
        suspend fun write() {
            if (pending.isEmpty()) return
            val batch = pending.toList()
            pending.clear()
            // Not cut short by Stop: the batch has left [pending] already.
            withContext(NonCancellable + Dispatchers.IO) {
                trekRepository.updateNavigatorTrek(navigatorTrek, batch)
            }
        }
        try {
            trekRepository.saveNavigatorTrek(navigatorTrek)
            locationEmitter.getLiveLocationStream().collect { location ->
                val reading = progress.update(location.lon, location.lat)
                _recording.update { current ->
                    current?.copy(
                        lastLocation = location,
                        doneKm = reading?.doneKm ?: current.doneKm,
                        offTrail = reading?.offTrail ?: false,
                    )
                }
                pending += point(location)
                if (pending.size >= POINTS_PER_WRITE) write()
            }
        } finally {
            write()
        }
    }

    /** Stops the hike; what is pending is written. A no-op when nothing records. */
    fun stop() {
        if (_recording.value == null) return
        locationJob?.cancel()
        locationJob = null
        sensorListener.stopListening()
        _recording.value = null
    }

    private fun point(location: Loc): Point {
        val sensorData = sensorListener.getSensorData()
        val rawSensors = RawSensors(
            accelerometerX = sensorData.accelerometer?.getOrNull(0)?.toDouble(),
            accelerometerY = sensorData.accelerometer?.getOrNull(1)?.toDouble(),
            accelerometerZ = sensorData.accelerometer?.getOrNull(2)?.toDouble(),
            gyroscopeX = sensorData.gyroscope?.getOrNull(0)?.toDouble(),
            gyroscopeY = sensorData.gyroscope?.getOrNull(1)?.toDouble(),
            gyroscopeZ = sensorData.gyroscope?.getOrNull(2)?.toDouble(),
            magnetometerX = sensorData.magnetometer?.getOrNull(0)?.toDouble(),
            magnetometerY = sensorData.magnetometer?.getOrNull(1)?.toDouble(),
            magnetometerZ = sensorData.magnetometer?.getOrNull(2)?.toDouble(),
            pressure = sensorData.pressure?.toDouble()
        )
        return Point(
            lat = location.lat,
            lon = location.lon,
            altBaro = sensorData.altBaro?.toDouble(),
            altGps = location.altitude,
            timestamp = Clock.System.now().toEpochMilliseconds(),
            accuracyH = location.accH,
            accuracyV = location.accV,
            battery = sensorData.battery,
            rawSensors = rawSensors,
            speed = location.speed,
            bearing = location.bearing
        )
    }
}

/** Fixes held in memory before one write to the phone's database. */
private const val POINTS_PER_WRITE = 6
