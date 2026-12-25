package com.via.himalaya

import android.app.Application
import android.util.Log
import com.via.himalaya.data.remote.ApiConfig
import com.via.himalaya.di.initKoin
import com.via.himalaya.domain.NetworkMonitor
import com.via.himalaya.domain.HikeKeepAlive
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
}