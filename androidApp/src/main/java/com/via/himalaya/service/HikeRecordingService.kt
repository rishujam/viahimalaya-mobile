package com.via.himalaya.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.via.himalaya.MainActivity
import com.via.himalaya.R
import com.via.himalaya.domain.HikeKeepAlive
import com.via.himalaya.domain.HikeRecorder
import com.via.himalaya.domain.HikeRecording
import com.via.himalaya.domain.RecordingKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt
import org.koin.android.ext.android.inject

/**
 * Keeps the app running while a hike records, screen off or app swiped away.
 *
 * A foreground service of type location: Android lets it keep receiving
 * location with only the "while using the app" permission, because the user
 * starts it from the open app. The recording itself is [HikeRecorder]'s; this
 * holds the notification (with Stop) and ends when the recording does.
 */
class HikeRecordingService : Service() {

    private val recorder: HikeRecorder by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watch: Job? = null

    override fun onCreate() {
        super.onCreate()
        createChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            recorder.stop("notification")  // the watch below stops the service
            if (watch == null) stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_REPOST) {
            // Android 14+ lets the user swipe a foreground notification away; the
            // recording carries on, so the notification (and its Stop) comes back.
            val current = recorder.recording.value
            if (current != null && watch != null) {
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, notification(current))
            } else if (watch == null) {
                stopSelf()
            }
            return START_NOT_STICKY
        }

        val recording = recorder.recording.value
        try {
            // Answers startForegroundService() within its few seconds, even when
            // there is nothing to record, or Android ends the app.
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification(recording),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                } else 0
            )
        } catch (e: Exception) {
            // Location permission withdrawn, or Android refused a start from the
            // background: the hike cannot be kept alive, so it is not kept at all.
            Log.w(TAG, "Could not keep the hike recording alive", e)
            recorder.stop("keep_alive_failed")
            stopSelf()
            return START_NOT_STICKY
        }
        if (recording == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (watch == null) {
            watch = scope.launch {
                recorder.recording
                    // A new notification each 0.1 km of progress, on or off the trail,
                    // and (a trail) paused or waiting for GPS.
                    .distinctUntilChangedBy {
                        it?.let { r ->
                            listOf(r.navigatorTrekId, (r.doneKm * 10).roundToInt(), r.offTrail, r.paused, r.noSignal)
                        }
                    }
                    .collect { current ->
                        if (current == null) {
                            ServiceCompat.stopForeground(this@HikeRecordingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        } else {
                            getSystemService(NotificationManager::class.java)
                                .notify(NOTIFICATION_ID, notification(current))
                        }
                    }
            }
        }
        // Not sticky: a process Android killed has lost the recording with it, so a
        // restarted service would have nothing to keep alive.
        return START_NOT_STICKY
    }

    private fun notification(recording: HikeRecording?): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                when (recording?.kind) {
                    RecordingKind.TRAIL -> putExtra(MainActivity.EXTRA_OPEN_RECORDER, true)
                    RecordingKind.HIKE -> putExtra(MainActivity.EXTRA_OPEN_TREK_ID, recording.trekId)
                    null -> Unit
                }
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, HikeRecordingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val repost = PendingIntent.getService(
            this,
            2,
            Intent(this, HikeRecordingService::class.java).setAction(ACTION_REPOST),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        if (recording?.kind == RecordingKind.TRAIL) return trailNotification(recording, open, repost)
        val title = recording?.trekName ?: "Starting your hike…"
        val text = progressText(recording)
        val total = recording?.routeKm ?: 0.0
        val progress = if (total > 0) ((recording!!.doneKm / total) * PROGRESS_MAX).roundToInt()
            .coerceIn(0, PROGRESS_MAX) else null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && progress != null) {
            return liveNotification(title, text, progress, recording!!, open, stop, repost)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setDeleteIntent(repost)
            .apply { if (progress != null) setProgress(PROGRESS_MAX, progress, false) }
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    /**
     * Android 16's progress notification: one bar from the start to the end of the
     * way in, with the hiker's marker on it. It asks to be promoted to a Live
     * Update (status bar chip, top of the lock screen); Android decides.
     */
    @android.annotation.TargetApi(Build.VERSION_CODES.BAKLAVA)
    private fun liveNotification(
        title: String,
        text: String,
        progress: Int,
        recording: HikeRecording,
        open: PendingIntent,
        stop: PendingIntent,
        repost: PendingIntent,
    ): Notification {
        val style = Notification.ProgressStyle()
            .setStyledByProgress(true)
            .setProgressSegments(
                listOf(Notification.ProgressStyle.Segment(PROGRESS_MAX).setColor(TRAIL_GREEN))
            )
            .setProgressTrackerIcon(Icon.createWithResource(this, R.mipmap.ic_logo_round))  // the app logo marks the hiker
            .setProgress(progress)
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setStyle(style)
            .setShortCriticalText(km(recording.doneKm) + " km")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null as Icon?, "Stop", stop).build())
            .setDeleteIntent(repost)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addExtras(android.os.Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
            .build()
    }

    /**
     * A trail recording's notification: the distance and its state, with the
     * time of the last point (Android shows it as "5m"). No Stop button, so a
     * tap in a pocket cannot end it: stopping is a long press in the app.
     */
    private fun trailNotification(
        recording: HikeRecording,
        open: PendingIntent,
        repost: PendingIntent,
    ): Notification {
        val distance = "${km(recording.doneKm)} km"
        val text = when {
            recording.paused -> "$distance · Paused while you stand still"
            recording.noSignal -> "$distance · Waiting for GPS"
            else -> "$distance recorded"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Recording a trail")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(open)
            .setDeleteIntent(repost)
            .setWhen(recording.lastFixAt ?: recording.startedAt)
            .setShowWhen(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    /** "4.2 of 9.8 km"; "Off trail · ..." away from the route; "Recording" with no route. */
    private fun progressText(recording: HikeRecording?): String {
        if (recording == null) return "Starting…"
        if (recording.routeKm <= 0) return "Recording your hike"
        val of = "${km(recording.doneKm)} of ${km(recording.routeKm)} km"
        return if (recording.offTrail) "Off trail · $of" else of
    }

    private fun km(value: Double) = String.format(Locale.US, "%.1f", value)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "HikeRecordingService"
        /**
         * Default importance, so the notification shows on the lock screen: Android
         * hides low-importance ("silent") ones there. Sound and vibration are off, so
         * it still makes no noise and does not pop up. A new id because a channel's
         * importance cannot change once created.
         */
        private const val CHANNEL_ID = "hike_recording_live"
        /** The old low-importance channel, removed so Settings does not list two. */
        private const val OLD_CHANNEL_ID = "hike_recording_channel"
        private const val NOTIFICATION_ID = 1002
        private const val ACTION_STOP = "com.via.himalaya.action.STOP_HIKE"
        private const val ACTION_REPOST = "com.via.himalaya.action.REPOST_HIKE_NOTIFICATION"
        private const val PROGRESS_MAX = 1000
        private val TRAIL_GREEN = Color.rgb(0x2E, 0x7D, 0x32)
        /** Notification.EXTRA_REQUEST_PROMOTED_ONGOING, public from Android 16 QPR1. */
        private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

        private fun createChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(NotificationManager::class.java)
            // A user who turned the old channel off keeps it off on the new one.
            val wasBlocked = manager.getNotificationChannel(OLD_CHANNEL_ID)
                ?.importance == NotificationManager.IMPORTANCE_NONE
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Hike recording",
                if (wasBlocked) NotificationManager.IMPORTANCE_NONE else NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Shows your trek progress while a hike is being recorded"
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(channel)
            manager.deleteNotificationChannel(OLD_CHANNEL_ID)
        }
    }
}

/**
 * Starts [HikeRecordingService] when a hike starts; it stops itself when the hike
 * ends. A trail also gets the dead man's alarm ([RecorderWatchdog]).
 */
class AndroidHikeKeepAlive(private val context: Context) : HikeKeepAlive {
    override fun start(trekName: String) {
        ContextCompat.startForegroundService(context, Intent(context, HikeRecordingService::class.java))
    }

    override fun alive(kind: RecordingKind) {
        if (kind == RecordingKind.TRAIL) RecorderWatchdog.arm(context)
    }

    override fun stopped() = RecorderWatchdog.disarm(context)
}
