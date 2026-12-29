package com.via.himalaya.ui.screens

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.gms.common.api.ResolvableApiException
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
import com.via.himalaya.data.models.Loc
import com.via.himalaya.presentation.recorder.TrailRecorderState
import com.via.himalaya.presentation.recorder.TrailRecorderViewModel
import com.via.himalaya.util.PermissionUtil
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Profile > Record a trail: a light map at the phone's position, a short check
 * of what keeps a recording alive, then Start. Once started the guide can put
 * the phone away; stopping takes a three-second hold, so a pocket cannot do it.
 */
@Composable
fun TrailRecorderScreenRoot(
    viewModel: TrailRecorderViewModel,
    resume: Boolean,
    onBack: () -> Unit,
    onOpenTrails: () -> Unit,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    // Bumped when the screen comes back (from Settings, say), so the checks re-read.
    var checksVersion by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) checksVersion++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val checks = remember(checksVersion) { readChecks(context) }

    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        checksVersion++
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true) viewModel.locate()
    }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { checksVersion++ }

    fun askLocation() = locationLauncher.launch(
        arrayOf(PermissionUtil.PERMISSION_LOCATION, PermissionUtil.PERMISSION_LOCATION_PRECISE)
    )

    fun askNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(Unit) {
        if (PermissionUtil.hasLocationPermission(context)) viewModel.locate() else askLocation()
    }

    // From the "Recording stopped" alert: once per visit, not again on rotation.
    var resumeHandled by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(resume) {
        if (resume && !resumeHandled) {
            resumeHandled = true
            viewModel.resumeWhenReady()
        }
    }

    LaunchedEffect(state.locationSettingOff) {
        val exception = state.locationSettingOff?.exception as? ResolvableApiException ?: return@LaunchedEffect
        activity?.let { exception.startResolutionForResult(it, 101) }
    }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbar.showSnackbar(message, withDismissAction = true)
        viewModel.clearMessage()
    }

    TrailRecorderScreen(
        state = state,
        checks = checks,
        snackbar = snackbar,
        onBack = onBack,
        onOpenTrails = onOpenTrails,
        onAllowLocation = ::askLocation,
        onAllowNotifications = ::askNotifications,
        onFixBattery = { openBatterySettings(context) },
        onStart = {
            if (!PermissionUtil.hasLocationPermission(context)) askLocation() else viewModel.start()
        },
        onStop = viewModel::stop,
        onResume = viewModel::resume,
        onDiscard = viewModel::discardLost,
    )
}

/** What keeps a recording alive, read from the phone each time the screen shows. */
private data class RecorderChecks(
    val location: Boolean,
    val notifications: Boolean,
    /** The app's battery setting is "Unrestricted". */
    val batteryUnrestricted: Boolean,
)

private fun readChecks(context: Context): RecorderChecks {
    val notifications = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    val power = context.getSystemService(PowerManager::class.java)
    return RecorderChecks(
        location = PermissionUtil.hasLocationPermission(context),
        notifications = notifications,
        batteryUnrestricted = power?.isIgnoringBatteryOptimizations(context.packageName) == true,
    )
}

/**
 * The app's own "App battery usage" page (Allow background usage > Unrestricted),
 * one step closer than app info. Not a public Android action, so a phone without
 * it gets app info instead.
 */
