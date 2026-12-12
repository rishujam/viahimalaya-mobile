package com.via.himalaya.domain

import com.via.himalaya.util.downloadFailureReason
import com.via.himalaya.util.userErrorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DownloadGateTest {

    @Test
    fun `a second start is turned away while one runs`() {
        val gate = DownloadGate()
        assertTrue(gate.tryClaim("abc_0"))
        assertFalse(gate.tryClaim("abc_0"), "double tap on the same trek")
        assertFalse(gate.tryClaim("mardi_0"), "another trek")
        assertEquals("abc_0", gate.current.value)
    }

    @Test
    fun `only the holder can give the gate back`() {
        val gate = DownloadGate()
        gate.tryClaim("abc_0")
        gate.release("mardi_0")
        assertEquals("abc_0", gate.current.value)
        gate.release("abc_0")
        assertNull(gate.current.value)
        assertTrue(gate.tryClaim("mardi_0"))
    }

    @Test
    fun `the gate is given back on success, failure and cancellation`() = runBlocking {
        val gate = DownloadGate()
        assertEquals(1, gate.runExclusive("a") { 1 })
        assertNull(gate.current.value)

        assertFailsWith<IllegalStateException> { gate.runExclusive("a") { error("boom") } }
        assertNull(gate.current.value)

        assertFailsWith<CancellationException> {
            gate.runExclusive("a") { throw CancellationException("stopped") }
        }
        assertNull(gate.current.value)
    }

    @Test
    fun `an update waits for a running download`() = runBlocking {
        val gate = DownloadGate()
        assertTrue(gate.tryClaim("abc_0"))               // the user's download

        val updateRan = CompletableDeferred<Unit>()
        val update = async { gate.runExclusive("mardi_0") { updateRan.complete(Unit) } }
        repeat(5) { yield() }
        assertFalse(updateRan.isCompleted, "update must not run beside the download")

        gate.release("abc_0")
        withTimeout(1_000) { update.await() }
        assertTrue(updateRan.isCompleted)
        assertNull(gate.current.value)
    }

    @Test
    fun `failure messages get a short reason`() {
        assertEquals("no_network", downloadFailureReason("Error fetching trek details: Unable to resolve host \"viahimalaya.com\""))
        assertEquals("timeout", downloadFailureReason("Request timeout has expired [url=...]"))
        assertEquals("disk_full", downloadFailureReason("Failed to download map tiles: [type: DiskFull, message: ...]"))
        assertEquals("map_style", downloadFailureReason("Failed to prepare offline map style: [type: Canceled, ...]"))
        assertEquals("map_tiles", downloadFailureReason("Failed to download map tiles: [type: Other]"))
        assertEquals("routes", downloadFailureReason("Failed to download routes: 404"))
        assertEquals("server", downloadFailureReason("Error fetching trek details: 500"))
        assertEquals("unknown", downloadFailureReason(null))
    }

    @Test
    fun `network errors read as plain words`() {
        assertEquals("No internet connection. Connect and try again.",
            userErrorMessage("Unable to resolve host \"viahimalaya.com\": No address associated with hostname"))
        assertEquals("No treks found", userErrorMessage("HTTP 500", fallback = "No treks found"))
        assertEquals("HTTP 500", userErrorMessage("HTTP 500"))
    }
}
