package com.via.himalaya.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.via.himalaya.data.models.RecordedTrail
import com.via.himalaya.data.models.RecordedTrailSummary
import com.via.himalaya.data.models.TrailPoint
import com.via.himalaya.domain.trailKm
import kotlinx.coroutines.flow.Flow

@Dao
interface RecordedTrailDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(trail: RecordedTrail)

    @Query("SELECT id, startedAt, endedAt, km, pointCount, serverPoints FROM RecordedTrail ORDER BY startedAt DESC")
    fun observeSummaries(): Flow<List<RecordedTrailSummary>>

    @Query("SELECT id, startedAt, endedAt, km, pointCount, serverPoints FROM RecordedTrail WHERE id = :id")
    suspend fun summary(id: String): RecordedTrailSummary?

    @Query("SELECT * FROM RecordedTrail WHERE id = :id")
    suspend fun get(id: String): RecordedTrail?

    @Query("SELECT * FROM RecordedTrail WHERE id = :id")
    fun observe(id: String): Flow<RecordedTrail?>

    @Query("UPDATE RecordedTrail SET serverPoints = :serverPoints WHERE id = :id")
    suspend fun setServerPoints(id: String, serverPoints: Int)

    /**
     * Adds [newPoints] to the trail [id] keeps (or starts it), one point per
     * timestamp, in time order. A trail uploaded while still recording comes in
     * parts (the phone's recording restarts after each upload), and the server's
     * copy may be thinned: merging by time joins them without doubling.
     */
    @Transaction
    suspend fun merge(id: String, newPoints: List<TrailPoint>, serverPoints: Int? = null) {
        val old = get(id)
        val points = ((old?.points ?: emptyList()) + newPoints)
            .associateBy { it.t }
            .values
            .sortedBy { it.t }
        upsert(
            RecordedTrail(
                id = id,
                startedAt = points.firstOrNull()?.t ?: 0L,
                endedAt = points.lastOrNull()?.t ?: 0L,
                km = trailKm(points),
                pointCount = points.size,
                serverPoints = serverPoints ?: old?.serverPoints ?: 0,
                points = points,
            )
        )
    }
}
