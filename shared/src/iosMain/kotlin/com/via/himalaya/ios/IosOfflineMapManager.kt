package com.via.himalaya.ios

import com.via.himalaya.data.local.OfflineMapManager
import com.via.himalaya.util.Constants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.coroutines.resume

/**
 * What Swift does with Mapbox's offline API (MapboxMaps is a Swift-only SDK, so
 * Kotlin cannot call it directly). Every `onDone` gets null for success or the
 * error's text. Called on the main thread.
 */
interface MapboxOfflineBridge {
    fun loadStylePack(styleUri: String, onProgress: (Float) -> Unit, onDone: (String?) -> Unit): OfflineTask

    fun loadTileRegion(
        regionId: String,
        styleUri: String,
        minLng: Double, minLat: Double, maxLng: Double, maxLat: Double,
        minZoom: Int, maxZoom: Int,
        onProgress: (Float) -> Unit,
        onDone: (String?) -> Unit
    ): OfflineTask

    fun removeTileRegion(regionId: String, onDone: (String?) -> Unit)
    fun hasTileRegion(regionId: String, onDone: (Boolean) -> Unit)
    fun hasStylePack(styleUri: String, onDone: (Boolean) -> Unit)
    fun tileRegionSize(regionId: String, onDone: (Long) -> Unit)
}

/** A load in flight, so a cancelled coroutine can stop it. */
interface OfflineTask {
    fun cancel()
}

/**
 * Android's AndroidOfflineMapManager on iOS: the same regions (the trek's bounds
 * plus [BUFFER_DEGREES]) and zooms, through [MapboxOfflineBridge].
 */
class IosOfflineMapManager(private val bridge: MapboxOfflineBridge) : OfflineMapManager {

    override suspend fun downloadStylePack(styleUri: String, onProgress: (Float) -> Unit): Result<Boolean> =
        onMain {
            suspendCancellableCoroutine { cont ->
                val task = bridge.loadStylePack(styleUri, onProgress) { error ->
                    if (cont.isActive) cont.resume(outcome(error))
                }
                cont.invokeOnCancellation { task.cancel() }
            }
        }

    override suspend fun downloadTrekTiles(
        trekId: String,
        coordinatesJson: String,
        minZoom: Int,
        maxZoom: Int,
        onProgress: (Float) -> Unit
    ): Result<Boolean> {
        val box = boundsWithBuffer(coordinatesJson)
            ?: return Result.failure(Exception("Failed to calculate bounding box from coordinates"))
        return onMain {
            suspendCancellableCoroutine { cont ->
                val task = bridge.loadTileRegion(
                    trekId, Constants.Map.STYLE_URI,
                    box[0], box[1], box[2], box[3],
                    minZoom, maxZoom, onProgress
                ) { error -> if (cont.isActive) cont.resume(outcome(error)) }
                cont.invokeOnCancellation { task.cancel() }
            }
        }
    }

    override suspend fun removeTrekTiles(trekId: String): Result<Boolean> = onMain {
        suspendCancellableCoroutine { cont ->
            bridge.removeTileRegion(trekId) { error -> if (cont.isActive) cont.resume(outcome(error)) }
        }
    }

    override suspend fun isTrekDownloaded(trekId: String): Boolean = onMain {
        suspendCancellableCoroutine { cont ->
            bridge.hasTileRegion(trekId) { if (cont.isActive) cont.resume(it) }
        }
    }

    override suspend fun isStylePackDownloaded(styleUri: String): Boolean = onMain {
        suspendCancellableCoroutine { cont ->
            bridge.hasStylePack(styleUri) { if (cont.isActive) cont.resume(it) }
        }
    }

    override suspend fun getTrekTileSize(trekId: String): Long = onMain {
        suspendCancellableCoroutine { cont ->
            bridge.tileRegionSize(trekId) { if (cont.isActive) cont.resume(it) }
        }
    }

    private suspend fun <T> onMain(block: suspend () -> T): T = withContext(Dispatchers.Main) { block() }

    private fun outcome(error: String?): Result<Boolean> =
        if (error == null) Result.success(true) else Result.failure(Exception(error))

    /** [minLng, minLat, maxLng, maxLat] of a LineString or MultiLineString feature, plus the buffer. */
    private fun boundsWithBuffer(geoJson: String): List<Double>? = try {
        val geometry = Json.parseToJsonElement(geoJson).jsonObject["geometry"]!!.jsonObject
        val coordinates = geometry["coordinates"]!!.jsonArray
        val points = when (geometry["type"]?.jsonPrimitive?.content) {
            "LineString" -> coordinates.map { it.jsonArray }
            "MultiLineString" -> coordinates.flatMap { line -> line.jsonArray.map { it.jsonArray } }
            else -> emptyList()
        }.filter { it.size >= 2 }
        if (points.isEmpty()) null else {
            val lngs = points.map { it.coord(0) }
            val lats = points.map { it.coord(1) }
            listOf(
                lngs.min() - BUFFER_DEGREES, lats.min() - BUFFER_DEGREES,
                lngs.max() + BUFFER_DEGREES, lats.max() + BUFFER_DEGREES
            )
        }
    } catch (e: Exception) {
        println("IosOfflineMapManager: could not read the trek's bounds: ${e.message}")
        null
    }

    private fun JsonArray.coord(i: Int) = this[i].jsonPrimitive.content.toDouble()

    private companion object {
        /** About 220 m each side, as on Android: GPS drift and nearby landmarks. */
        const val BUFFER_DEGREES = 0.002
    }
}
