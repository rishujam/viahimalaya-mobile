package com.via.himalaya.domain

import com.via.himalaya.data.models.Loc
import com.via.himalaya.data.models.NavigatorTrek
import com.via.himalaya.data.models.Point
import com.via.himalaya.data.models.TrailPoint
import com.via.himalaya.domain.model.LocationResponse
import com.via.himalaya.domain.model.SensorData
import com.via.himalaya.domain.repo.TrekRepository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.lang.reflect.Proxy
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The trail recorder: shares the one-at-a-time rule with hikes, records its own way. */
class TrailRecorderTest {

    private val written = Collections.synchronizedMap(linkedMapOf<String, MutableList<Point>>())
    private val saved = Collections.synchronizedList(mutableListOf<String>())
    private val updates = Channel<TrailUpdate>(Channel.UNLIMITED)
    private val hikeFixes = Channel<Loc>(Channel.UNLIMITED)

    /** What the phone kept of a lost trail; null = reading it fails. */
    private var kept: List<TrailPoint>? = emptyList()

    private val repository = Proxy.newProxyInstance(
        TrekRepository::class.java.classLoader, arrayOf(TrekRepository::class.java)
    ) { _, method, args ->
        when (method.name) {
            "saveNavigatorTrek" -> {
                val trek = args[0] as NavigatorTrek
                saved += trek.id
                written.getOrPut(trek.id) { mutableListOf() }
            }
            "updateNavigatorTrek" -> {
                @Suppress("UNCHECKED_CAST")
                written.getOrPut((args[0] as NavigatorTrek).id) { mutableListOf() } += args[1] as List<Point>
            }
            "recordedTrailPoints" -> return@newProxyInstance kept ?: throw IllegalStateException("database")
            else -> error("unexpected call ${method.name}")
        }
        Unit
    } as TrekRepository

    private val sensors = object : SensorListener {
        var mode = "off"
        override fun getSensorData() = SensorData(battery = 80)
        override fun startListening() { mode = "all" }
        override fun startPressureOnly() { mode = "pressure" }
        override fun stopListening() { mode = "off" }
    }

    private val location = object : LocationEmitter {
        override fun getLocation(locationCallback: (LocationResponse) -> Unit) = Unit
        override fun getLiveLocationStream(): Flow<Loc> = hikeFixes.receiveAsFlow()
        override fun getTrailLocationStream(): Flow<TrailUpdate> = updates.receiveAsFlow()
    }

    private val keepAlive = object : HikeKeepAlive {
        val alive = Collections.synchronizedList(mutableListOf<RecordingKind>())
        var stopped = 0
        override fun start(trekName: String) = Unit
        override fun alive(kind: RecordingKind) { alive += kind }
        override fun stopped() { stopped++ }
    }

    private val journal = object : RecordingJournal {
        val events = Collections.synchronizedList(mutableListOf<Pair<String, Map<String, String>>>())
        var active: ActiveRecording? = null
        override fun begin(active: ActiveRecording) { this.active = active }
        override fun end() { active = null }
        override fun event(type: String, kind: RecordingKind, params: Map<String, String>) {
            events += type to params
        }
        fun types() = synchronized(events) { events.map { it.first } }
    }

    private val recorder = HikeRecorder(repository, location, sensors, keepAlive, journal)

    /** About 111 m north of the last for each step of [i]; [acc] the accuracy in metres. */
    private fun fix(i: Int, acc: Double = 5.0, jitterM: Double = 0.0) = TrailUpdate.Fix(
        Loc(lat = 30.0 + i * 0.001 + jitterM / 111_000.0, lon = 78.0, altitude = null, accH = acc, accV = null, speed = null, bearing = null)
    )

    private suspend fun until(check: () -> Boolean) = withTimeout(2_000) { while (!check()) delay(10) }

    @Test
    fun `one recording at a time, hike or trail`() {
        assertTrue(recorder.startTrail("u"))
        assertFalse(recorder.start("abc_0", "ABC", "u"), "a hike while a trail records")
        assertFalse(recorder.startTrail("u"), "a second trail")
        assertEquals(RecordingKind.TRAIL, recorder.recording.value?.kind)
        assertEquals(TRAIL_TREK_ID, recorder.recording.value?.trekId)
        assertEquals("pressure", sensors.mode)
        assertEquals(RecordingKind.TRAIL, journal.active?.kind)

        recorder.stop()
        assertNull(recorder.recording.value)
        assertEquals("off", sensors.mode)
        assertEquals(1, keepAlive.stopped)
        assertNull(journal.active)

        assertTrue(recorder.start("abc_0", "ABC", "u"), "a hike once the trail stopped")
        assertFalse(recorder.startTrail("u"), "a trail while a hike records")
        recorder.stop()
    }

    @Test
    fun `distance counts accurate steps only and every fix is written`() = runBlocking {
        recorder.startTrail("u")
        val id = recorder.recording.value!!.navigatorTrekId
        updates.send(fix(0))
        updates.send(fix(0, jitterM = 3.0))        // jitter: under 5 m, not counted
        updates.send(fix(1))                        // ~111 m
        updates.send(fix(5, acc = 80.0))            // inaccurate: kept, not counted
        updates.send(fix(2))                        // ~111 m from fix(1)
        until { recorder.recording.value?.lastFixAt != null && recorder.trail.value.size == 4 }
        until { (recorder.recording.value?.doneKm ?: 0.0) > 0.2 }
        val km = recorder.recording.value!!.doneKm
        assertTrue(km in 0.21..0.23, "about 222 m, was $km")

        recorder.stop("user")
        until { written[id]?.size == 5 }
        assertEquals(listOf(id), saved)
        val stop = journal.events.last { it.first == "stop" }.second
        assertEquals("user", stop["by"])
        assertEquals("0.2", stop["km"])
    }

