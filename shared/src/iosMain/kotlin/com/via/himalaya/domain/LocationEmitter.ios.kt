package com.via.himalaya.domain

import com.via.himalaya.data.models.Loc
import com.via.himalaya.domain.model.LocationResponse
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import platform.CoreLocation.CLActivityTypeFitness
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.CoreLocation.kCLLocationAccuracyBest
import platform.CoreLocation.kCLLocationAccuracyHundredMeters
import platform.Foundation.NSError
import platform.Foundation.timeIntervalSinceNow
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/**
 * Android's AndroidLocationEmitter on Core Location. Asks for "while using the app"
 * permission itself the first time (iOS shows its own prompt, with the text from
 * Info.plist NSLocationWhenInUseUsageDescription); Android's screen asks instead.
 *
 * The live stream (hike recording only) carries on in the background.
 */
@OptIn(ExperimentalForeignApi::class)
class IosLocationEmitter : LocationEmitter {

    /** One-shot requests in flight: Core Location keeps only weak delegates. */
    private val pending = mutableSetOf<OneShot>()

    /** Live streams running (manager, delegate), for the same reason. */
    private val live = mutableSetOf<Pair<CLLocationManager, NSObject>>()

    override fun getLocation(locationCallback: (LocationResponse) -> Unit) {
        dispatch_async(dispatch_get_main_queue()) {
            if (!CLLocationManager.locationServicesEnabled()) {
                locationCallback(LocationResponse.SettingDisabled(Exception("Location Services are off")))
                return@dispatch_async
            }
            val request = OneShot { response, done ->
                pending.remove(done)
                locationCallback(response)
            }
            pending += request
            request.start()
        }
    }

    override fun getLiveLocationStream(): Flow<Loc> = callbackFlow {
        val manager = CLLocationManager()
        val delegate = object : NSObject(), CLLocationManagerDelegateProtocol {
            override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
                didUpdateLocations.filterIsInstance<CLLocation>().forEach { trySend(it.toLoc()) }
            }

            override fun locationManager(manager: CLLocationManager, didFailWithError: NSError) {
                println("IosLocationEmitter: live location error ${didFailWithError.localizedDescription}")
            }

            override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) {
                if (manager.isAuthorized()) manager.startUpdatingLocation()
            }
        }
        manager.delegate = delegate
        manager.desiredAccuracy = kCLLocationAccuracyBest
        // Nothing new until the trekker has moved 10 m, as on Android (MIN_MOVE_M).
        manager.distanceFilter = MIN_MOVE_M
        // Only hike recording uses this stream, so it keeps going with the screen
        // off (Info.plist UIBackgroundModes: location), as Android's foreground
        // service does. Started from the open app, "while using" permission is
        // enough; iOS shows its blue location pill meanwhile.
        manager.activityType = CLActivityTypeFitness
        manager.pausesLocationUpdatesAutomatically = false
        manager.allowsBackgroundLocationUpdates = true
        manager.showsBackgroundLocationIndicator = true
        if (manager.authorizationStatus == kCLAuthorizationStatusNotDetermined) {
            manager.requestWhenInUseAuthorization()
        } else {
            manager.startUpdatingLocation()
        }
        // Core Location holds its delegate weakly: this set keeps it (and the
        // manager) alive while the stream runs. Held only by locals, Kotlin's
        // collector freed it after the first fix and the hike got no more points.
        val held = manager to delegate
        live += held
        awaitClose {
            manager.stopUpdatingLocation()
            manager.delegate = null
            live -= held
        }
    }.flowOn(Dispatchers.Main)

    /** One fix, asking for permission first if it has never been asked. */
    private class OneShot(
        private val finish: (LocationResponse, OneShot) -> Unit
    ) : NSObject(), CLLocationManagerDelegateProtocol {
        private val manager = CLLocationManager()
        private var finished = false

        fun start() {
            manager.delegate = this
            // The callers only check the trek's area and centre the map: a fix good
            // to ~100 m is plenty. Asking for the best one made iOS wait for GPS,
            // which put the "not in the trekking area" prompt seconds late.
            manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
            when {
                manager.authorizationStatus == kCLAuthorizationStatusNotDetermined ->
                    manager.requestWhenInUseAuthorization()
                manager.isAuthorized() -> fix()
                else -> done(LocationResponse.SettingDisabled(Exception("Location permission not granted")))
            }
        }

        override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) {
            when {
                manager.authorizationStatus == kCLAuthorizationStatusNotDetermined -> Unit
                manager.isAuthorized() -> fix()
                else -> done(LocationResponse.SettingDisabled(Exception("Location permission not granted")))
            }
        }

        /** The phone's last fix straight away when it is recent and good enough, else a new one. */
        private fun fix() {
            val cached = manager.location
            if (cached != null &&
                -cached.timestamp.timeIntervalSinceNow <= MAX_CACHED_AGE_S &&
                cached.horizontalAccuracy in 0.0..MAX_CACHED_ACCURACY_M
            ) {
                done(LocationResponse.Location(cached.toLoc()))
            } else {
                manager.requestLocation()
            }
        }

        override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
            val location = didUpdateLocations.filterIsInstance<CLLocation>().lastOrNull()
            done(
                if (location != null) LocationResponse.Location(location.toLoc())
                else LocationResponse.ErrorFetchingLocation("Location result was null")
            )
        }

        override fun locationManager(manager: CLLocationManager, didFailWithError: NSError) {
            done(LocationResponse.ErrorFetchingLocation(didFailWithError.localizedDescription))
        }

        private fun done(response: LocationResponse) {
            if (finished) return
            finished = true
            manager.delegate = null
            finish(response, this)
        }
    }
}

private const val MIN_MOVE_M = 10.0
/** A last fix younger and better than this is used as is for the one-shot. */
private const val MAX_CACHED_AGE_S = 120.0
private const val MAX_CACHED_ACCURACY_M = 100.0

private fun CLLocationManager.isAuthorized(): Boolean =
    authorizationStatus == kCLAuthorizationStatusAuthorizedWhenInUse ||
        authorizationStatus == kCLAuthorizationStatusAuthorizedAlways

@OptIn(ExperimentalForeignApi::class)
private fun CLLocation.toLoc(): Loc {
    val (lat, lon) = coordinate.useContents { latitude to longitude }
    return Loc(
        lat = lat,
        lon = lon,
        // Core Location marks an unknown value with a negative accuracy, speed or course.
        altitude = altitude.takeIf { verticalAccuracy >= 0 },
        accH = horizontalAccuracy.takeIf { it >= 0 },
        accV = verticalAccuracy.takeIf { it >= 0 },
        speed = speed.takeIf { it >= 0 },
        bearing = course.takeIf { it >= 0 }
    )
}
