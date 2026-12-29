package com.via.himalaya.data.repository

import com.via.himalaya.data.local.RecordedTrailDao
import com.via.himalaya.data.models.RecordedTrail
import com.via.himalaya.data.models.RecordedTrailSummary
import com.via.himalaya.data.models.TrailPoint
import com.via.himalaya.domain.trailKm
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** "My trails": a kept trail joins its parts by time, and its length counts as the recorder's. */
class RecordedTrailKeepTest {

    class FakeRecordedTrailDao : RecordedTrailDao {
        val rows = MutableStateFlow<Map<String, RecordedTrail>>(emptyMap())
        override suspend fun upsert(trail: RecordedTrail) { rows.value = rows.value + (trail.id to trail) }
        override fun observeSummaries(): Flow<List<RecordedTrailSummary>> =
            rows.map { m -> m.values.sortedByDescending { it.startedAt }.map(::summaryOf) }
        override suspend fun summary(id: String) = rows.value[id]?.let(::summaryOf)
        override suspend fun get(id: String) = rows.value[id]
        override fun observe(id: String): Flow<RecordedTrail?> = rows.map { it[id] }
        override suspend fun setServerPoints(id: String, serverPoints: Int) {
            rows.value[id]?.let { upsert(it.copy(serverPoints = serverPoints)) }
        }
        private fun summaryOf(t: RecordedTrail) =
            RecordedTrailSummary(t.id, t.startedAt, t.endedAt, t.km, t.pointCount, t.serverPoints)
    }

    /** Points 0.0001 deg of latitude apart (about 11 m), one a second. */
    private fun walk(from: Int, until: Int) = (from until until).map {
        TrailPoint(lat = 30.0 + it * 0.0001, lon = 79.0, t = 1_000L * it, acc = 5.0)
    }

    @Test
    fun `parts of a trail join by time without doubling`() = runBlocking {
        val dao = FakeRecordedTrailDao()
        dao.merge("a", walk(0, 10))
        dao.merge("a", walk(5, 20))        // overlaps 5..9
        val trail = assertNotNull(dao.get("a"))
        assertEquals(20, trail.pointCount)
        assertEquals(0L, trail.startedAt)
        assertEquals(19_000L, trail.endedAt)
        assertEquals((0 until 20).map { 1_000L * it }, trail.points.map { it.t })
    }

    @Test
    fun `server points are kept until told otherwise`() = runBlocking {
        val dao = FakeRecordedTrailDao()
        dao.merge("a", walk(0, 10), serverPoints = 10)
        dao.merge("a", walk(10, 12))
        assertEquals(10, dao.get("a")?.serverPoints)
    }

    @Test
    fun `length skips jitter and inaccurate fixes`() {
        val steps = walk(0, 11)                                  // 10 steps of ~11 m
        val km = trailKm(steps)
        assertTrue(km in 0.10..0.12, "km=$km")
        val jitter = List(20) { TrailPoint(lat = 30.0, lon = 79.0 + it * 1e-6, t = it.toLong(), acc = 5.0) }
        assertEquals(0.0, trailKm(jitter))
        val bad = steps + TrailPoint(lat = 31.0, lon = 79.0, t = 99_999L, acc = 200.0)
        assertEquals(km, trailKm(bad))
    }
}
