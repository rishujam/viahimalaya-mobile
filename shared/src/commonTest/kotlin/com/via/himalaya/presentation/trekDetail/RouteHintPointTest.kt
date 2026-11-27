package com.via.himalaya.presentation.trekDetail

import com.via.himalaya.domain.model.RouteNetwork
import com.via.himalaya.domain.model.RouteNode
import com.via.himalaya.domain.model.RouteSection
import com.via.himalaya.domain.model.TrekRoutes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Where the one-time route hint puts its pin (HANDOFF section 53 item 9).
 *
 *   n1 -s1- n2 -s2- n3        s3: a side trip from n2 to the dead end n4
 *            \
 *             s3 - n4 - s4 - n5   s4 hangs off s3: a tap on it adds both
 */
class RouteHintPointTest {

    private fun section(id: String, from: String, to: String, coords: List<List<Double>>) =
        RouteSection(
            id = id, from = from, to = to, km = 1.0, climbM = 0, descentM = 0,
            coords = coords, profile = emptyList()
        )

    private fun routes(sections: List<RouteSection>, default: List<String>) = TrekRoutes(
        trekId = "test",
        nodes = listOf("n1", "n2", "n3", "n4", "n5").map { RouteNode(it, 0.0, 0.0) },
        sections = sections,
        defaultRoute = default,
        pois = emptyList()
    )

    private val s1 = section("s1", "n1", "n2", listOf(listOf(0.0, 0.0), listOf(0.0, 1.0)))
    private val s2 = section("s2", "n2", "n3", listOf(listOf(0.0, 1.0), listOf(0.0, 2.0)))
    private val s3 = section("s3", "n2", "n4", listOf(listOf(0.0, 1.0), listOf(1.0, 1.0), listOf(2.0, 1.0)))
    private val s4 = section("s4", "n4", "n5", listOf(listOf(2.0, 1.0), listOf(3.0, 1.0)))

    @Test
    fun `the pin goes in the middle of a path that leaves the route`() {
        // s4 comes first in the file, but s3 is the one that leaves the route.
        val net = RouteNetwork(routes(listOf(s1, s2, s4, s3), listOf("s1", "s2")))
        val steps = assertNotNull(net.defaultRoute())
        assertEquals(listOf(1.0, 1.0), routeHintPoint(net, steps))
    }

    @Test
    fun `a trek with only its default has no hint`() {
        val net = RouteNetwork(routes(listOf(s1, s2), listOf("s1", "s2")))
        val steps = assertNotNull(net.defaultRoute())
        assertNull(routeHintPoint(net, steps))
    }
}
