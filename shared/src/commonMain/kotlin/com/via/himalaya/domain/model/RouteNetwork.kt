package com.via.himalaya.domain.model

import com.via.himalaya.data.models.TrekElevationPoint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot

/** One section of a route, walked forwards (from -> to) or [reversed]. */
data class RouteStep(val sectionId: String, val reversed: Boolean = false)

/**
 * What a tap on a path to a trailhead can do: start the walk there, or finish it
 * there. Either is null when it does not apply (a start that would cut out the
 * goal). The screen asks which; nothing changes until one is picked.
 */
data class TrailheadChoice(
    val node: RouteNode,
    val start: List<RouteStep>?,
    val finish: List<RouteStep>?
)

/**
 * The sections of one trek and what a route through them looks like.
 *
 * A route is a list of [RouteStep]s, each starting where the one before ends. The
 * app only ever builds the default and changes it one tap at a time - it never
 * routes freely through the network (HANDOFF section 53 item 4).
 *
 * The goal is the default's last node. An out-and-back trek (the goal is not a
 * trailhead: Rudranath temple) shows the way in; a different finish adds a way
 * out after the goal. A traverse (the goal is a trailhead: Pin Parvati's Mud)
 * has no way out; a different finish replaces its end.
 *
 * A tap on a section that is not on the route is read from where the shortest
 * way from each of its ends meets the route, over paths the route does not use:
 *
 *  - both ends, at different nodes: an alternative. It **replaces** the stretch
 *    of the route between those nodes.
 *  - both ends at the same node: a loop, **added** there.
 *  - one end, the other a dead end that is not a trailhead (a summit, a lake):
 *    a side trip, **added** out and back the same way. Tapping it again takes it off.
 *  - one end, the other a trailhead: [trailheadChoice] - start or finish there.
 *  - neither: nothing.
 *
 * A path hanging off another light path is tappable too: the way back to the
 * route runs through both, and both are added.
 */
class RouteNetwork(val routes: TrekRoutes) {

    private val byId = routes.sections.associateBy { it.id }
    private val nodeById = routes.nodes.associateBy { it.id }

    private fun isTrailhead(node: String?) = node != null && nodeById[node]?.trailhead == true

    /** The default's last node: what the trek walks to. */
    private val goal: String? by lazy { defaultRoute()?.let { nodes(it).last() } }

    /** An out-and-back trek: one whose goal is not a road head. */
    private val outAndBack: Boolean by lazy { goal != null && !isTrailhead(goal) }

    /** Section ends at each node. A dead end has one. */
    private val degree: Map<String, Int> = buildMap {
        routes.sections.forEach { s ->
            put(s.from, (get(s.from) ?: 0) + 1)
            put(s.to, (get(s.to) ?: 0) + 1)
        }
    }

    fun section(id: String): RouteSection? = byId[id]

    private fun startOf(step: RouteStep): String {
        val s = byId.getValue(step.sectionId)
        return if (step.reversed) s.to else s.from
    }

    private fun endOf(step: RouteStep): String {
        val s = byId.getValue(step.sectionId)
        return if (step.reversed) s.from else s.to
    }

    /**
     * The file's default route, each section turned to follow on from the last.
     * Null when it names a section that is not in the file, or does not join up:
     * a broken file, which the screen treats like a missing one.
     */
    fun defaultRoute(): List<RouteStep>? {
        val ids = routes.defaultRoute
        if (ids.isEmpty() || ids.any { it !in byId }) return null
        val first = byId.getValue(ids[0])
        val firstReversed = ids.size > 1 && byId.getValue(ids[1]).let { next ->
            first.to != next.from && first.to != next.to
        }
        val steps = mutableListOf(RouteStep(first.id, firstReversed))
        for (id in ids.drop(1)) {
            val s = byId.getValue(id)
            val here = endOf(steps.last())
            steps += when (here) {
                s.from -> RouteStep(id, reversed = false)
                s.to -> RouteStep(id, reversed = true)
                else -> return null
            }
        }
        return steps
    }

    /** The nodes a route passes, in order: its start, then the end of every step. */
    fun nodes(steps: List<RouteStep>): List<String> =
        if (steps.isEmpty()) emptyList() else listOf(startOf(steps[0])) + steps.map(::endOf)

    private fun backwards(chain: List<RouteStep>) =
        chain.asReversed().map { it.copy(reversed = !it.reversed) }

