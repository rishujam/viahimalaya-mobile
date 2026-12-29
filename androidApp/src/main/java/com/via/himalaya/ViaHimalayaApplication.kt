package com.via.himalaya

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.Application
import android.os.Build
import android.util.Log
import com.via.himalaya.data.remote.ApiConfig
import com.via.himalaya.di.initKoin
import com.via.himalaya.domain.NetworkMonitor
import com.via.himalaya.domain.HikeKeepAlive
import com.via.himalaya.domain.HikeRecorder
import com.via.himalaya.domain.RecordingJournal
import com.via.himalaya.domain.RecordingKind
import com.via.himalaya.service.RecorderWatchdog
import com.via.himalaya.service.AndroidHikeKeepAlive
import com.via.himalaya.domain.PhotoStore
import com.via.himalaya.domain.Tracker
import com.via.himalaya.domain.repo.AuthRepository
import com.via.himalaya.service.TrekUpgradeJobService
import com.via.himalaya.util.AndroidPhotoStore
import com.via.himalaya.util.NetworkUtil
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.android.ext.koin.androidApplication
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

class ViaHimalayaApplication : Application() {

    private val tracker: Tracker by inject()
    private val authRepository: AuthRepository by inject()
    private val journal: RecordingJournal by inject()
    private val recorder: HikeRecorder by inject()
    
    override fun onCreate() {
        super.onCreate()
        Log.d("ViaHimalaya", "🚀 ViaHimalaya Application Starting...")
        
        // Initialize Koin (Mapbox TileStore configured in DI)
        initKoin {
            androidContext(this@ViaHimalayaApplication)
            // Host and key come from local.properties via BuildConfig, so
            // commonMain stays free of both the secret and the platform.
            modules(
                module {
                    single {
                        ApiConfig(
                            baseUrl = BuildConfig.API_BASE_URL,
                            apiKey = BuildConfig.API_KEY,
                            appVersion = BuildConfig.VERSION_CODE,
                            platform = "android"
                        )
                    }
                    // Android-only work behind the "add a place" feature: shrinking
                    // and keeping photos, and asking whether there is a connection.
                    single<PhotoStore> { AndroidPhotoStore(androidApplication()) }
                    // Keeps a recording hike alive with the screen off (a foreground service).
                    single<HikeKeepAlive> { AndroidHikeKeepAlive(androidApplication()) }
                    single<NetworkMonitor> {
                        NetworkMonitor { NetworkUtil.isInternetAvailable(androidApplication()) }
                    }
                }
            )
        }

        alertOnCrashWhileRecording()

        // Normally queued by AppUpdatedReceiver straight after an update. Queued
        // here too, in case that broadcast never came (an app that was force
        // stopped does not get it); with nothing to upgrade the job ends at once.
        TrekUpgradeJobService.schedule(this)

        // Fire-and-forget startup bookkeeping. A scope with no handler turns any
        // exception inside it into a process crash, and nothing in here is worth
        // that: an offline cold start used to die here because getCurrentUser()
        // needed the network. With a SupervisorJob and a handler, a failure is
        // logged and the app carries on.
        val startupScope = CoroutineScope(
            SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, error ->
                Log.w("ViaHimalaya", "Startup bookkeeping failed", error)
            }
        )
        // A new process: if a recording was saved as running, the last process
        // died under it. Logs why (Android's own reason), keeps a trail for
        // resuming, and sends the queued recorder events if there is internet.
        startupScope.launch {
            journal.checkLost(
                isRecording = { recorder.recording.value != null },
                exitReason = ::lastExitReason
            )
            journal.flush()
        }
        startupScope.launch {
            val user = authRepository.getCurrentUser()
            Log.d("ViaHimalaya", "Current user: $user")
            user?.let {
                // The account id, not the email: an email must never be the
                // Analytics user id (HANDOFF 44). Look it up in Firebase Auth.
                tracker.setUser(user.uid.ifBlank { null })
            }
            tracker.track(
                "app_started",
                mapOf("platform" to "android")
            )
        }
    }

    /**
     * A crash during a trail recording: show "Recording stopped - tap to resume"
     * now instead of when the watchdog's alarm comes round. Wraps the handler
     * already there (Crashlytics), which still gets every crash. A kill by
     * Android runs no code, so that case is the alarm's alone.
     */
    private fun alertOnCrashWhileRecording() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                if (recorder.recording.value?.kind == RecordingKind.TRAIL) {
                    RecorderWatchdog.showStopped(this)
                }
            } catch (_: Throwable) {
                // Never stand in the way of the crash report.
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /**
     * Why Android last ended this app after [sinceMs] (epoch ms), from Android 11:
     * "low_memory", "user_requested" (force stop or swiped with "stop"),
     * "signaled", "crash", ... with Android's short description. Null before
     * Android 11 or when it kept no record.
     */
    private fun lastExitReason(sinceMs: Long): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val exits = getSystemService(ActivityManager::class.java)
            ?.getHistoricalProcessExitReasons(packageName, 0, 5)
            .orEmpty()
        val exit = exits.firstOrNull { it.timestamp >= sinceMs } ?: return null
        val reason = when (exit.reason) {
            ApplicationExitInfo.REASON_ANR -> "anr"
            ApplicationExitInfo.REASON_CRASH -> "crash"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash_native"
            ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency_died"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive_resource_usage"
            ApplicationExitInfo.REASON_EXIT_SELF -> "exit_self"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "initialization_failure"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "low_memory"
            ApplicationExitInfo.REASON_OTHER -> "other"
            ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission_change"
            ApplicationExitInfo.REASON_SIGNALED -> "signaled"
            ApplicationExitInfo.REASON_USER_REQUESTED -> "user_requested"
            ApplicationExitInfo.REASON_USER_STOPPED -> "user_stopped"
            14 -> "freezer"
            15 -> "package_state_change"
            16 -> "package_updated"
            else -> "unknown_${exit.reason}"
        }
        // importance 125 = foreground service: Android killed it even so.
        return "$reason imp=${exit.importance} ${exit.description.orEmpty()}".trim()
    }
}
