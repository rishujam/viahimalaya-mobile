package com.via.himalaya.data.models

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * One point of a kept trail: where, how high, when (epoch ms), how accurate.
 * The same names the server's trail API sends.
 */
@Serializable
data class TrailPoint(
    val lat: Double,
    val lon: Double,
    val alt: Double? = null,
    val t: Long,
    val acc: Double? = null,
) {
    companion object {
        fun from(point: Point) = TrailPoint(point.lat, point.lon, point.altGps, point.timestamp, point.accuracyH)
    }
}

/**
 * A recorded trail kept on the phone for "My trails": the user's own, from
 * this phone (kept when it uploads) or from the server (the trail API). Hikes
 * on known treks are never kept here; they leave the phone once uploaded.
 */
@Entity
data class RecordedTrail(
    @PrimaryKey val id: String,
    /** Epoch ms of the first and last point; 0 with no points. */
    val startedAt: Long,
    val endedAt: Long,
    val km: Double,
    /** Points held here (a long trail from the server comes thinned). */
    val pointCount: Int,
    /** Points the server had when last checked; 0 = not known yet. */
    val serverPoints: Int = 0,
    val points: List<TrailPoint>,
)

/** A row of the "My trails" list, without the line. */
data class RecordedTrailSummary(
    val id: String,
    val startedAt: Long,
    val endedAt: Long,
    val km: Double,
    val pointCount: Int,
    val serverPoints: Int,
)

/** The trail API's list item. Times are null for a trail with no points. */
@Serializable
data class TrailSummaryDto(
    val id: String,
    val startedAt: Long? = null,
    val endedAt: Long? = null,
    val points: Int = 0,
)

@Serializable
data class TrailLineDto(
    val id: String,
    val points: List<TrailPoint> = emptyList(),
)
