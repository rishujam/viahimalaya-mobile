package com.via.himalaya.domain

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * How far along a route the hiker is, for the recording notification's bar.
 *
 * [line] is the way in, [lon, lat] in walking order: start to finish on a one-way
 * trek, start to goal on an out-and-back. [routeKm] is the distance the trek
 * screen shows for it; positions are measured on the line and scaled to it, so
 * the bar ends on the same figure.
 *
 * Progress only goes forward (GPS jumps do not slide it back), and only from fixes
 * on the trail. Near the end it completes, and stays complete on the way back.
 */
class RouteProgress(private val line: List<List<Double>>, private val routeKm: Double) {

    data class Reading(val doneKm: Double, val offTrail: Boolean)

    private val usable = line.size >= 2 && routeKm > 0
    private val mPerDegLat = 111_320.0
    private val mPerDegLon = if (usable) mPerDegLat * cos(line[0][1] * PI / 180) else mPerDegLat

    /** Metres along [line] at each vertex. */
    private val alongM: DoubleArray = DoubleArray(line.size).also { a ->
        for (i in 1 until line.size) a[i] = a[i - 1] + dist(line[i - 1], line[i])
    }
    private val totalM = alongM.lastOrNull() ?: 0.0

    private var bestM = 0.0
    private var done = false

    val isUsable: Boolean get() = usable

    /** Takes one GPS fix; null when the route cannot be measured. */
    fun update(lon: Double, lat: Double): Reading? {
        if (!usable || totalM <= 0) return null
        if (done) return Reading(routeKm, offTrail = false)

        // Look ahead of the progress first: a switchback passing close to a later
        // stretch of trail must not jump the bar forward.
        val ahead = nearest(lon, lat, bestM - BACK_M, bestM + AHEAD_M)
        val hit = ahead?.takeIf { it.second <= OFF_TRAIL_M } ?: nearest(lon, lat, 0.0, totalM)
        ?: return Reading(km(), offTrail = true)

        val (atM, offM) = hit
        if (offM > OFF_TRAIL_M) return Reading(km(), offTrail = true)
        bestM = max(bestM, atM)
        if (totalM - bestM <= FINISH_M) {
            done = true
            return Reading(routeKm, offTrail = false)
        }
        return Reading(km(), offTrail = false)
    }

    private fun km() = min(routeKm, bestM / totalM * routeKm)

    /** The nearest point of [line] between [fromM] and [toM]: (metres along, metres off). */
    private fun nearest(lon: Double, lat: Double, fromM: Double, toM: Double): Pair<Double, Double>? {
        var best: Pair<Double, Double>? = null
        for (i in 0 until line.size - 1) {
            if (alongM[i + 1] < fromM || alongM[i] > toM) continue
            val ax = (line[i][0] - lon) * mPerDegLon
            val ay = (line[i][1] - lat) * mPerDegLat
            val bx = (line[i + 1][0] - lon) * mPerDegLon
            val by = (line[i + 1][1] - lat) * mPerDegLat
            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
            val px = ax + t * dx
            val py = ay + t * dy
            val off = sqrt(px * px + py * py)
            if (best == null || off < best.second) {
                best = (alongM[i] + t * (alongM[i + 1] - alongM[i])) to off
            }
        }
        return best
    }

    private fun dist(a: List<Double>, b: List<Double>): Double {
        val dx = (b[0] - a[0]) * mPerDegLon
        val dy = (b[1] - a[1]) * mPerDegLat
        return sqrt(dx * dx + dy * dy)
    }

    private companion object {
        /** Further than this from the line, a fix is off the trail and moves nothing. */
        const val OFF_TRAIL_M = 200.0
        /** This close to the end, the trek is complete. */
        const val FINISH_M = 100.0
        const val BACK_M = 300.0
        const val AHEAD_M = 1_500.0
    }
}
