package com.via.himalaya.domain

import com.via.himalaya.data.models.Loc
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What the trail recorder's location stream reports: fixes, and the GPS being
 * switched off while the phone lies still and back on when it moves.
 */
sealed interface TrailUpdate {
    data class Fix(val location: Loc) : TrailUpdate

    /** The phone has not moved for a while: the GPS is off until it does. */
    data object Still : TrailUpdate

    /** The GPS is on again. cause = motion (the phone moved) | check (the periodic look). */
    data class Moving(val cause: String) : TrailUpdate

    /** The GPS lost (false) or found (true) its fix: a gorge, a cave, location turned off. */
    data class Signal(val available: Boolean) : TrailUpdate
}

/**
 * Decides the phone is standing still: every fix for [windowMs] stayed within
 * [radiusM] of the first one. No fix at all for [windowMs] counts as still too
 * (sitting in a lodge with no sky); the motion sensor wakes the GPS again.
 * Times are a monotonic clock in milliseconds.
 */
class StillDetector(
    private val radiusM: Double = 25.0,
    private val windowMs: Long = 120_000,
) {
    private var anchorLat = 0.0
    private var anchorLon = 0.0
    private var hasAnchor = false
    private var anchorAt = 0L

    fun reset(now: Long) {
        hasAnchor = false
        anchorAt = now
    }

    fun onFix(lat: Double, lon: Double, now: Long) {
        if (!hasAnchor || distanceM(anchorLat, anchorLon, lat, lon) > radiusM) {
            anchorLat = lat
            anchorLon = lon
            anchorAt = now
            hasAnchor = true
        }
    }

    fun isStill(now: Long): Boolean = now - anchorAt >= windowMs
}

/** Great-circle distance in metres. */
fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val toRad = PI / 180.0
    val dLat = (lat2 - lat1) * toRad
    val dLon = (lon2 - lon1) * toRad
    val a = sin(dLat / 2) * sin(dLat / 2) +
        cos(lat1 * toRad) * cos(lat2 * toRad) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * 6_371_000.0 * asin(sqrt(a.coerceIn(0.0, 1.0)))
}

/**
 * A trail's length in km, counted as the recorder counts it: only fixes within
 * [maxAccuracyM], and only steps of at least [minStepM] (shorter ones are GPS
 * jitter while standing).
 */
fun trailKm(
    points: List<com.via.himalaya.data.models.TrailPoint>,
    maxAccuracyM: Double = 30.0,
    minStepM: Double = 5.0,
): Double {
    var total = 0.0
    var counted: com.via.himalaya.data.models.TrailPoint? = null
    for (point in points) {
        if ((point.acc ?: 0.0) > maxAccuracyM) continue
        val previous = counted
        if (previous == null) {
            counted = point
            continue
        }
        val step = distanceM(previous.lat, previous.lon, point.lat, point.lon)
        if (step >= minStepM) {
            total += step
            counted = point
        }
    }
    return total / 1000
}
