package com.via.himalaya.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mapbox.geojson.Point
import com.mapbox.maps.CameraOptions
import com.mapbox.maps.extension.compose.MapboxMap
import com.mapbox.maps.extension.compose.animation.viewport.rememberMapViewportState
import com.mapbox.maps.extension.compose.annotation.generated.CircleAnnotation
import com.mapbox.maps.extension.compose.style.ColorValue
import com.mapbox.maps.extension.compose.style.DoubleValue
import com.mapbox.maps.extension.compose.style.MapStyle
import com.mapbox.maps.extension.compose.style.layers.generated.LineCapValue
import com.mapbox.maps.extension.compose.style.layers.generated.LineJoinValue
import com.mapbox.maps.extension.compose.style.layers.generated.LineLayer
import com.mapbox.maps.extension.compose.style.sources.GeoJSONData
import com.mapbox.maps.extension.compose.style.sources.generated.GeoJsonSourceState
import com.via.himalaya.data.models.RecordedTrail
import com.via.himalaya.data.models.RecordedTrailSummary
import com.via.himalaya.data.models.TrailPoint
import com.via.himalaya.presentation.recorder.RecordedTrailsViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max

/** "My trails": the user's recorded trails, from the phone, brought up to date on open. */
@Composable
fun RecordedTrailsScreenRoot(
    viewModel: RecordedTrailsViewModel,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val trails by viewModel.trails.collectAsState()
    val state by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { viewModel.refresh() }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("My trails", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
        }
        if (state.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.notice?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        val list = trails
        when {
            list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            list.isEmpty() -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    if (state.refreshing) "Looking for your trails…" else "No trails yet. Trails you record show here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(list, key = { it.id }) { trail -> TrailRow(trail) { onOpen(trail.id) } }
            }
        }
    }
}

@Composable
private fun TrailRow(trail: RecordedTrailSummary, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(dateTime(trail.startedAt), style = MaterialTheme.typography.titleMedium)
                Text(
                    summaryLine(trail.km, trail.startedAt, trail.endedAt),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}

/** One trail on the map, from the phone's copy (works offline). */
@Composable
fun RecordedTrailScreenRoot(
    viewModel: RecordedTrailsViewModel,
    trailId: String,
    onBack: () -> Unit,
) {
    val flow = remember(trailId) { viewModel.trail(trailId) }
    val trail by flow.collectAsState(initial = null)

    Box(Modifier.fillMaxSize()) {
        TrailMap(trail?.points.orEmpty(), Modifier.fillMaxSize())

        Surface(
            modifier = Modifier.statusBarsPadding().padding(12.dp).align(Alignment.TopStart),
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 4.dp,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
        }

        trail?.let { TrailCard(it, Modifier.align(Alignment.BottomCenter)) }
    }
}

@Composable
private fun TrailCard(trail: RecordedTrail, modifier: Modifier) {
    Card(
        modifier = modifier.fillMaxWidth().padding(12.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                dateTime(trail.startedAt),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            )
            Text(summaryLine(trail.km, trail.startedAt, trail.endedAt), style = MaterialTheme.typography.bodyLarge)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(START_COLOR)
                Text(" Start", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.width(16.dp))
                Dot(END_COLOR)
                Text(" End", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun Dot(color: Color) {
    Surface(shape = RoundedCornerShape(50), color = color, modifier = Modifier.size(10.dp)) {}
}

@Composable
private fun TrailMap(points: List<TrailPoint>, modifier: Modifier) {
    val viewport = rememberMapViewportState()
    val source = remember { GeoJsonSourceState(sourceId = "saved-trail-source") }
    source.data = GeoJSONData(trailGeoJson(points))

    // Fits the whole trail once its points are known.
    LaunchedEffect(points.isNotEmpty()) {
        if (points.isEmpty()) return@LaunchedEffect
        viewport.setCameraOptions(fitCamera(points))
    }

    MapboxMap(
        modifier = modifier,
        mapViewportState = viewport,
        style = { MapStyle(style = RECORDER_STYLE_URI) },
    ) {
        LineLayer(layerId = "saved-trail-layer", sourceState = source) {
            lineColor = ColorValue(Color(0xFFD84315))
            lineWidth = DoubleValue(5.0)
            lineJoin = LineJoinValue.ROUND
            lineCap = LineCapValue.ROUND
        }
        points.firstOrNull()?.let { marker(it, START_COLOR) }
        if (points.size > 1) points.last().let { marker(it, END_COLOR) }
    }
}

@Composable
private fun marker(point: TrailPoint, color: Color) {
    CircleAnnotation(point = Point.fromLngLat(point.lon, point.lat)) {
        circleRadius = 8.0
        circleColor = color
        circleStrokeWidth = 3.0
        circleStrokeColor = Color.White
    }
}

/**
 * Centre and zoom that show every point, worked out from the bounds: about
 * 280 dp of map across the trail's width and 300 dp down its height (the card
 * covers the bottom), so no map callback is needed.
 */
private fun fitCamera(points: List<TrailPoint>): CameraOptions {
    val minLat = points.minOf { it.lat }
    val maxLat = points.maxOf { it.lat }
    val minLon = points.minOf { it.lon }
    val maxLon = points.maxOf { it.lon }
    val centreLat = (minLat + maxLat) / 2
    val lonSpan = max(maxLon - minLon, 1e-4)
    // Degrees of latitude are taller than longitude on the map by 1/cos(lat).
    val latSpan = max(maxLat - minLat, 1e-4) / cos(Math.toRadians(centreLat))
    // At zoom z the world is 512 * 2^z dp wide.
    val zoomLon = log2(280.0 * 360 / (512 * lonSpan))
    val zoomLat = log2(300.0 * 360 / (512 * latSpan))
    return CameraOptions.Builder()
        // Shifted down a little so the line sits above the card.
        .center(Point.fromLngLat((minLon + maxLon) / 2, centreLat - (maxLat - minLat) * 0.25))
        .zoom(minOf(zoomLon, zoomLat, 16.0))
        .build()
}

private fun log2(x: Double) = ln(x) / ln(2.0)

private fun trailGeoJson(points: List<TrailPoint>): String {
    if (points.size < 2) return """{"type":"FeatureCollection","features":[]}"""
    val coordinates = points.joinToString(",") { "[${it.lon},${it.lat}]" }
    return """{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[$coordinates]}}"""
}

private fun dateTime(ms: Long): String =
    if (ms <= 0) "Unknown date" else SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault()).format(Date(ms))

private fun summaryLine(km: Double, startedAt: Long, endedAt: Long): String {
    val minutes = ((endedAt - startedAt) / 60_000).coerceAtLeast(0)
    val time = if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
    return String.format(Locale.US, "%.1f km · %s", km, time)
}

private val START_COLOR = Color(0xFF2E7D32)
private val END_COLOR = Color(0xFFC62828)
