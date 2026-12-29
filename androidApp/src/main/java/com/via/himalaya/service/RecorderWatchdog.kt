package com.via.himalaya.service

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.via.himalaya.MainActivity
import com.via.himalaya.domain.HikeRecorder
import com.via.himalaya.domain.RecordingKind
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

/**
 * The trail recorder's dead man's alarm. While a trail records, an alarm is
 * kept 5 minutes ahead, pushed on each time the recorder says it is working
 * (about once a minute). If the app dies, nobody pushes it: it goes off, finds
 * nothing recording, and shows "Recording stopped - tap to resume".
 *
 * An inexact alarm that may fire in Doze: no exact-alarm permission. With the
 * screen off the CPU sleeps and the recorder's own minute may not come round,
 * so the alarm also fires while all is well; it then finds the recording
 * running, wakes the location stream for a look, and is pushed on.
 *
 * Android delays an inexact alarm by up to about 3/4 of its delay (and more in
 * deep sleep), so the alert comes about 5 to 9 minutes after a kill. A crash
 * does not wait for it: [ViaHimalayaApplication] shows the alert at once.
 */
object RecorderWatchdog {

    private const val DELAY_MS = 5 * 60_000L
    private const val CHANNEL_ID = "recorder_alerts"
    private const val STOPPED_ID = 1003

    fun arm(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        alarms.setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + DELAY_MS,
            alarm(context)
        )
        // A recording running again: an old "stopped" alert is out of date.
        context.getSystemService(NotificationManager::class.java)?.cancel(STOPPED_ID)
    }

    fun disarm(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(alarm(context))
        context.getSystemService(NotificationManager::class.java)?.cancel(STOPPED_ID)
    }

    private fun alarm(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, RecorderAlarmReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /** Loud on purpose: the guide is not looking at the phone. */
    fun showStopped(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Recording alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Tells you when a trail recording has stopped"
                    enableVibration(true)
                }
            )
        }
        val open = PendingIntent.getActivity(
            context,
            3,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_OPEN_RECORDER, true)
                putExtra(MainActivity.EXTRA_RESUME_TRAIL, true)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Recording stopped")
            .setContentText("Tap to resume the trail recording")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        manager.notify(STOPPED_ID, notification)
    }
}

/** The watchdog's alarm: all well (push on) or the recording is gone (alert). */
class RecorderAlarmReceiver : BroadcastReceiver(), KoinComponent {
    override fun onReceive(context: Context, intent: Intent?) {
        val recorder: HikeRecorder = get()
        val current = recorder.recording.value
        when {
            current?.kind == RecordingKind.TRAIL -> recorder.tick()  // pushes the alarm on
            current == null -> RecorderWatchdog.showStopped(context)
            // A hike records: the trail is long gone and its alarm was not cancelled. Nothing to do.
        }
    }
}
