package com.via.himalaya.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

/**
 * One trek download at a time, across the whole app.
 *
 * Three things download a trek: the Download button (TrekDownloadService), the
 * background upgrade job, and opening a downloaded trek whose files changed. Run
 * together they fetch the same map style pack, and Mapbox cancels one load when
 * another with the same id starts ("Group load with same identifier started").
 * Every path takes this gate first.
 *
 * [current] is the trek holding it, or null; the trek screen disables Download
 * while it is set.
 */
class DownloadGate {

    private val _current = MutableStateFlow<String?>(null)
    val current: StateFlow<String?> = _current.asStateFlow()

    /** Takes the gate for [trekId] if no download holds it. Atomic: a double tap claims once. */
    fun tryClaim(trekId: String): Boolean = _current.compareAndSet(null, trekId)

    /** Gives the gate back; a no-op unless [trekId] holds it. */
    fun release(trekId: String) {
        _current.compareAndSet(trekId, null)
    }

    /** Waits for the gate, runs [block] holding it, and gives it back however [block] ends. */
    suspend fun <T> runExclusive(trekId: String, block: suspend () -> T): T {
        while (!tryClaim(trekId)) {
            _current.first { it == null }
        }
        try {
            return block()
        } finally {
            release(trekId)
        }
    }
}
