package com.via.himalaya.data.local

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabaseConstructor
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.via.himalaya.data.models.NavigatorTrek


@Database(
    entities = [NavigatorTrek::class],
    version = 1
)
@ConstructedBy(NavigatorDatabaseConstructor::class)
@TypeConverters(
    PointListTypeConverter::class
)
abstract class NavigatorDatabase : RoomDatabase() {

    abstract val navigatorDao: NavigatorDao

    companion object {
        const val DATABASE_NAME = "navigator_db"
    }

}

/** Room generates the actual constructor per platform; needed for iOS (non-Android) builds. */
@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object NavigatorDatabaseConstructor : RoomDatabaseConstructor<NavigatorDatabase> {
    override fun initialize(): NavigatorDatabase
}
