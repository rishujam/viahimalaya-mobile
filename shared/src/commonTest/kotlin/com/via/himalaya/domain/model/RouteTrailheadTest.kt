package com.via.himalaya.domain.model

import com.via.himalaya.presentation.trekDetail.RouteView
import com.via.himalaya.presentation.trekDetail.routeHintPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Paths to trailheads: start here, finish here. Every section is 1 km.
 *
 * Out-and-back, Rudranath's shape:
 *
 *   Sagar n1* -s1- n2 -s2- n3 (temple, the goal)
 *                  | \
 *                  s3  s4
 *                  |    \
 *          Siroli n4*    n5 (a viewpoint)
 *
 * Traverse, Pin Parvati's shape - the goal is itself a road head:
 *
 *   n1* -s1- n2 -s2- n3*
 *            |
 *            s3
 *            |
 *            n4*
 *
 * (* trailhead)
 */
class RouteTrailheadTest {

    private fun section(id: String, from: String, to: String) =
        RouteSection(id = id, from = from, to = to, km = 1.0, climbM = 100, descentM = 50)

    private fun node(id: String, trailhead: Boolean = false, name: String? = null) =
        RouteNode(id, 0.0, 0.0, name, trailhead)

    private fun outAndBack(marked: Boolean = true) = RouteNetwork(
        TrekRoutes(
            trekId = "rudranath",
            nodes = listOf(
                node("n1", marked, "Sagar"), node("n2"), node("n3", name = "Rudranath"),
                node("n4", marked, "Siroli"), node("n5")
            ),
            sections = listOf(
                section("s1", "n1", "n2"), section("s2", "n2", "n3"),
                section("s3", "n2", "n4"), section("s4", "n2", "n5")
            ),
            defaultRoute = listOf("s1", "s2")
        )
    )

    private val traverse = RouteNetwork(
        TrekRoutes(
            trekId = "pinparvati",
            nodes = listOf(node("n1", true), node("n2"), node("n3", true), node("n4", true)),
            sections = listOf(section("s1", "n1", "n2"), section("s2", "n2", "n3"), section("s3", "n2", "n4")),
            defaultRoute = listOf("s1", "s2")
        )
    )

    private fun ids(steps: List<RouteStep>?) = steps?.map { (if (it.reversed) "-" else "") + it.sectionId }

    @Test
    fun `a path to a trailhead is a choice, not a side trip`() {
        val net = outAndBack()
        val default = net.defaultRoute()!!
        assertNull(net.tap(default, "s3"))
        val choice = assertNotNull(net.trailheadChoice(default, "s3"))
        assertEquals("Siroli", choice.node.name)
        assertEquals(listOf("-s3", "s2"), ids(choice.start))
        assertEquals(listOf("s1", "s2", "-s2", "s3"), ids(choice.finish))
    }

    @Test
    fun `a dead end that is not a trailhead is still a side trip`() {
        val net = outAndBack()
        val default = net.defaultRoute()!!
        assertNull(net.trailheadChoice(default, "s4"))
        assertEquals(listOf("s1", "s4", "-s4", "s2"), ids(net.tap(default, "s4")))
    }

    @Test
    fun `a file without trailheads behaves as before`() {
        val net = outAndBack(marked = false)
        val default = net.defaultRoute()!!
        assertNull(net.trailheadChoice(default, "s3"))
        assertEquals(listOf("s1", "s3", "-s3", "s2"), ids(net.tap(default, "s3")))
        assertNull(net.finishAt(default))
    }

    @Test
    fun `the way out is shown beside the way in, and comes off whole`() {
        val net = outAndBack()
        val finish = net.trailheadChoice(net.defaultRoute()!!, "s3")!!.finish!!
        assertEquals(2, net.finishAt(finish))
        val view = RouteView.of(net, finish)
        assertEquals(2.0, view.km)
        assertEquals(200, view.climbM)
        assertEquals(2.0, view.outKm)
        // a tap on any section of the way out takes the whole way out off
        assertEquals(listOf("s1", "s2"), ids(net.tap(finish, "s3")))
        assertEquals(listOf("s1", "s2"), ids(net.tap(finish, "s2")))
        // the way in alone cannot be taken apart
        assertNull(net.tap(finish, "s1"))
    }

