package com.via.himalaya.domain

import com.via.himalaya.data.models.Loc
import com.via.himalaya.data.models.NavigatorTrek
import com.via.himalaya.data.models.Point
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

class HikeRecorderTest {

    /** Hike id to every point written for it, in order. */
    private val written = Collections.synchronizedMap(linkedMapOf<String, MutableList<Point>>())
    private val keptAlive = mutableListOf<String>()
    private var fixes = Channel<Loc>(Channel.UNLIMITED)

    /** Only the two hike writes are real; any other call fails the test. */
    private val repository = Proxy.newProxyInstance(
        TrekRepository::class.java.classLoader, arrayOf(TrekRepository::class.java)
    ) { _, method, args ->
        when (method.name) {
            "saveNavigatorTrek" -> written.getOrPut((args[0] as NavigatorTrek).id) { mutableListOf() }
            "updateNavigatorTrek" -> {
                @Suppress("UNCHECKED_CAST")
                written.getOrPut((args[0] as NavigatorTrek).id) { mutableListOf() } += args[1] as List<Point>
            }
            else -> error("unexpected call ${method.name}")
        }
        Unit
    } as TrekRepository

    private val sensors = object : SensorListener {
        var listening = false
        override fun getSensorData() = SensorData(battery = 80)
        override fun startListening() { listening = true }
        override fun stopListening() { listening = false }
    }

    private val location = object : LocationEmitter {
        override fun getLocation(locationCallback: (LocationResponse) -> Unit) = Unit
        override fun getLiveLocationStream(): Flow<Loc> = fixes.receiveAsFlow()
    }

    private val recorder = HikeRecorder(
        repository, location, sensors,
        keepAlive = object : HikeKeepAlive {
            override fun start(trekName: String) { keptAlive += trekName }
        }
    )

    private fun fix(i: Int) = Loc(lat = 28.0 + i / 1000.0, lon = 83.0, altitude = null, accH = 5.0, accV = null, speed = null, bearing = null)

    private suspend fun until(check: () -> Boolean) = withTimeout(2_000) { while (!check()) delay(10) }

    @Test
    fun `one hike at a time, kept alive while it records`() {
        assertTrue(recorder.start("abc_0", "ABC", "u"))
        assertFalse(recorder.start("abc_0", "ABC", "u"), "a second Start")
        assertFalse(recorder.start("mardi_0", "Mardi", "u"), "another trek")
        assertEquals("abc_0", recorder.recording.value?.trekId)
        assertEquals(listOf("ABC"), keptAlive)
        assertTrue(sensors.listening)

        recorder.stop()
        assertNull(recorder.recording.value)
        assertFalse(sensors.listening)
    }

    @Test
    fun `points are written in batches and Stop writes the rest`() = runBlocking {
        recorder.start("abc_0", "ABC", "u")
        val id = recorder.recording.value!!.navigatorTrekId
        repeat(8) { fixes.send(fix(it)) }
        until { written[id]?.size == 6 }                 // one batch of six
        until { recorder.recording.value?.lastLocation == fix(7) }

        recorder.stop()
        until { written[id]?.size == 8 }                 // the other two
        assertEquals((0 until 8).map { fix(it).lat }, written[id]!!.map { it.lat })
    }

    @Test
    fun `a quick Stop and Start keep the two hikes apart`() = runBlocking {
        recorder.start("abc_0", "ABC", "u")
        val first = recorder.recording.value!!.navigatorTrekId
        repeat(3) { fixes.send(fix(it)) }
        until { recorder.recording.value?.lastLocation == fix(2) }
        recorder.stop()

        fixes = Channel(Channel.UNLIMITED)
        delay(2)                                          // a new hike id (time based)
        recorder.start("abc_0", "ABC", "u")
        val second = recorder.recording.value!!.navigatorTrekId
        repeat(2) { fixes.send(fix(10 + it)) }
        until { recorder.recording.value?.lastLocation == fix(11) }
        recorder.stop()

        until { written[first]?.size == 3 && written[second]?.size == 2 }
        assertTrue(written[first]!!.all { it.lat < 28.01 })
        assertTrue(written[second]!!.all { it.lat >= 28.01 })
    }
}
