package com.via.himalaya.domain

import com.via.himalaya.data.models.Loc
import com.via.himalaya.data.models.NavigatorTrek
import com.via.himalaya.data.models.Point
import com.via.himalaya.data.models.RawSensors
import com.via.himalaya.domain.repo.TrekRepository
import kotlinx.coroutines.CancellationException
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

/** A hike on a known trek, or a new trail recorded from Profile. */
enum class RecordingKind { HIKE, TRAIL }

/** The trek id a recorded trail is saved and uploaded under. */
const val TRAIL_TREK_ID = "recorded"

/** The hike being recorded, as the screens and the notification see it. */
data class HikeRecording(
    val trekId: String,
    val trekName: String,
    val navigatorTrekId: String,
    val lastLocation: Loc? = null,
    /** The way in's distance (start to finish, or to the goal); 0 when unknown. */
    val routeKm: Double = 0.0,
    /** How far along it the hiker has got; only goes forward. A trail: distance walked. */
    val doneKm: Double = 0.0,
    /** The last fix was over 200 m from the route. */
    val offTrail: Boolean = false,
    val kind: RecordingKind = RecordingKind.HIKE,
    /** Epoch milliseconds. */
    val startedAt: Long = 0L,
    /** A trail: when the last fix came, epoch milliseconds. */
    val lastFixAt: Long? = null,
    /** A trail: the phone is still and the GPS is off until it moves. */
    val paused: Boolean = false,
    /** A trail: the GPS has no fix (a gorge, location turned off). */
    val noSignal: Boolean = false,
)

/**
 * Keeps the platform alive while a hike records: on Android, a foreground
 * service of type location. Recording itself is [HikeRecorder]'s.
 */
interface HikeKeepAlive {
    fun start(trekName: String)

    /** The recording is working: push the watchdog on (Android's 5-minute alarm). */
    fun alive(kind: RecordingKind) {}

    /** The recording ended normally: the watchdog stands down. */
    fun stopped() {}
}

/**
 * Records a hike, app-wide. It used to live in the trek screen's ViewModel, so
 * it stopped when the screen went away (leaving the trek, Android reclaiming the
 * app in the background), and opening the app again started a new hike: the
 * many hikes of one to six points (HANDOFF, navigator analysis). Owned here, the
 * screen only shows it, and [HikeKeepAlive] keeps the process running with the
 * screen off.
 *
 * It also records a new trail ([startTrail]): not tied to a trek, a fix every
 * 5 seconds while moving, the GPS off while the phone is still. Hikes and
 * trails share the one-at-a-time rule. Every step and mishap of either goes to
 * [journal].
 */
