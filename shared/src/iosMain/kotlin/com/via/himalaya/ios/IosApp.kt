package com.via.himalaya.ios

import com.via.himalaya.data.local.OfflineMapManager
import com.via.himalaya.data.remote.ApiConfig
import com.via.himalaya.di.initKoin
import com.via.himalaya.domain.HikeKeepAlive
import com.via.himalaya.domain.HikeRecorder
import com.via.himalaya.domain.IosLocationEmitter
import com.via.himalaya.domain.LocationEmitter
import com.via.himalaya.domain.NetworkMonitor
import com.via.himalaya.domain.PhotoStore
import com.via.himalaya.domain.repo.CustomPoiRepository
import com.via.himalaya.presentation.addPoi.AddPoiViewModel
import com.via.himalaya.domain.SensorListener
import com.via.himalaya.domain.TrekDownloader
import com.via.himalaya.domain.repo.AppConfigRepository
import com.via.himalaya.domain.repo.AuthRepository
import com.via.himalaya.domain.Tracker
import com.via.himalaya.domain.model.AppConfig
import com.via.himalaya.domain.model.UpdateNeed
import kotlinx.coroutines.flow.StateFlow
import com.via.himalaya.domain.repo.TrekRepository
import com.via.himalaya.presentation.downloads.DownloadedTrekViewModel
import com.via.himalaya.presentation.auth.AuthViewModel
import com.via.himalaya.presentation.explore.ExploreViewModel
import com.via.himalaya.presentation.trekDetail.TrekDetailViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.koin.dsl.module

/**
 * The shared code's front door for the Swift app: starts Koin and hands out the
 * screens' ViewModels. Swift calls start() once, after FirebaseApp.configure() -
 * the shared module reads Firebase.auth when its first user is built.
 *
 * Swift supplies what Android's ViaHimalayaApplication supplies: the API host and
 * key (from the build, never source) and the connection check. The rest Android
 * binds (PhotoStore, HikeKeepAlive, location, sensors, offline maps) come as the
 * iOS phases add them (IOS_PLAN.md); Koin resolves lazily, so screens that do not
 * need them work before then.
 */
object IosApp : KoinComponent {
    private var started = false
    private val scope = MainScope()
    private var buildNumber = 0

    fun start(
        baseUrl: String,
        apiKey: String,
        appVersion: Int,
        networkMonitor: NetworkMonitor,
        offlineMaps: MapboxOfflineBridge
    ) {
        if (started) return
        started = true
        buildNumber = appVersion
        initKoin {
            modules(
                module {
                    single { ApiConfig(baseUrl = baseUrl, apiKey = apiKey, appVersion = appVersion, platform = "ios") }
                    single<NetworkMonitor> { networkMonitor }
                    single<OfflineMapManager> { IosOfflineMapManager(offlineMaps) }
                    single<LocationEmitter> { IosLocationEmitter() }
                    single<SensorListener> { IosSensorListener() }
                    single<HikeKeepAlive> { IosHikeKeepAlive() }
                    single<PhotoStore> { IosPhotoStore() }
                }
            )
        }
        // Remote config (banner, features), once per launch, as Android's MainActivity
        // does. It swallows its own failures.
        scope.launch { get<AppConfigRepository>().refresh() }
        // As Android's ViaHimalayaApplication: the account id (never the email,
        // HANDOFF 44) as the Analytics user, and app_started. Failures are only
        // bookkeeping lost, never a crash.
        scope.launch {
            runCatching {
                val tracker = get<Tracker>()
                get<AuthRepository>().getCurrentUser()?.let { tracker.setUser(it.uid.ifBlank { null }) }
                tracker.track("app_started", mapOf("platform" to "ios"))
            }
        }
        // Brings downloaded treks up to date (a rebuilt routes file), as Android's
        // upgrade job does. A trek that is current costs one small call.
        scope.launch {
            if (get<NetworkMonitor>().isOnline()) get<TrekRepository>().refreshDownloadedTreks()
        }
    }

    /** Remote config (iOS rows), for the update prompts. */
    fun appConfig(): StateFlow<AppConfig> = get<AppConfigRepository>().config

    /** What this build should do about updating, against its CFBundleVersion. */
    fun updateNeed(config: AppConfig): UpdateNeed = config.updateNeed(buildNumber)

    /** Which trek is downloading anywhere in the app, and how far along (0-100). */
    fun downloader(): TrekDownloader = get()

    /**
     * Downloads [trekId] for offline use, one at a time app-wide. Runs in the app's
     * scope, so it outlives the trek screen. [onFinish] gets null when done, or the
     * message to show.
     */
    fun download(trekId: String, onFinish: (String?) -> Unit) {
        scope.launch {
            val message = when (val outcome = get<TrekDownloader>().runExclusive(trekId)) {
                is TrekDownloader.Outcome.Done -> null
                is TrekDownloader.Outcome.Failed -> outcome.message
                is TrekDownloader.Outcome.Busy -> "Another trek is downloading. Please wait for it to finish."
            }
            onFinish(message)
        }
    }

    /** The hike recording app-wide (one at a time); Swift drives the Live Activity from it. */
    fun hikeRecorder(): HikeRecorder = get()

    /** The Live Activity's Stop, as the Android notification's: ends the hike. */
    fun stopHike() = get<HikeRecorder>().stop()

    /** A new one per Downloads screen, cleared with its [ScreenScope]. */
    fun downloadedTrekViewModel(scope: ScreenScope): DownloadedTrekViewModel = scope.keep(get())

    /** One per app on iOS for now: it holds the signed-in user for every screen. */
    fun authViewModel(): AuthViewModel = get()

    /** One for the Explore tab, kept for the app's life like Android's back stack entry. */
    fun exploreViewModel(): ExploreViewModel = get()

    /** A new one per trek screen, cleared with its [ScreenScope] when the screen goes. */
    fun trekDetailViewModel(scope: ScreenScope): TrekDetailViewModel = scope.keep(get())

    /** "Add a place" on a trek screen, cleared with the screen's [ScreenScope]. */
    fun addPoiViewModel(scope: ScreenScope): AddPoiViewModel = scope.keep(get())

    /**
     * Sends places saved with no signal, as Android's MainActivity.onStart does on
     * every return to the foreground. Returns at once; does nothing when there is
     * nothing queued, no connection, or nobody signed in.
     */
    fun syncAddedPlaces() = get<CustomPoiRepository>().requestSync()
}

/**
 * Holds the ViewModels of one Swift screen, as Android's back stack entry does:
 * clear() when the screen is gone cancels their viewModelScope work.
 */
class ScreenScope {
    private val store = ViewModelStore()
    private var count = 0

    internal fun <T : ViewModel> keep(viewModel: T): T {
        store.put("vm${count++}", viewModel)
        return viewModel
    }

    fun clear() = store.clear()
}