private fun openBatterySettings(context: Context) {
    try {
        context.startActivity(
            Intent(ACTION_APP_BATTERY_USAGE, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (e: ActivityNotFoundException) {
        openAppSettings(context)
    } catch (e: SecurityException) {
        openAppSettings(context)
    }
}

/** Android Settings' own action for an app's battery page (hidden in the SDK). */
private const val ACTION_APP_BATTERY_USAGE = "android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL"

/**
 * The app's own settings page, where Battery > Unrestricted is. Asking Android
 * directly to exempt the app needs a permission Google Play restricts.
 */
private fun openAppSettings(context: Context) {
    context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}

@Composable
private fun TrailRecorderScreen(
    state: TrailRecorderState,
    checks: RecorderChecks,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onOpenTrails: () -> Unit,
    onAllowLocation: () -> Unit,
    onAllowNotifications: () -> Unit,
    onFixBattery: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onResume: () -> Unit,
    onDiscard: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        RecorderMap(
            here = state.recording?.lastLocation ?: state.currentLocation,
            trail = state.trail,
            modifier = Modifier.fillMaxSize(),
        )

        Surface(
            modifier = Modifier.padding(12.dp).align(Alignment.TopStart),
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 4.dp,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
        }

        // My trails. Hidden while recording, so the recording stays in front.
        if (!state.recordingTrail) {
            Surface(
                modifier = Modifier.padding(12.dp).align(Alignment.TopEnd),
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 4.dp,
            ) {
                IconButton(onClick = onOpenTrails) {
                    Icon(Icons.AutoMirrored.Filled.List, contentDescription = "My trails")
                }
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            SnackbarHost(snackbar)
            Card(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when {
                        state.recordingTrail -> RecordingPanel(state, onStop)
                        state.lostTrail != null -> LostPanel(state, onResume, onDiscard)
                        else -> StartPanel(
                            state, checks, onAllowLocation, onAllowNotifications, onFixBattery, onStart
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StartPanel(
    state: TrailRecorderState,
    checks: RecorderChecks,
    onAllowLocation: () -> Unit,
    onAllowNotifications: () -> Unit,
    onFixBattery: () -> Unit,
    onStart: () -> Unit,
) {
    Text("Record a trail", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
    Text(
        "Start, then put the phone away. It records all day and pauses the GPS while you stand still.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    CheckRow(checks.location, "Location allowed", "Allow", onAllowLocation, required = true)
    CheckRow(checks.notifications, "Notifications on (for the stopped alert)", "Allow", onAllowNotifications)
    CheckRow(checks.batteryUnrestricted, "Battery: Unrestricted (optional)", "Open settings", onFixBattery)
    if (!checks.batteryUnrestricted) {
        Text(
            "In settings, tap the words Allow background usage (not the switch) and choose Unrestricted. On some phones: Battery > Unrestricted. Otherwise the phone may stop the recording.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (state.currentLocation == null && checks.location) {
        Text(
            if (state.locating) "Finding your location…" else "Waiting for GPS…",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Button(
        onClick = onStart,
        modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(12.dp),
    ) {
        Text("Start recording", style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
/** A failed [required] check shows red (recording cannot work without it); any other, amber. */
private fun CheckRow(
    ok: Boolean,
    label: String,
    action: String?,
    onAction: (() -> Unit)?,
    required: Boolean = false,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (ok) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            tint = when {
                ok -> Color(0xFF2E7D32)
                required -> Color(0xFFC62828)
                else -> Color(0xFFFFA000)
            },
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        if (!ok && action != null && onAction != null) {
            TextButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun RecordingPanel(state: TrailRecorderState, onStop: () -> Unit) {
    val recording = state.recording ?: return
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    val status = when {
        recording.paused -> "Paused while you stand still"
        recording.noSignal -> "Waiting for GPS"
        recording.lastFixAt == null -> "Waiting for the first GPS point…"
        else -> "Last point ${ago(now - recording.lastFixAt!!)}"
    }
    Text("Recording", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Stat(String.format(Locale.US, "%.2f km", recording.doneKm), "Distance")
        Stat(duration(now - recording.startedAt), "Time")
    }
    Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(
        "You can lock the phone and put it away. If the recording ever stops, the phone will alert you.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    HoldToStopButton(onStop)
}

@Composable
private fun LostPanel(state: TrailRecorderState, onResume: () -> Unit, onDiscard: () -> Unit) {
    val lost = state.lostTrail ?: return
    Text("Recording stopped", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
    Text(
        "Your last trail recording stopped unexpectedly at " +
            String.format(Locale.US, "%.1f km", lost.doneKm) + ". Resume it to carry on the same trail.",
        style = MaterialTheme.typography.bodyMedium,
    )
    Button(onClick = onResume, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(12.dp)) {
        Text("Resume recording", style = MaterialTheme.typography.titleMedium)
    }
    OutlinedButton(onClick = onDiscard, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
        Text("Start a new trail instead")
    }
}

@Composable
private fun Stat(value: String, label: String) {
    Column {
        Text(value, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold))
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Stops only after a three-second hold; letting go early cancels. */
@Composable
private fun HoldToStopButton(onStop: () -> Unit) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.errorContainer)
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    val hold = scope.launch {
                        progress.animateTo(1f, tween(HOLD_TO_STOP_MS, easing = LinearEasing))
                        onStop()
                    }
                    tryAwaitRelease()
                    hold.cancel()
                    scope.launch { progress.snapTo(0f) }
                })
            },
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(progress.value)
                .background(MaterialTheme.colorScheme.error.copy(alpha = 0.6f))
        )
        Text(
            if (progress.value > 0f) "Keep holding…" else "Hold to stop",
            modifier = Modifier.align(Alignment.Center),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

/**
 * Mapbox's Outdoors map: drawn from vector data, far lighter to load than the
 * satellite imagery the trek maps use. With no signal it may stay blank; the
 * recorded line and the position are drawn regardless.
 */
@Composable
private fun RecorderMap(here: Loc?, trail: List<Loc>, modifier: Modifier) {
    val viewport = rememberMapViewportState()
    val trailSource = remember { GeoJsonSourceState(sourceId = "recorder-trail-source") }
    trailSource.data = GeoJSONData(lineGeoJson(trail))

    // Centres once on the first known position; after that the user pans freely.
    var centred by remember { mutableStateOf(false) }
    LaunchedEffect(here != null) {
        if (here == null || centred) return@LaunchedEffect
        centred = true
        viewport.setCameraOptions(
            CameraOptions.Builder().center(Point.fromLngLat(here.lon, here.lat)).zoom(15.0).build()
        )
    }

    MapboxMap(
        modifier = modifier,
        mapViewportState = viewport,
        style = { MapStyle(style = RECORDER_STYLE_URI) },
    ) {
        LineLayer(layerId = "recorder-trail-layer", sourceState = trailSource) {
            lineColor = ColorValue(Color(0xFFD84315))
            lineWidth = DoubleValue(5.0)
            lineJoin = LineJoinValue.ROUND
            lineCap = LineCapValue.ROUND
        }
        here?.let {
            CircleAnnotation(point = Point.fromLngLat(it.lon, it.lat)) {
                circleRadius = 9.0
                circleColor = Color(0xFF4285F4)
                circleStrokeWidth = 3.0
                circleStrokeColor = Color.White
            }
        }
    }
}

private fun lineGeoJson(trail: List<Loc>): String {
    if (trail.size < 2) return """{"type":"FeatureCollection","features":[]}"""
    val coordinates = trail.joinToString(",") { "[${it.lon},${it.lat}]" }
    return """{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[$coordinates]}}"""
}

private fun ago(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return when {
        seconds < 60 -> "${seconds}s ago"
        seconds < 3600 -> "${seconds / 60} min ago"
        else -> "${seconds / 3600} h ${seconds % 3600 / 60} min ago"
    }
}

private fun duration(ms: Long): String {
    val minutes = (ms / 60_000).coerceAtLeast(0)
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}

internal const val RECORDER_STYLE_URI = "mapbox://styles/mapbox/outdoors-v12"
private const val HOLD_TO_STOP_MS = 3_000