class HikeRecorder(
    private val trekRepository: TrekRepository,
    private val locationEmitter: LocationEmitter,
    private val sensorListener: SensorListener,
    private val keepAlive: HikeKeepAlive,
    private val journal: RecordingJournal = RecordingJournal.None,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _recording = MutableStateFlow<HikeRecording?>(null)
    val recording: StateFlow<HikeRecording?> = _recording.asStateFlow()

    private val _trail = MutableStateFlow<List<Loc>>(emptyList())
    /** A trail recording's line so far, with what a resumed trail had before; empty for hikes. */
    val trail: StateFlow<List<Loc>> = _trail.asStateFlow()

    private var locationJob: Job? = null
    private var lastAliveAt = 0L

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
            routeKm = if (progress.isUsable) routeKm else 0.0,
            startedAt = now,
        )
        if (!_recording.compareAndSet(null, started)) return false

        sensorListener.startListening()
        keepAlive.start(trekName)
        began(navigatorTrek, started, resumedFrom = null)
        locationJob = scope.launch { record(navigatorTrek, progress) }
        return true
    }

    /**
     * Starts recording a new trail for [user], or carries on [resume] (a trail
     * the app lost when it died) under the same id. False if anything records.
     */
    fun startTrail(user: String, resume: ActiveRecording? = null): Boolean {
        val now = Clock.System.now().toEpochMilliseconds()
        val id = resume?.navigatorTrekId ?: "$user/$now"
        val navigatorTrek = NavigatorTrek(id = id, trekId = TRAIL_TREK_ID, user = resume?.user ?: user)
        val started = HikeRecording(
            TRAIL_TREK_ID, TRAIL_NAME, id,
            doneKm = resume?.doneKm ?: 0.0,
            kind = RecordingKind.TRAIL,
            startedAt = resume?.startedAt ?: now,
        )
        if (!_recording.compareAndSet(null, started)) return false

        _trail.value = emptyList()
        sensorListener.startPressureOnly()
        keepAlive.start(TRAIL_NAME)
        began(navigatorTrek, started, resumedFrom = resume)
        // A resumed trail is already on the phone: saving it again would replace
        // its points with none. New points are appended to it.
        locationJob = scope.launch {
            if (resume != null) launch { restoreLine(id, before = now) }
            recordTrail(navigatorTrek, fresh = resume == null)
        }
        return true
    }

    /**
     * Puts the line a resumed trail had [before] it was lost back in front of
     * what is drawn since. Beside the recording, which neither waits for it nor
     * fails with it: only the drawing is at stake, the points are saved.
     */
    private suspend fun restoreLine(id: String, before: Long) {
        val earlier = try {
            withContext(Dispatchers.IO) { trekRepository.recordedTrailPoints(id) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            println("HikeRecorder: could not restore the line of $id: ${e.message}")
            return
        }
        val line = earlier
            .filter { it.t < before && (it.acc ?: 0.0) <= MAX_ACCURACY_M }
            .map { Loc(lat = it.lat, lon = it.lon, altitude = it.alt, accH = it.acc, accV = null, speed = null, bearing = null) }
        if (_recording.value?.navigatorTrekId == id) _trail.update { line + it }
    }

    private fun began(navigatorTrek: NavigatorTrek, started: HikeRecording, resumedFrom: ActiveRecording?) {
        val now = Clock.System.now().toEpochMilliseconds()
        lastAliveAt = now
        journal.begin(
            ActiveRecording(
                navigatorTrekId = navigatorTrek.id,
                trekId = started.trekId,
                trekName = started.trekName,
                user = navigatorTrek.user,
                kind = started.kind,
                startedAt = started.startedAt,
                lastAliveAt = now,
                doneKm = started.doneKm,
            )
        )
        if (resumedFrom != null) {
            journal.event(
                "resumed_after_loss", started.kind,
                mapOf("gap_min" to ((now - resumedFrom.lastAliveAt) / 60_000).toString(), "km" to km(started.doneKm))
            )
        } else {
            journal.event("start", started.kind, if (started.kind == RecordingKind.HIKE) mapOf("trek_id" to started.trekId) else emptyMap())
        }
        keepAlive.alive(started.kind)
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
        var batteryLogged = false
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
                val point = point(location)
                pending += point
                batteryLogged = checkBattery(point, RecordingKind.HIKE, batteryLogged)
                if (pending.size >= POINTS_PER_WRITE) write()
                aliveIfDue()
            }
        } finally {
            write()
        }
    }

    /**
     * One trail recording, until cancelled. Like [record], but every fix is kept
     * (the trail is what is being drawn), the distance is the sum of the steps
     * between accurate fixes, and the GPS pauses while the phone is still.
     */
    private suspend fun recordTrail(navigatorTrek: NavigatorTrek, fresh: Boolean) {
        val pending = mutableListOf<Point>()
        suspend fun write() {
            if (pending.isEmpty()) return
            val batch = pending.toList()
            pending.clear()
            withContext(NonCancellable + Dispatchers.IO) {
                trekRepository.updateNavigatorTrek(navigatorTrek, batch)
            }
        }
        var counted: Loc? = null
        var pausedAt: Long? = null
        var signalLostAt: Long? = null
        var batteryLogged = false
        try {
            if (fresh) trekRepository.saveNavigatorTrek(navigatorTrek)
            locationEmitter.getTrailLocationStream().collect { update ->
                val now = Clock.System.now().toEpochMilliseconds()
                when (update) {
                    is TrailUpdate.Fix -> {
                        val location = update.location
                        var addKm = 0.0
                        if ((location.accH ?: 0.0) <= MAX_ACCURACY_M) {
                            val previous = counted
                            if (previous == null) {
                                counted = location
                            } else {
                                val step = distanceM(previous.lat, previous.lon, location.lat, location.lon)
                                if (step >= MIN_STEP_M) {
                                    addKm = step / 1000
                                    counted = location
                                }
                            }
                            _trail.update { it + location }
                        }
                        _recording.update {
                            it?.copy(lastLocation = location, lastFixAt = now, doneKm = it.doneKm + addKm)
                        }
                        val point = point(location)
                        pending += point
                        batteryLogged = checkBattery(point, RecordingKind.TRAIL, batteryLogged)
                        if (pending.size >= TRAIL_POINTS_PER_WRITE) write()
                        aliveIfDue()
                    }
                    TrailUpdate.Still -> {
                        pausedAt = now
                        _recording.update { it?.copy(paused = true) }
                        write()
                        journal.event("paused_still", RecordingKind.TRAIL)
                        alive(now)
                    }
                    is TrailUpdate.Moving -> {
                        val minutes = pausedAt?.let { (now - it) / 60_000 }
                        pausedAt = null
                        _recording.update { it?.copy(paused = false) }
                        journal.event(
                            "resumed_moving", RecordingKind.TRAIL,
                            mapOf("cause" to update.cause, "paused_min" to (minutes?.toString() ?: ""))
                        )
                    }
                    is TrailUpdate.Signal -> if (!update.available) {
                        if (signalLostAt == null) signalLostAt = now
                        _recording.update { it?.copy(noSignal = true) }
                    } else {
                        logGpsGap(signalLostAt, now, ongoing = false)
                        signalLostAt = null
                        _recording.update { it?.copy(noSignal = false) }
                    }
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            journal.event(
                "recorder_error", RecordingKind.TRAIL,
                mapOf("error" to (e::class.simpleName ?: "unknown"), "message" to e.message.orEmpty())
            )
            scope.launch { stop("error") }
        } finally {
            logGpsGap(signalLostAt, Clock.System.now().toEpochMilliseconds(), ongoing = true)
            write()
        }
    }

    private fun logGpsGap(lostAt: Long?, now: Long, ongoing: Boolean) {
        val minutes = (now - (lostAt ?: return)) / 60_000
        if (minutes < GPS_GAP_MIN) return
        journal.event(
            "gps_gap", RecordingKind.TRAIL,
            mapOf("minutes" to minutes.toString(), "ongoing" to ongoing.toString())
        )
    }

    /** True once the low-battery event has gone, so it goes once a recording. */
    private fun checkBattery(point: Point, kind: RecordingKind, logged: Boolean): Boolean {
        val battery = point.battery ?: return logged
        if (logged || battery > LOW_BATTERY) return logged
        journal.event("battery_low", kind, mapOf("battery" to battery.toString()))
        return true
    }

    private fun aliveIfDue() {
        val now = Clock.System.now().toEpochMilliseconds()
        if (now - lastAliveAt >= ALIVE_EVERY_MS) alive(now)
    }

    private fun alive(now: Long) {
        val current = _recording.value ?: return
        lastAliveAt = now
        journal.alive(now, current.doneKm)
        keepAlive.alive(current.kind)
    }

    /**
     * The watchdog's alarm, with the recording still running: the CPU may have
     * slept, so the location stream gets to look again, and the watchdog is
     * pushed on. A no-op when nothing records.
     */
    fun tick() {
        if (_recording.value == null) return
        locationEmitter.onWakeTick()
        alive(Clock.System.now().toEpochMilliseconds())
    }

    /**
     * Stops the hike; what is pending is written. A no-op when nothing records.
     * [by] says who stopped it, for the log: user | notification | error | ...
     */
    fun stop(by: String = "user") {
        val current = _recording.value ?: return
        locationJob?.cancel()
        locationJob = null
        sensorListener.stopListening()
        _recording.value = null
        keepAlive.stopped()
        val now = Clock.System.now().toEpochMilliseconds()
        journal.event(
            "stop", current.kind,
            mapOf(
                "by" to by,
                "km" to km(current.doneKm),
                "minutes" to ((now - current.startedAt) / 60_000).toString(),
            )
        )
        journal.end()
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

/** The name a trail recording shows under, in the notification and the messages. */
const val TRAIL_NAME = "New trail"

/** Fixes held in memory before one write to the phone's database. */
private const val POINTS_PER_WRITE = 6

/**
 * The same for a trail: a fix every 5 seconds makes a long day's row big, and
 * each write rewrites the whole row, so fewer, larger writes. A process killed
 * mid-trail loses at most these (about 2.5 minutes of walking).
 */
private const val TRAIL_POINTS_PER_WRITE = 30

/** A trail fix worse than this is kept but neither drawn nor counted in the distance. */
private const val MAX_ACCURACY_M = 30.0

/** Steps shorter than this are GPS jitter, not walking: not counted in the distance. */
private const val MIN_STEP_M = 5.0

/** How often the recorder notes it is still working, for the log and the watchdog. */
private const val ALIVE_EVERY_MS = 60_000L

/** Battery percentage at or below which battery_low is logged, once a recording. */
private const val LOW_BATTERY = 15

/** GPS losses shorter than this (minutes) are normal under trees and not logged. */
private const val GPS_GAP_MIN = 2L
