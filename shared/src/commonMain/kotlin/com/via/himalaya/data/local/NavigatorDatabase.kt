package com.via.himalaya.data.local

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabaseConstructor
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.via.himalaya.data.models.NavigatorTrek
import com.via.himalaya.data.models.RecordedTrail


@Database(
    entities = [NavigatorTrek::class, RecordedTrail::class],
    version = 2
)
@ConstructedBy(NavigatorDatabaseConstructor::class)
@TypeConverters(
    PointListTypeConverter::class,
    TrailPointListTypeConverter::class,
)
abstract class NavigatorDatabase : RoomDatabase() {

    abstract val navigatorDao: NavigatorDao
    abstract val recordedTrailDao: RecordedTrailDao

    companion object {
        const val DATABASE_NAME = "navigator_db"

        /** Adds "My trails" (RecordedTrail). Recordings on the phone are untouched. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(CREATE_RECORDED_TRAIL)
            }
        }

        /** As Room generates it (schemas/.../NavigatorDatabase/2.json). */
        private const val CREATE_RECORDED_TRAIL = "CREATE TABLE IF NOT EXISTS `RecordedTrail` (`id` TEXT NOT NULL, `startedAt` INTEGER NOT NULL, `endedAt` INTEGER NOT NULL, `km` REAL NOT NULL, `pointCount` INTEGER NOT NULL, `serverPoints` INTEGER NOT NULL, `points` TEXT NOT NULL, PRIMARY KEY(`id`))"
    }

}

/** Room generates the actual constructor per platform; needed for iOS (non-Android) builds. */
@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object NavigatorDatabaseConstructor : RoomDatabaseConstructor<NavigatorDatabase> {
    override fun initialize(): NavigatorDatabase
}