    /**
     * The shortest way from [start] to any node of the route, over sections not in
     * [avoid]: the route node it reaches, and the steps from that node to [start].
     * Empty steps when [start] is on the route already; null when it cannot reach it.
     */
    private fun wayBack(start: String, onRoute: Set<String>, avoid: Set<String>): Pair<String, List<RouteStep>>? {
        if (start in onRoute) return start to emptyList()
        val best = mutableMapOf(start to 0.0)
        val cameBy = mutableMapOf<String, RouteStep>()     // node -> step that reached it, walked from start
        val queue = mutableListOf(start)
        while (queue.isNotEmpty()) {
            val here = queue.minBy { best.getValue(it) }
            queue.remove(here)
            if (here in onRoute) {
                // Walk the found way back to start, then turn it round.
                val fromStart = mutableListOf<RouteStep>()
                var node = here
                while (node != start) {
                    val step = cameBy.getValue(node)
                    fromStart += step
                    node = startOf(step)
                }
                return here to backwards(fromStart.asReversed())
            }
            routes.sections.forEach { s ->
                if (s.id in avoid || s.from == s.to) return@forEach
                val step = when (here) {
                    s.from -> RouteStep(s.id, reversed = false)
                    s.to -> RouteStep(s.id, reversed = true)
                    else -> return@forEach
                }
                val next = endOf(step)
                val d = best.getValue(here) + s.km
                if (d < (best[next] ?: Double.MAX_VALUE)) {
                    best[next] = d
                    cameBy[next] = step
                    if (next !in queue) queue += next
                }
            }
        }
        return null
    }

    /** A tap off the route, read against it: a stretch swapped or added, or a way out to a dead end. */
    private sealed interface Reading {
        /** An alternative or a loop: the route with it in. */
        data class Swap(val steps: List<RouteStep>) : Reading
        /** One end reaches the route at node index [at]; [out] runs from there to a dead end. */
        data class Out(val at: Int, val out: List<RouteStep>) : Reading
    }

    /**
     * Off the route: the shortest way from each end of the tapped section back to
     * the route (over sections the route does not use) makes a chain through it.
     * Both ends reach the route at different nodes: the chain replaces the stretch
     * between them. At the same node: it is a loop, added there. Only one end
     * reaches it: the way out from the route to the far dead end.
     * Going back from Hargaon to the Juda ka Talab way on Kedarkantha is a tap on
     * either of its two sections: the chain is both.
     */
    private fun read(steps: List<RouteStep>, s: RouteSection): Reading? {
        val nodes = nodes(steps)
        val onRoute = nodes.toSet()
        val used = steps.mapTo(HashSet()) { it.sectionId } + s.id

        val back = wayBack(s.from, onRoute, used)
        val ahead = wayBack(s.to, onRoute, used + back?.second.orEmpty().map { it.sectionId })
            ?.let { (node, steps) -> node to backwards(steps) }   // now runs s.to -> node

        if (back != null && ahead != null) {
            val chain = back.second + RouteStep(s.id) + ahead.second
            val (x, y) = back.first to ahead.first
            if (x == y) {                                           // a loop
                val i = nodes.indexOf(x)
                return Reading.Swap(steps.take(i) + chain + steps.drop(i))
            }
            val forward = nodes.indexOf(x) < nodes.indexOf(y)      // an alternative
            val i = nodes.indexOf(if (forward) x else y)
            val other = if (forward) y else x
            val j = (i + 1 until nodes.size).first { nodes[it] == other }
            return Reading.Swap(steps.take(i) + (if (forward) chain else backwards(chain)) + steps.drop(j))
        }
        val out = when {                                            // out to a dead end
            back != null -> back.second + RouteStep(s.id)
            ahead != null -> backwards(listOf(RouteStep(s.id)) + ahead.second)
            else -> return null
        }
        return Reading.Out(nodes.indexOf(back?.first ?: ahead!!.first), out)
    }

