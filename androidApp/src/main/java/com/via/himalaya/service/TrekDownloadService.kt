package com.via.himalaya.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.via.himalaya.MainActivity
import com.via.himalaya.R
import com.via.himalaya.domain.DownloadGate
import com.via.himalaya.domain.Tracker
import com.via.himalaya.domain.repo.TrekRepository
import com.via.himalaya.util.Constants
import com.via.himalaya.util.Result
import com.via.himalaya.util.downloadFailureReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject

class TrekDownloadService : Service() {

    private val trekRepository: TrekRepository by inject()
    private val tracker: Tracker by inject()
    private val downloadGate: DownloadGate by inject()
    private val serviceScope = CoroutineScope(Dispatchers.IO + Job())
    private var downloadJob: Job? = null

    /** The trek this service is downloading; it holds [downloadGate] until the run ends. */
    private var activeTrekId: String? = null

    /** The newest start this service received, so the run's end stops the service whatever came after. */
    private var lastStartId = 0
    
    private lateinit var notificationManager: NotificationManager
    private var notificationBuilder: NotificationCompat.Builder? = null

    companion object {
        const val CHANNEL_ID = "trek_download_channel"
        const val NOTIFICATION_ID = 1001
        const val EXTRA_TREK_ID = "trek_id"
        const val EXTRA_TREK_NAME = "trek_name"
        
        fun startService(context: Context, trekId: String, trekName: String,) {
            val intent = Intent(context, TrekDownloadService::class.java).apply {
                putExtra(EXTRA_TREK_ID, trekId)
                putExtra(EXTRA_TREK_NAME, trekName)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val trekId = intent?.getStringExtra(EXTRA_TREK_ID)
        val trekName = intent?.getStringExtra(EXTRA_TREK_NAME) ?: "Trek"

        // One download at a time, app-wide. A second start (a double tap, or a
        // background update holding the gate) is turned away. It used to launch a
        // second job, which made Mapbox cancel the first, and the first job's
        // stopSelf() then killed the second ("z0 was cancelled").
        if (trekId == null || !downloadGate.tryClaim(trekId)) {
            // startForegroundService() must be answered with startForeground(),
            // even by a start that does no work.
            val current = notificationBuilder?.build() ?: createNotification(trekName, 0)
            startForeground(NOTIFICATION_ID, current)
            if (activeTrekId == null) stopSelf(startId)
            return START_NOT_STICKY
        }
        activeTrekId = trekId

        // Start foreground service with initial notification
        val notification = createNotification(trekName, 0)
        startForeground(NOTIFICATION_ID, notification)

        downloadJob = serviceScope.launch {
            try {
                downloadTrek(trekId, trekName)
            } catch (e: CancellationException) {
                // Android stopped the service: a stop, not a failure.
                tracker.track(Constants.Events.DOWNLOAD_CANCELLED, mapOf("trek_id" to trekId))
                downloadGate.release(trekId)
                throw e
            } catch (e: Exception) {
                trackFailed(trekId, e.message)
                updateNotification(trekName, -1, "Download failed: ${e.message}")
            }
            finishRun(trekId)
        }

        return START_NOT_STICKY
    }

    /**
     * Ends the run on the main thread, where starts arrive: the gate is given back
     * and the service stopped in one step, so a start cannot claim the gate and
     * then be stopped with this run. The final notification stays.
     */
    private suspend fun finishRun(trekId: String) = withContext(Dispatchers.Main) {
        downloadGate.release(trekId)
        activeTrekId = null
        stopForeground(STOP_FOREGROUND_DETACH)
        stopSelf(lastStartId)
    }

    private suspend fun downloadTrek(trekId: String, trekName: String) {
        val trekResult = trekRepository.getTrek(trekId)
        val startedAt = System.currentTimeMillis()
        if (trekResult !is Result.Success || trekResult.data == null) {
            trackFailed(trekId, "Error fetching trek details: ${trekResult.message}")
            updateNotification(trekName, -1, "Failed to fetch trek details")
            return
        }
        val trek = trekResult.data
        trek?.let {
            // Download trek offline with progress updates
            val result = trekRepository.downloadTrekOffline(trek) { progress ->
                val progressPercent = (progress * 100).toInt()
                updateNotification(trekName, progressPercent, "Downloading...")
            }
            // It used to say "Download complete!" whatever came back.
            if (result is Result.Success) {
                tracker.track(
                    Constants.Events.DOWNLOAD_COMPLETE,
                    mapOf(
                        "trek_id" to trekId,
                        "seconds" to ((System.currentTimeMillis() - startedAt) / 1000).toString()
                    )
                )
                updateNotification(trekName, 100, "Download complete!", done = true)
            } else {
                trackFailed(trekId, result.message)
                updateNotification(trekName, -1, "Download failed: ${result.message ?: "please try again"}")
            }

        }
    }

    /** [error] is the exact message; `reason` is its short code (no_network, timeout, map_tiles...). */
    private fun trackFailed(trekId: String, error: String?) = tracker.track(
        Constants.Events.DOWNLOAD_FAILED,
        mapOf(
            "trek_id" to trekId,
            "reason" to downloadFailureReason(error),
            // Firebase caps a parameter value at 100 characters.
            "error" to (error ?: "unknown").take(100)
        )
    )

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Trek Downloads",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Shows progress of trek downloads"
                setShowBadge(true)
                enableVibration(false)
                enableLights(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun createNotification(trekName: String, progress: Int): Notification? {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        notificationBuilder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Downloading $trekName")
            .setContentText(if (progress >= 0) "Progress: $progress%" else "Starting download...")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        
        // For Android 15+, set foreground service behavior to show notification immediately
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            notificationBuilder?.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        }

        if (progress in 0..100) {
            notificationBuilder?.setProgress(100, progress, false)
        } else {
            notificationBuilder?.setProgress(100, 0, true)
        }

        return notificationBuilder?.build()
    }

    /** [done] marks success: the notification stops being ongoing and can be swiped away. */
    private fun updateNotification(trekName: String, progress: Int, message: String? = null, done: Boolean = false) {
        val notification = notificationBuilder?.apply {
            setContentText(message ?: if (progress >= 0) "Progress: $progress%" else "Starting download...")
            if (done) {
                setProgress(0, 0, false)
                setOngoing(false)
                setAutoCancel(true)
                setSmallIcon(android.R.drawable.stat_sys_download_done)
            }
            if (done) {
                // already set above
            } else if (progress in 0..100) {
                setProgress(100, progress, false)
            } else if (progress == -1) {
                setProgress(0, 0, false)
                setOngoing(false)
            }
        }?.build()

        notification?.let {
            notificationManager.notify(NOTIFICATION_ID, it)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        downloadJob?.cancel()
        // The run gives the gate back when it ends; this covers a run cut short.
        activeTrekId?.let { downloadGate.release(it) }
    }
}
