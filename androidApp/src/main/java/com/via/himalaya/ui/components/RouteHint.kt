package com.via.himalaya.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Modifier
import com.mapbox.geojson.Point
import com.mapbox.maps.ViewAnnotationAnchor
import com.mapbox.maps.extension.compose.MapboxMapScope
import com.mapbox.maps.extension.compose.annotation.ViewAnnotation
import com.mapbox.maps.viewannotation.annotationAnchor
import com.mapbox.maps.viewannotation.geometry
import com.mapbox.maps.viewannotation.viewAnnotationOptions
import kotlinx.coroutines.delay

/** How long the route hint stays up (the user's choice, 2026-11-27). */
const val ROUTE_HINT_MS = 3_000L
private const val FADE_MS = 300

private val PIN_COLOR = Color(0xFF4285F4)

/**
 * The one-time route hint's pin: a bubble saying the lighter path can be added,
 * over a pin standing on it at [point] ([lon, lat]). Fades in, stays
 * [ROUTE_HINT_MS], fades out, then calls [onGone]. The screen pulses the lighter
 * paths for the same time (TrekMap's highlightOtherPaths).
 */
@Composable
fun MapboxMapScope.RouteHintPin(point: List<Double>, onGone: () -> Unit) {
    var visible by remember { mutableStateOf(false) }
    val gone by rememberUpdatedState(onGone)

    LaunchedEffect(point) {
        visible = true
        delay(ROUTE_HINT_MS)
        visible = false
        delay(FADE_MS.toLong())
        gone()
    }

    ViewAnnotation(
        options = viewAnnotationOptions {
            geometry(Point.fromLngLat(point[0], point[1]))
            annotationAnchor { anchor(ViewAnnotationAnchor.BOTTOM) }
            allowOverlap(true)
        }
    ) {
        // Always laid out at full size and faded by alpha: a view annotation is
        // measured when it is added, so content that starts empty (as
        // AnimatedVisibility does) can leave it zero-sized and never seen.
        val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(FADE_MS), label = "route-hint")
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.alpha(alpha)
        ) {
            Text(
                text = "Tap to add this to your route",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black.copy(alpha = 0.78f))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
            Icon(
                imageVector = Icons.Filled.LocationOn,
                contentDescription = null,
                tint = PIN_COLOR,
                modifier = Modifier.size(36.dp)
            )
        }
    }
}