    /**
     * The route after a tap on [sectionId], or null when the tap changes nothing
     * here - including a path to a trailhead, which is [trailheadChoice]'s.
     *
     * On the route: a way out it has comes off whole; a side trip or loop it was
     * added as comes off again; any other part of the route stays, since the route
     * would not join up without it.
     */
    fun tap(steps: List<RouteStep>, sectionId: String): List<RouteStep>? {
        val s = byId[sectionId] ?: return null
        val at = steps.indexOfFirst { it.sectionId == sectionId }
        if (at >= 0) {
            finishAt(steps)?.let { g ->
                if (steps.drop(g).any { it.sectionId == sectionId }) return steps.take(g)
            }
            return removeDetour(steps, at)
        }
        val result = when (val r = read(steps, s)) {
            is Reading.Swap -> r.steps
            is Reading.Out -> {
                if (isTrailhead(endOf(r.out.last()))) return null
                steps.take(r.at) + r.out + backwards(r.out) + steps.drop(r.at)
            }
            null -> return null
        }
        return result.takeIf { keepsGoal(steps, it) }
    }

    /**
     * A tap on a path off the route that ends at a trailhead: the route starting
     * there, and the route finishing there. Null for any other tap.
     *
     * Start: the way from the trailhead to where its path meets the route replaces
     * everything before that point. Not offered when that point is only on the way
     * out, after the goal - the new start would skip the goal.
     *
     * Finish, on an out-and-back trek: the way in stays, and the way out becomes
     * the goal back along the route to where the path meets it (side trips on that
     * stretch are not walked twice), then the path. Where the path leaves the
     * current way out, that way out is kept up to there.
     *
     * Finish, on a traverse: the path replaces the route from the last time it
     * passes where the path meets it.
     */
    fun trailheadChoice(steps: List<RouteStep>, sectionId: String): TrailheadChoice? {
        val s = byId[sectionId] ?: return null
        if (steps.any { it.sectionId == sectionId }) return null
        val r = read(steps, s) as? Reading.Out ?: return null
        val node = nodeById[endOf(r.out.last())]?.takeIf { it.trailhead } ?: return null
        val nodes = nodes(steps)
        val junction = nodes[r.at]
        val goalAt = goal?.let(nodes::lastIndexOf) ?: -1

        val start = if (!outAndBack || r.at <= goalAt) backwards(r.out) + steps.drop(r.at) else null

        val finish = if (outAndBack && goalAt >= 0) {
            val onWayOut = (goalAt until nodes.size).firstOrNull { nodes[it] == junction }
            if (onWayOut != null) {
                steps.take(onWayOut) + r.out
            } else {
                val j = (0 until goalAt).last { nodes[it] == junction }
                steps.take(goalAt) + dropOutAndBack(backwards(steps.subList(j, goalAt))) + r.out
            }
        } else {
            steps.take(nodes.lastIndexOf(junction)) + r.out
        }
        return TrailheadChoice(node, start, finish)
    }

    /**
     * Where the way out starts, as a step index, on an out-and-back trek given a
     * different finish: the last time the route reaches the goal. Null when there
     * is no way out.
     */
    fun finishAt(steps: List<RouteStep>): Int? {
        if (!outAndBack) return null
        val g = nodes(steps).lastIndexOf(goal)
        return g.takeIf { it in 0 until steps.size }
    }

    /** No change may lose an out-and-back trek's goal: the walk is to it. */
    private fun keepsGoal(before: List<RouteStep>, after: List<RouteStep>) =
        !outAndBack || goal !in nodes(before) || goal in nodes(after)

    /** [chain] without the side trips in it: each section walked out and straight back. */
    private fun dropOutAndBack(chain: List<RouteStep>): List<RouteStep> {
        val out = ArrayList<RouteStep>()
        chain.forEach { step ->
            val last = out.lastOrNull()
            if (last != null && last.sectionId == step.sectionId && last.reversed != step.reversed) {
                out.removeAt(out.lastIndex)
            } else {
                out += step
            }
        }
        return out
    }

    /**
     * Takes off the side trip or loop that step [at] belongs to: the shortest run of
     * steps around it that starts and ends at the same node, widened while the
     * steps either side are the same section walked out and back. Null when there
     * is none, or it would be the whole route (a circular trek's own path).
     */
    private fun removeDetour(steps: List<RouteStep>, at: Int): List<RouteStep>? {
        for (len in 1 until steps.size) {
            for (i in (at - len + 1)..at) {
                var a = i
                var b = i + len - 1
                if (a < 0 || b >= steps.size || startOf(steps[a]) != endOf(steps[b])) continue
                while (a > 0 && b < steps.size - 1 &&
                    steps[a - 1].sectionId == steps[b + 1].sectionId &&
                    steps[a - 1].reversed != steps[b + 1].reversed
                ) {
                    a--
                    b++
                }
                if (b - a + 1 >= steps.size) return null
                return steps.take(a) + steps.drop(b + 1)
            }
        }
        return null
    }

