package com.via.himalaya.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.via.himalaya.MainActivity
import com.via.himalaya.domain.HikeKeepAlive
import com.via.himalaya.domain.HikeRecorder
import com.via.himalaya.domain.HikeRecording
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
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
            recorder.stop()           // the watch below stops the service
            if (watch == null) stopSelf()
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
            recorder.stop()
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
                    .distinctUntilChangedBy { it?.navigatorTrekId }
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
                recording?.let { putExtra(MainActivity.EXTRA_OPEN_TREK_ID, it.trekId) }
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, HikeRecordingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Recording your hike")
            .setContentText(recording?.let { "On ${it.trekName}" } ?: "Starting…")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "HikeRecordingService"
        private const val CHANNEL_ID = "hike_recording_channel"
        private const val NOTIFICATION_ID = 1002
        private const val ACTION_STOP = "com.via.himalaya.action.STOP_HIKE"

        private fun createChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Hike recording",
                NotificationManager.IMPORTANCE_LOW          // no sound, no pop-up
            ).apply { description = "Shows while a hike is being recorded" }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}

/** Starts [HikeRecordingService] when a hike starts; it stops itself when the hike ends. */
class AndroidHikeKeepAlive(private val context: Context) : HikeKeepAlive {
    override fun start(trekName: String) {
        ContextCompat.startForegroundService(context, Intent(context, HikeRecordingService::class.java))
    }
}