    @Test
    fun `standing still pauses, writes what is pending, and moving resumes`() = runBlocking {
        recorder.startTrail("u")
        val id = recorder.recording.value!!.navigatorTrekId
        updates.send(fix(0))
        updates.send(fix(1))
        updates.send(TrailUpdate.Still)
        until { recorder.recording.value?.paused == true }
        until { written[id]?.size == 2 }            // flushed on pause, not waiting for 30
        updates.send(TrailUpdate.Moving("motion"))
        until { recorder.recording.value?.paused == false }
        until { "resumed_moving" in journal.types() }
        assertTrue("paused_still" in journal.types())
        recorder.stop()
    }

    @Test
    fun `a lost trail resumes under the same id without wiping its points`() = runBlocking {
        val lost = ActiveRecording(
            navigatorTrekId = "u/123", trekId = TRAIL_TREK_ID, trekName = TRAIL_NAME, user = "u",
            kind = RecordingKind.TRAIL, startedAt = 1_000, lastAliveAt = 2_000, doneKm = 4.2, lost = true,
        )
        assertTrue(recorder.startTrail("someone else", resume = lost))
        assertEquals("u/123", recorder.recording.value?.navigatorTrekId)
        assertEquals(4.2, recorder.recording.value?.doneKm)
        assertEquals(1_000, recorder.recording.value?.startedAt)
        updates.send(fix(0))
        until { recorder.recording.value?.lastFixAt != null }
        recorder.stop()
        until { written["u/123"]?.size == 1 }
        assertTrue(saved.isEmpty(), "a resumed trail must not be saved over")
        assertTrue("resumed_after_loss" in journal.types())
        assertFalse("start" in journal.types())
    }

    private fun lostTrail() = ActiveRecording(
        navigatorTrekId = "u/123", trekId = TRAIL_TREK_ID, trekName = TRAIL_NAME, user = "u",
        kind = RecordingKind.TRAIL, startedAt = 1_000, lastAliveAt = 2_000, doneKm = 4.2, lost = true,
    )

    @Test
    fun `a resumed trail gets its earlier line back, before the new points`() = runBlocking {
        kept = listOf(
            TrailPoint(lat = 29.0, lon = 78.0, t = 1_000, acc = 5.0),
            TrailPoint(lat = 29.5, lon = 78.0, t = 1_500, acc = 200.0),   // too inaccurate to draw
            TrailPoint(lat = 29.1, lon = 78.0, t = 2_000, acc = 5.0),
            // written since the resume: already drawn, not to come twice
            TrailPoint(lat = 30.0, lon = 78.0, t = Long.MAX_VALUE, acc = 5.0),
        )
        recorder.startTrail("u", resume = lostTrail())
        updates.send(fix(0))
        updates.send(fix(1))
        until { recorder.trail.value.size == 4 }
        assertEquals(listOf(29.0, 29.1, fix(0).loc().lat, fix(1).loc().lat), recorder.trail.value.map { it.lat })
        assertEquals(4.2, recorder.recording.value!!.doneKm, 0.2)           // the old part is not counted again
        recorder.stop()

        assertTrue(recorder.startTrail("u"))                                // a new trail starts with a clean map
        assertTrue(recorder.trail.value.isEmpty())
        recorder.stop()
    }

    @Test
    fun `a resumed trail records on when its earlier line cannot be read`() = runBlocking {
        kept = null
        recorder.startTrail("u", resume = lostTrail())
        updates.send(fix(0))
        until { recorder.trail.value.size == 1 }
        recorder.stop()
        until { written["u/123"]?.size == 1 }
        assertFalse("recorder_error" in journal.types())
    }

    private fun TrailUpdate.Fix.loc() = location

    @Test
    fun `a GPS gap over two minutes is logged when the fix comes back`() = runBlocking {
        recorder.startTrail("u")
        updates.send(TrailUpdate.Signal(false))
        until { recorder.recording.value?.noSignal == true }
        updates.send(TrailUpdate.Signal(true))
        until { recorder.recording.value?.noSignal == false }
        assertFalse("gps_gap" in journal.types(), "a short loss is not logged")
        recorder.stop()
    }
}

class StillDetectorTest {

    @Test
    fun `still after two minutes within 25 m, moving resets it`() {
        val still = StillDetector()
        still.reset(0)
        still.onFix(30.0, 78.0, 0)
        still.onFix(30.0001, 78.0, 60_000)          // 11 m: same spot
        assertFalse(still.isStill(119_000))
        assertTrue(still.isStill(120_000))
        still.onFix(30.001, 78.0, 130_000)          // 111 m: walking
        assertFalse(still.isStill(200_000))
        assertTrue(still.isStill(250_000))
    }

    @Test
    fun `no fix at all for two minutes counts as still`() {
        val still = StillDetector()
        still.reset(10_000)
        assertFalse(still.isStill(100_000))
        assertTrue(still.isStill(130_000))
    }
}