    private fun <T> oriented(list: List<T>, step: RouteStep) =
        if (step.reversed) list.asReversed() else list

    /** The route as one line of [lon, lat], each join vertex once. */
    fun line(steps: List<RouteStep>): List<List<Double>> {
        val out = mutableListOf<List<Double>>()
        steps.forEach { step ->
            val coords = oriented(byId.getValue(step.sectionId).coords, step)
            out += if (out.isEmpty()) coords else coords.drop(1)
        }
        return out
    }

    /** The sections' profiles joined in walking order, for the elevation slider. */
    fun profile(steps: List<RouteStep>): List<TrekElevationPoint> {
        val out = mutableListOf<TrekElevationPoint>()
        steps.forEach { step ->
            val samples = oriented(byId.getValue(step.sectionId).profile, step)
                .filter { it.size >= 3 }
                .map { TrekElevationPoint(lat = it[0], lon = it[1], elevationM = it[2].toInt()) }
            out += if (out.isEmpty()) samples else samples.drop(1)
        }
        return out
    }

    fun km(steps: List<RouteStep>): Double = steps.sumOf { byId.getValue(it.sectionId).km }

    /** The way in and the way out, split where the way out starts ([finishAt]). */
    fun split(steps: List<RouteStep>): Pair<List<RouteStep>, List<RouteStep>> =
        finishAt(steps)?.let { steps.take(it) to steps.drop(it) } ?: (steps to emptyList())

    fun climbM(steps: List<RouteStep>): Int = steps.sumOf {
        val s = byId.getValue(it.sectionId)
        if (it.reversed) s.descentM else s.climbM
    }

    /**
     * How far along the route a point [atKm] into [sectionId] is: the length of the
     * steps before that section, plus how far into it. Null when the section is not
     * on the route. A side trip is walked out and back; its POIs count on the way out.
     */
    fun kmAlong(steps: List<RouteStep>, sectionId: String, atKm: Double): Double? {
        var before = 0.0
        for (step in steps) {
            val s = byId.getValue(step.sectionId)
            if (step.sectionId == sectionId) {
                val into = atKm.coerceIn(0.0, s.km)
                return before + if (step.reversed) s.km - into else into
            }
            before += s.km
        }
        return null
    }

    /** Sections the route does not use: drawn lighter, and tappable. */
    fun others(steps: List<RouteStep>): List<RouteSection> {
        val used = steps.mapTo(HashSet()) { it.sectionId }
        return routes.sections.filter { it.id !in used }
    }

    /**
     * The section of [candidates] nearest to a tap, if one is within [maxM] metres.
     * Measured on a flat projection around the tap, which at these distances is
     * exact to well under a metre.
     */
    fun nearestSection(lon: Double, lat: Double, maxM: Double, candidates: List<RouteSection>): String? {
        val mPerDegLat = 111_320.0
        val mPerDegLon = mPerDegLat * cos(lat * PI / 180.0)
        fun xy(p: List<Double>) = (p[0] - lon) * mPerDegLon to (p[1] - lat) * mPerDegLat

        var best: Pair<String, Double>? = null
        candidates.forEach { s ->
            s.coords.zipWithNext().forEach { (a, b) ->
                val (ax, ay) = xy(a)
                val (bx, by) = xy(b)
                val dx = bx - ax
                val dy = by - ay
                val len2 = dx * dx + dy * dy
                val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
                val d = hypot(ax + t * dx, ay + t * dy)
                if (d <= maxM && (best == null || d < best!!.second)) best = s.id to d
            }
        }
        return best?.first
    }

    /** Every section, as a GeoJSON geometry of its own, for map tiles and framing. */
    fun allLines(): List<List<List<Double>>> = routes.sections.map { it.coords }.filter { it.size >= 2 }

    /** [minLon, minLat, maxLon, maxLat] over every section. */
    fun boundingBox(): List<Double> {
        val points = routes.sections.flatMap { it.coords }.filter { it.size >= 2 }
        if (points.isEmpty()) return emptyList()
        return listOf(
            points.minOf { it[0] }, points.minOf { it[1] },
            points.maxOf { it[0] }, points.maxOf { it[1] }
        )
    }
}
