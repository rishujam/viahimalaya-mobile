package com.via.himalaya.data.local

import androidx.room.TypeConverter
import com.via.himalaya.data.models.TrailPoint
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object TrailPointListTypeConverter {

    @TypeConverter
    fun fromString(value: String): List<TrailPoint> = Json.decodeFromString(value)

    @TypeConverter
    fun fromList(value: List<TrailPoint>): String = Json.encodeToString(value)
}
