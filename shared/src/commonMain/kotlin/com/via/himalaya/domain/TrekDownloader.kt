package com.via.himalaya.domain

import com.via.himalaya.domain.repo.TrekRepository
import com.via.himalaya.util.Constants
import com.via.himalaya.util.Result
import com.via.himalaya.util.downloadFailureReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.Clock

/**
 * One run of the Download button, on both platforms: fetch the trek, download it
 * (routes, map style, tiles), log the outcome. Android's TrekDownloadService wraps
 * it in a foreground service and a progress notification; iOS in a background task.
 *
 * The [DownloadGate] stays with the caller on Android: the service claims it on
 * the main thread where its starts arrive, and gives it back in the same step as
 * stopping, so it cannot be claimed and stopped by two runs. [runExclusive] is the
 * whole thing for a caller with no such constraint (iOS).
 */
class TrekDownloader(
    private val trekRepository: TrekRepository,
    private val tracker: Tracker,
    private val downloadGate: DownloadGate
) {
    sealed class Outcome {
        data object Done : Outcome()
        /** [message] is the user-facing reason, as on Android's notification. */
        data class Failed(val message: String) : Outcome()
        /** Another download held the gate: nothing was done. */
        data object Busy : Outcome()
    }

    private val _progress = MutableStateFlow<Int?>(null)

    /** The running download's percent (0-100), or null when none runs. */
    val progress: StateFlow<Int?> = _progress.asStateFlow()

    /**
     * Downloads [trekId]; [onProgress] gets 0-100. Does not touch the gate.
     * A cancellation is logged and rethrown: a stop, not a failure.
     */
    suspend fun download(trekId: String, onProgress: (Int) -> Unit = {}): Outcome {
        val startedAt = Clock.System.now().toEpochMilliseconds()
        _progress.value = 0
        try {
            val trekResult = trekRepository.getTrek(trekId)
            val trek = (trekResult as? Result.Success)?.data
            if (trek == null) {
                trackFailed(trekId, "Error fetching trek details: ${trekResult.message}")
                return Outcome.Failed("Failed to fetch trek details")
            }
            val result = trekRepository.downloadTrekOffline(trek) { progress ->
                val percent = (progress * 100).toInt()
                _progress.value = percent
                onProgress(percent)
            }
            return if (result is Result.Success) {
                tracker.track(
                    Constants.Events.DOWNLOAD_COMPLETE,
                    mapOf(
                        "trek_id" to trekId,
                        "seconds" to ((Clock.System.now().toEpochMilliseconds() - startedAt) / 1000).toString()
                    )
                )
                Outcome.Done
            } else {
                trackFailed(trekId, result.message)
                Outcome.Failed("Download failed: ${result.message ?: "please try again"}")
            }
        } catch (e: CancellationException) {
            tracker.track(Constants.Events.DOWNLOAD_CANCELLED, mapOf("trek_id" to trekId))
            throw e
        } catch (e: Exception) {
            trackFailed(trekId, e.message)
            return Outcome.Failed("Download failed: ${e.message}")
        } finally {
            _progress.value = null
        }
    }

    /** Claims the gate, downloads, gives the gate back however it ends. */
    suspend fun runExclusive(trekId: String, onProgress: (Int) -> Unit = {}): Outcome {
        if (!downloadGate.tryClaim(trekId)) return Outcome.Busy
        try {
            return download(trekId, onProgress)
        } finally {
            downloadGate.release(trekId)
        }
    }

    /** [error] is the exact message; `reason` is its short code (no_network, timeout, map_tiles...). */
    private fun trackFailed(trekId: String, error: String?) = tracker.track(
        Constants.Events.DOWNLOAD_FAILED,
        mapOf(
            "trek_id" to trekId,
            "reason" to downloadFailureReason(error),
            // Firebase caps a parameter value at 100 characters.
            "error" to (error ?: "unknown").take(100)
        )
    )
}
