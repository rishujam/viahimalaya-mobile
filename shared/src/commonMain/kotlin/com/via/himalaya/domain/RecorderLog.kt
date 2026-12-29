package com.via.himalaya.domain

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.via.himalaya.util.Constants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A hike or a trail recording that is (or was, until the app died) running. */
@Serializable
data class ActiveRecording(
    val navigatorTrekId: String,
    val trekId: String,
    val trekName: String,
    val user: String,
    val kind: RecordingKind,
    /** Epoch milliseconds. */
    val startedAt: Long,
    /** The last time the recorder was seen working, epoch milliseconds. */
    val lastAliveAt: Long,
    val doneKm: Double = 0.0,
    /** The app died while it ran; a trail can still be resumed. */
    val lost: Boolean = false,
)

/**
 * The recorder's memory on the phone and its mishap log. Every call is queued
 * and runs in order, so a quick start and stop cannot land out of order.
 */
interface RecordingJournal {
    fun begin(active: ActiveRecording) {}
    fun alive(at: Long, doneKm: Double) {}
    fun end() {}
    /** A mishap or a step of a recording; goes to Analytics as recorder_event. */
    fun event(type: String, kind: RecordingKind, params: Map<String, String> = emptyMap()) {}
    /** A trail recording the app lost (it died), still resumable. */
    suspend fun lostTrail(): ActiveRecording? = null
    /**
     * At app start: a recording saved as running while nothing records means the
     * app died under it. Logs why ([exitReason], from the time it started), keeps
     * a trail for resuming and forgets a hike.
     */
    suspend fun checkLost(isRecording: () -> Boolean, exitReason: (sinceMs: Long) -> String?) {}
    /** Sends the queued events when there is internet. */
    fun flush() {}

    object None : RecordingJournal
}

/**
 * [RecordingJournal] on the phone's settings store, with the events sent to
 * Firebase only when there is internet: Google Analytics drops events that
 * arrive over 72 hours late, and a trek can be days without signal. Each event
 * carries its own time in "at". No location, no account details.
 */
class RecorderLog(
    private val dataStore: DataStore<Preferences>,
    private val tracker: Tracker,
    private val network: NetworkMonitor,
) : RecordingJournal {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ops = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val json = Json { ignoreUnknownKeys = true }

    init {
        scope.launch {
            for (op in ops) {
                try {
                    op()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    println("RecorderLog: ${e.message}")
                }
            }
        }
    }

    private fun enqueue(op: suspend () -> Unit) {
        ops.trySend(op)
    }

    private suspend fun <T> ask(op: suspend () -> T): T {
        val answer = CompletableDeferred<T>()
        enqueue { answer.complete(op()) }
        return answer.await()
    }

    private suspend fun readActive(): ActiveRecording? =
        dataStore.data.first()[ACTIVE]?.let { runCatching { json.decodeFromString<ActiveRecording>(it) }.getOrNull() }

    private suspend fun writeActive(active: ActiveRecording?) {
        dataStore.edit { prefs ->
            if (active == null) prefs.remove(ACTIVE) else prefs[ACTIVE] = json.encodeToString(active)
        }
    }

    override fun begin(active: ActiveRecording) = enqueue { writeActive(active) }

    override fun alive(at: Long, doneKm: Double) = enqueue {
        readActive()?.let { writeActive(it.copy(lastAliveAt = at, doneKm = doneKm)) }
    }

    override fun end() = enqueue { writeActive(null) }

    override fun event(type: String, kind: RecordingKind, params: Map<String, String>) {
        val at = Clock.System.now().toEpochMilliseconds()
        enqueue { store(type, kind, params, at) }
        flush()
    }

    private suspend fun store(type: String, kind: RecordingKind, params: Map<String, String>, at: Long) {
        val event = StoredEvent(
            buildMap {
                put("type", type)
                put("kind", kind.name.lowercase())
                put("at", Instant.fromEpochMilliseconds(at).toString())
                params.forEach { (key, value) -> put(key, value.take(MAX_VALUE)) }
            }
        )
        dataStore.edit { prefs ->
            val queued = prefs[EVENTS]?.let { runCatching { json.decodeFromString<List<StoredEvent>>(it) }.getOrNull() }
                .orEmpty()
            prefs[EVENTS] = json.encodeToString((queued + event).takeLast(MAX_QUEUED))
        }
    }

    override suspend fun lostTrail(): ActiveRecording? = ask {
        readActive()?.takeIf { it.lost && it.kind == RecordingKind.TRAIL }
    }

    override suspend fun checkLost(isRecording: () -> Boolean, exitReason: (sinceMs: Long) -> String?) = ask {
        val active = readActive() ?: return@ask
        if (active.lost || isRecording()) return@ask
        val now = Clock.System.now().toEpochMilliseconds()
        store(
            "recording_lost", active.kind,
            mapOf(
                "reason" to (exitReason(active.startedAt) ?: "unknown"),
                "gap_min" to ((now - active.lastAliveAt) / 60_000).toString(),
                "rec_min" to ((active.lastAliveAt - active.startedAt) / 60_000).toString(),
                "km" to km(active.doneKm),
            ),
            now
        )
        writeActive(if (active.kind == RecordingKind.TRAIL) active.copy(lost = true) else null)
        flush()
    }

    override fun flush() = enqueue {
        if (!network.isOnline()) return@enqueue
        val queued = dataStore.data.first()[EVENTS]
            ?.let { runCatching { json.decodeFromString<List<StoredEvent>>(it) }.getOrNull() }
            .orEmpty()
        if (queued.isEmpty()) return@enqueue
        queued.forEach { tracker.track(Constants.Events.RECORDER, it.params) }
        dataStore.edit { it.remove(EVENTS) }
    }

    @Serializable
    private data class StoredEvent(val params: Map<String, String>)

    private companion object {
        val ACTIVE = stringPreferencesKey("recorder_active")
        val EVENTS = stringPreferencesKey("recorder_events")
        /** GA4 cuts parameter values at 100 characters. */
        const val MAX_VALUE = 100
        /** A cap, so a phone that never gets signal cannot grow the file for ever. */
        const val MAX_QUEUED = 500
    }
}

/** "4.2": one decimal, no locale. */
internal fun km(value: Double): String {
    val tenths = kotlin.math.round(value * 10).toLong()
    return "${tenths / 10}.${tenths % 10}"
}
