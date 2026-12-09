package com.via.himalaya.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.via.himalaya.data.models.NavigatorTrek
import com.via.himalaya.data.models.Point

@Dao
interface NavigatorDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTrek(trek: NavigatorTrek)

    @Query("SELECT * FROM NavigatorTrek")
    suspend fun getAllNavigatorTreks(): List<NavigatorTrek>

    @Query("SELECT * FROM NavigatorTrek WHERE id = :id")
    suspend fun getNavigatorTrekById(id: String): NavigatorTrek?

    @Query("DELETE FROM NavigatorTrek WHERE id = :id")
    suspend fun deleteTrek(id: String)

    /**
     * Adds [newPoints] to the hike [trek] names. A hike that is not on the phone
     * any more - uploaded and deleted while it was still being recorded - is
     * started again from [trek] with just these points: the server keeps what
     * it already has, since an upload only replaces its own time range.
     */
    @Transaction
    suspend fun appendPoints(trek: NavigatorTrek, newPoints: List<Point>) {
        val base = getNavigatorTrekById(trek.id) ?: trek.copy(points = emptyList())
        insertTrek(base.copy(points = (base.points ?: emptyList()) + newPoints))
    }

    /**
     * Deletes a hike once it is uploaded, unless points were added since: those
     * go up on the next sync, which re-sends the whole hike.
     */
    @Transaction
    suspend fun deleteIfUnchanged(id: String, uploadedPoints: Int) {
        val trek = getNavigatorTrekById(id) ?: return
        if ((trek.points?.size ?: 0) == uploadedPoints) deleteTrek(id)
    }

}