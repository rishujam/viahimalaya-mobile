package com.via.himalaya.domain

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.Location
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.Priority
import com.via.himalaya.data.models.Loc
import com.via.himalaya.domain.model.LocationResponse
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

class AndroidLocationEmitter(
    private val context: Context
) : LocationEmitter {

    private val fusedLocationClient: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(context)

    private val settingsClient = LocationServices.getSettingsClient(context)

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    /** The running trail stream's re-check, for [onWakeTick]; null when none runs. */
    @Volatile
    private var trailWake: (() -> Unit)? = null

    companion object {
        private const val TAG = "AndroidLocationEmitter"
    }

    /**
     * Get a single fresh location update.
     * This requests a new location from GPS, not the cached last location.
     * Checks location settings before requesting.
     */
    @SuppressLint("MissingPermission")
    override fun getLocation(
        locationCallback: (LocationResponse) -> Unit
    ) {
        val locationRequest = LocationRequest.Builder(
            Priority.PRIORITY_HIGH_ACCURACY,
            0L // Get location immediately
        ).apply {
            setMaxUpdates(1) // Only get one update
            setWaitForAccurateLocation(true) // Wait for accurate location
        }.build()

        // Check location settings first
        val settingsRequest = LocationSettingsRequest.Builder()
            .addLocationRequest(locationRequest)
            .build()

        settingsClient.checkLocationSettings(settingsRequest)
            .addOnSuccessListener {
                Log.d(TAG, "Location settings satisfied, requesting fresh location")
                val callback = object : LocationCallback() {
                    override fun onLocationResult(locationResult: LocationResult) {
                        val location = locationResult.lastLocation
                        if (location != null) {
                            locationCallback(LocationResponse.Location(location.toLoc()))
                            Log.d(
                                TAG,
                                "Fresh location received: ${location.latitude}, ${location.longitude}"
                            )
                        } else {
                            Log.w(TAG, "Location result was null")
                            locationCallback(LocationResponse.ErrorFetchingLocation("Location result was null"))
                        }
                        // Remove location updates after receiving one location
                        fusedLocationClient.removeLocationUpdates(this)
                    }
                }
                fusedLocationClient.requestLocationUpdates(
                    locationRequest,
                    callback,
                    Looper.getMainLooper()
                )
            }
            .addOnFailureListener { exception ->
                if (exception is ResolvableApiException) {
                    Log.e(
                        TAG,
                        "Location settings not satisfied. User needs to enable location.",
                        exception
                    )
                    locationCallback(LocationResponse.SettingDisabled(exception))
                } else {
                    Log.e(TAG, "Failed to check location settings", exception)
                }
            }
    }

    /**
     * Get continuous location updates stream.
     * Use this when trek tracking is active.
     * Checks location settings before starting the stream.
     */
    @SuppressLint("MissingPermission")
    override fun getLiveLocationStream(): Flow<Loc> = callbackFlow {
        val locationRequest = LocationRequest.Builder(
            Priority.PRIORITY_HIGH_ACCURACY,
            10000L // Update interval: 10 seconds
        ).apply {
            setMinUpdateIntervalMillis(5000L) // Fastest update interval: 5 seconds
            // Nothing new until the trekker has moved 10 m: at a lunch stop or in a
            // lodge this used to deliver - and store - a fix every 5-10 seconds
            // (75% of the recorded ABC points had speed 0, HANDOFF 53 item 13).
            setMinUpdateDistanceMeters(MIN_MOVE_M)
            setWaitForAccurateLocation(false)
        }.build()

        // Check location settings first
        val settingsRequest = LocationSettingsRequest.Builder()
            .addLocationRequest(locationRequest)
            .build()

        try {
            // Use await() to check settings synchronously in the coroutine
            Log.d(TAG, "Location settings satisfied, starting live location stream")
            val locationCallback = object : LocationCallback() {
                override fun onLocationResult(locationResult: LocationResult) {
                    locationResult.lastLocation?.let { location ->
                        Log.d(
                            TAG,
                            "Live location update: ${location.latitude}, ${location.longitude}"
                        )
                        trySend(location.toLoc())
                    }
                }
            }
            settingsClient.checkLocationSettings(settingsRequest)
                .addOnSuccessListener {
                    fusedLocationClient.requestLocationUpdates(
                        locationRequest,
                        locationCallback,
                        Looper.getMainLooper()
                    )
                }
                .addOnFailureListener {
                    println("Location Settings disabled")
                }
            awaitClose {
                Log.d(TAG, "Stopping live location stream")
                fusedLocationClient.removeLocationUpdates(locationCallback)
            }
        } catch (exception: Exception) {
            if (exception is ResolvableApiException) {
                Log.e(TAG, "Location settings not satisfied for live stream", exception)
            } else {
                Log.e(TAG, "Failed to start live location stream", exception)
                close(exception)
            }
        }
    }

    /**
     * The trail recorder's stream. While moving: a high-accuracy fix every 5 s,
     * every one delivered (the recorder drops jitter itself), so each fix also
     * wakes the check below. When every fix for 2 minutes stayed within 25 m
     * (or none came), the GPS goes off and the phone's significant-motion sensor
     * (a wake-up sensor, no permission) turns it back on at the first steps. A
     * phone without that sensor never pauses. As a fallback, the recorder's
     * alarm ([onWakeTick]) turns it on for a look after 30 minutes paused.
     *
     * Decisions run on events only (a fix, the motion sensor, the alarm), never
     * on a timer: with the screen off the CPU sleeps and timers stall.
     */
    @SuppressLint("MissingPermission")
    override fun getTrailLocationStream(): Flow<TrailUpdate> = callbackFlow {
        val lock = Any()
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, TRAIL_INTERVAL_MS)
            .setMinUpdateIntervalMillis(TRAIL_INTERVAL_MS)
            .setWaitForAccurateLocation(false)
            .build()
        val still = StillDetector()
        val motion: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
        var gpsOn = false
        var pausedAt = 0L
        var closed = false
        lateinit var callback: LocationCallback
        lateinit var trigger: TriggerEventListener

        fun startGps(now: Long) {
            if (gpsOn) return
            fusedLocationClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
            gpsOn = true
            still.reset(now)
        }

        fun resume(now: Long, cause: String) {
            motion?.let { sensorManager.cancelTriggerSensor(trigger, it) }
            startGps(now)
            trySend(TrailUpdate.Moving(cause))
        }

        fun pause(now: Long) {
            val sensor = motion ?: return
            if (!sensorManager.requestTriggerSensor(trigger, sensor)) return  // stay on
            fusedLocationClient.removeLocationUpdates(callback)
            gpsOn = false
            pausedAt = now
            trySend(TrailUpdate.Still)
        }

        fun checkStill(now: Long) {
            if (gpsOn && still.isStill(now)) pause(now)
        }

        callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                synchronized(lock) {
                    if (closed) return
                    val now = SystemClock.elapsedRealtime()
                    result.locations.forEach { location ->
                        still.onFix(location.latitude, location.longitude, now)
                        trySend(TrailUpdate.Fix(location.toLoc()))
                    }
                    checkStill(now)
                }
            }

            override fun onLocationAvailability(availability: LocationAvailability) {
                trySend(TrailUpdate.Signal(availability.isLocationAvailable))
            }
        }

        trigger = object : TriggerEventListener() {
            override fun onTrigger(event: TriggerEvent?) {
                synchronized(lock) {
                    if (!closed && !gpsOn) resume(SystemClock.elapsedRealtime(), "motion")
                }
            }
        }

        trailWake = {
            synchronized(lock) {
                if (!closed) {
                    val now = SystemClock.elapsedRealtime()
                    if (gpsOn) checkStill(now)
                    else if (now - pausedAt >= TRAIL_RECHECK_MS) resume(now, "check")
                }
            }
        }

        synchronized(lock) { startGps(SystemClock.elapsedRealtime()) }

        awaitClose {
            synchronized(lock) {
                closed = true
                trailWake = null
                fusedLocationClient.removeLocationUpdates(callback)
                motion?.let { sensorManager.cancelTriggerSensor(trigger, it) }
            }
        }
    }

    override fun onWakeTick() {
        trailWake?.invoke()
    }

    private fun Location.toLoc(): Loc {
        val accV = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (hasVerticalAccuracy()) verticalAccuracyMeters.toDouble()
            else null
        } else null
        return Loc(
            lat = latitude,
            lon = longitude,
            altitude = if (hasAltitude()) altitude else null,
            accH = if (hasAccuracy()) accuracy.toDouble() else null,
            accV = accV,
            speed = if (hasSpeed()) speed.toDouble() else null,
            bearing = if (hasBearing()) bearing.toDouble() else null
        )
    }
}

/** The live stream skips fixes until the user has moved this far. */
private const val MIN_MOVE_M = 10f

/** The trail recorder's fix interval while moving. */
private const val TRAIL_INTERVAL_MS = 5_000L

/** Paused this long, the recorder's alarm turns the GPS on for a look. */
private const val TRAIL_RECHECK_MS = 30 * 60_000L
