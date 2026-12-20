package com.via.himalaya.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RouteProgressTest {
    // About 1.1 km due north along one meridian, in 11 vertices.
    private val line = (0..10).map { listOf(79.0, 30.0 + it * 0.001) }

    @Test
    fun movesForwardOnlyAndCompletesNearTheEnd() {
        val p = RouteProgress(line, routeKm = 2.0)
        assertEquals(0.0, p.update(79.0, 30.0)!!.doneKm, 0.01)
        assertEquals(1.0, p.update(79.0, 30.005)!!.doneKm, 0.02)
        // A fix back down the trail does not slide the bar back.
        assertEquals(1.0, p.update(79.0, 30.002)!!.doneKm, 0.02)
        // Within 100 m of the end: complete, and it stays complete on the way back.
        assertEquals(2.0, p.update(79.0, 30.0095)!!.doneKm, 0.0)
        assertEquals(2.0, p.update(79.0, 30.001)!!.doneKm, 0.0)
    }

    @Test
    fun offTrailFixesMoveNothing() {
        val p = RouteProgress(line, routeKm = 1.1)
        p.update(79.0, 30.003)
        val off = p.update(79.01, 30.008)!!   // ~960 m east of the line
        assertTrue(off.offTrail)
        assertEquals(0.33, off.doneKm, 0.02)
    }

    @Test
    fun noRouteNoReading() {
        assertNull(RouteProgress(emptyList(), 5.0).update(79.0, 30.0))
    }
}