    @Test
    fun `after a new start the old one is a trailhead to go back to`() {
        val net = outAndBack()
        val fromSiroli = net.trailheadChoice(net.defaultRoute()!!, "s3")!!.start!!
        assertNull(net.finishAt(fromSiroli))
        assertNull(net.tap(fromSiroli, "s3"))           // a route has to start somewhere
        val back = assertNotNull(net.trailheadChoice(fromSiroli, "s1"))
        assertEquals(listOf("s1", "s2"), ids(back.start))
        assertEquals(listOf("-s3", "s2", "-s2", "-s1"), ids(back.finish))
    }

    @Test
    fun `side trips still come and go with a way out`() {
        val net = outAndBack()
        val finish = net.trailheadChoice(net.defaultRoute()!!, "s3")!!.finish!!
        val withView = net.tap(finish, "s4")!!
        assertEquals(listOf("s1", "s4", "-s4", "s2", "-s2", "s3"), ids(withView))
        assertEquals(4, net.finishAt(withView))
        assertEquals(listOf("s1", "s2", "-s2", "s3"), ids(net.tap(withView, "s4")))
    }

    @Test
    fun `a side trip at the junction stays on the way in, walked once`() {
        val net = outAndBack()
        val withView = net.tap(net.defaultRoute()!!, "s4")!!
        // the viewpoint spur sits at n2, the junction the Siroli path leaves from
        val finish = net.trailheadChoice(withView, "s3")!!.finish!!
        assertEquals(listOf("s1", "s4", "-s4", "s2", "-s2", "s3"), ids(finish))
    }

    @Test
    fun `a traverse changes its end instead of adding a way out`() {
        val default = traverse.defaultRoute()!!
        val choice = assertNotNull(traverse.trailheadChoice(default, "s3"))
        assertEquals(listOf("-s3", "s2"), ids(choice.start))
        assertEquals(listOf("s1", "s3"), ids(choice.finish))
        assertNull(traverse.finishAt(choice.finish!!))
        // and the old end is offered back
        assertEquals(listOf("s1", "s2"), ids(traverse.trailheadChoice(choice.finish!!, "s2")!!.finish))
    }

    @Test
    fun `a trailhead behind another light path is reached through it`() {
        // Panch Pokhari's shape: the Siroli path forks at n6, one way to a road
        // head (n7), the other to a dead end that is not one (n8).
        val net = RouteNetwork(
            TrekRoutes(
                trekId = "jugal",
                nodes = listOf(
                    node("n1", true), node("n2"), node("n3"), node("n6"), node("n7", true), node("n8")
                ),
                sections = listOf(
                    section("s1", "n1", "n2"), section("s2", "n2", "n3"),
                    section("s3", "n2", "n6"), section("s5", "n6", "n7"), section("s6", "n6", "n8")
                ),
                defaultRoute = listOf("s1", "s2")
            )
        )
        val default = net.defaultRoute()!!
        val choice = assertNotNull(net.trailheadChoice(default, "s5"))
        assertEquals(listOf("-s5", "-s3", "s2"), ids(choice.start))
        assertEquals(listOf("s1", "s2", "-s2", "s3", "s5"), ids(choice.finish))
        // the fork's other way is a plain side trip through the same first piece
        assertEquals(listOf("s1", "s3", "s6", "-s6", "-s3", "s2"), ids(net.tap(default, "s6")))
    }

    @Test
    fun `the route hint counts a path to a trailhead`() {
        val net = RouteNetwork(
            TrekRoutes(
                trekId = "two",
                nodes = listOf(node("n1", true), node("n2"), node("n3"), node("n4", true)),
                sections = listOf(
                    section("s1", "n1", "n2"), section("s2", "n2", "n3"),
                    section("s3", "n2", "n4").copy(coords = listOf(listOf(0.0, 0.0), listOf(1.0, 1.0)))
                ),
                defaultRoute = listOf("s1", "s2")
            )
        )
        assertNotNull(routeHintPoint(net, net.defaultRoute()!!))
    }
}
