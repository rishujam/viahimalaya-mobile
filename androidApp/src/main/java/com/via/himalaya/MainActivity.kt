package com.via.himalaya

import androidx.navigation.NavDestination.Companion.hasRoute
import kotlinx.coroutines.flow.MutableStateFlow
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.via.himalaya.domain.model.UpdateNeed
import com.via.himalaya.domain.repo.AppConfigRepository
import com.via.himalaya.domain.repo.CustomPoiRepository
import com.via.himalaya.navigation.Route
import com.via.himalaya.navigation.bottomNavItems
import com.via.himalaya.presentation.auth.AuthViewModel
import com.via.himalaya.presentation.downloads.DownloadedTrekViewModel
import com.via.himalaya.presentation.explore.ExploreViewModel
import com.via.himalaya.presentation.trekDetail.TrekDetailViewModel
import com.via.himalaya.presentation.trekPlan.TrekPlanViewModel
import com.via.himalaya.ui.MyApplicationTheme
import com.via.himalaya.ui.components.BottomNavigationBar
import com.via.himalaya.ui.components.UpdateAvailableDialog
import com.via.himalaya.ui.components.UpdateRequiredScreen
import com.via.himalaya.ui.components.openStoreListing
import com.via.himalaya.ui.screens.AboutScreenRoot
import com.via.himalaya.ui.screens.DownloadedTrekScreenRoot
import com.via.himalaya.ui.screens.ExploreScreenRoot
import com.via.himalaya.ui.screens.ProfileScreenRoot
import com.via.himalaya.ui.screens.TrailRecorderScreenRoot
import com.via.himalaya.ui.screens.RecordedTrailsScreenRoot
import com.via.himalaya.ui.screens.RecordedTrailScreenRoot
import com.via.himalaya.presentation.recorder.RecordedTrailsViewModel
import com.via.himalaya.presentation.recorder.TrailRecorderViewModel
import com.via.himalaya.ui.screens.SignInScreenRoot
import com.via.himalaya.ui.screens.TrekDetailScreenRoot
import com.via.himalaya.ui.screens.TrekPlanScreenRoot
import com.via.himalaya.util.NetworkUtil
import org.koin.android.ext.android.inject
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

//Features
//TODO - In App feedback chat
//TODO - Local Notifications while trekking to let them know how much left - P3
//TODO - Sun position using DEM - P3
//TODO - Campsite using DEM - P2
//TODO - Filter treks based on no of days it will take and Also show season of trek
//TODO - A different version of Explore page which will show map of treks just like google map for treks - P3
//Features End

//TODO - Add view on google maps for a POI (the destination)
//TODO - When notification permission denied 2 times navigate to settings
//TODO - When notification permission allowed start the download instead of toast
//TODO - Rate and comment on viewpoint - offline first sync it later when internet is there.
        //Create api for comment/rate POI
//TODO - SignIn Page improved video branding
//TODO - Font fix all over the app
//TODO - Profile Page
        //User Pref: Create datastore to store profile object (email, name, treks, distance)
//TODO - Before showing the list in downloaded treks make sure trek is fully downloaded if not remove the trek meta data
//TODO - Thumbnail is not downloaded when trek is downloaded
//TODO - GeoFencing for sending notifications

class MainActivity : ComponentActivity() {

    companion object {
        /** Set by the hike recording notification: open this trek. */
        const val EXTRA_OPEN_TREK_ID = "open_trek_id"
        /** Set by the trail recording notification and its alert: open the recorder. */
        const val EXTRA_OPEN_RECORDER = "open_recorder"
        /** With [EXTRA_OPEN_RECORDER], from the "Recording stopped" alert: resume. */
        const val EXTRA_RESUME_TRAIL = "resume_trail"
    }

    private val customPoiRepository: CustomPoiRepository by inject()

    /** A trek to open, from the recording notification; cleared once opened. */
    private val openTrekId = MutableStateFlow<String?>(null)

    /** The recorder to open (true: and resume the lost trail); cleared once opened. */
    private val openRecorder = MutableStateFlow<Boolean?>(null)

    private fun readRecorderExtras(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_OPEN_RECORDER, false)) {
            openRecorder.value = intent.getBooleanExtra(EXTRA_RESUME_TRAIL, false)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_OPEN_TREK_ID)?.let { openTrekId.value = it }
        readRecorderExtras(intent)
    }

    override fun onStart() {
        super.onStart()
        // Places the user added with no signal are waiting in the local database.
        // Every time the app comes to the foreground - a cold start included - is
        // a chance they can go. It returns at once and does nothing when there is
        // nothing queued, no connection, or nobody signed in; the upload itself
        // runs on the repository's own scope, off the startup path.
        customPoiRepository.requestSync()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            openTrekId.value = intent.getStringExtra(EXTRA_OPEN_TREK_ID)
            readRecorderExtras(intent)
        }
        var keepSplashScreen = true
        splashScreen.setKeepOnScreenCondition { keepSplashScreen }
        setContent {
            MyApplicationTheme {
                ViaHimalayaApp(
                    onAuthCheckComplete = { keepSplashScreen = false },
                    openTrekId = openTrekId,
                    openRecorder = openRecorder
                )
            }
        }
    }
}

@Composable
fun ViaHimalayaApp(
    onAuthCheckComplete: () -> Unit,
    openTrekId: MutableStateFlow<String?> = MutableStateFlow(null),
    openRecorder: MutableStateFlow<Boolean?> = MutableStateFlow(null)
) {
    val context = LocalContext.current
    val navController = rememberNavController()

    // Remote config, fetched once per process.
    //
    // Keyed on Unit rather than on auth or connectivity: /api/app-config takes
    // no token, and this must not sit behind the sign-in gate or wait on the
    // auth check that gates the splash screen. It cannot fail loudly — the
    // repository swallows everything — so nothing downstream depends on it
    // finishing, or finishing before anything else.
    val appConfigRepository = koinInject<AppConfigRepository>()
    LaunchedEffect(Unit) {
        appConfigRepository.refresh()
    }

    // Force update (app_config `app_update`). Config lives in memory only, so
    // this stays NONE until the fetch returns: offline at launch, nobody is
    // blocked. A required update replaces the whole app, splash included.
    val appConfig by appConfigRepository.config.collectAsState()
    val updateNeed = appConfig.updateNeed(BuildConfig.VERSION_CODE)
    if (updateNeed == UpdateNeed.REQUIRED) {
        onAuthCheckComplete()
        UpdateRequiredScreen(
            message = appConfig.update?.message,
            onUpdate = { openStoreListing(context) }
        )
        return
    }
    // Once per process: "Later" holds until the app is next started.
    var updateOfferDismissed by rememberSaveable { mutableStateOf(false) }
    if (updateNeed == UpdateNeed.OPTIONAL && !updateOfferDismissed) {
        UpdateAvailableDialog(
            message = appConfig.update?.message,
            onUpdate = {
                updateOfferDismissed = true
                openStoreListing(context)
            },
            onLater = { updateOfferDismissed = true }
        )
    }

    val authViewModel = koinViewModel<AuthViewModel>()
    val authState by authViewModel.state.collectAsState()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = currentRoute?.let { route ->
        bottomNavItems.any { item ->
            when (item.route) {
                is Route.Explore -> route.contains("Explore")
                is Route.Profile -> route.contains("Profile")
                else -> false
            }
        }
    } ?: false
    if (!authState.initialAuthCheckRunning) {
        onAuthCheckComplete()
        val isInternetAvailable = NetworkUtil.isInternetAvailable(context)
        val isLoggedIn = authState.userProfile?.email != null
        
        val startDestination = when {
            !isLoggedIn -> Route.SignIn
            isInternetAvailable -> Route.Explore
            else -> Route.Profile // Offline and logged in -> go to Profile
        }
        // Tapping the hike recording notification opens the trek being recorded,
        // unless it is already on screen.
        val trekToOpen by openTrekId.collectAsState()
        LaunchedEffect(trekToOpen, isLoggedIn) {
            val trekId = trekToOpen ?: return@LaunchedEffect
            if (!isLoggedIn) return@LaunchedEffect
            val current = navController.currentBackStackEntry
            val showing = current?.destination?.hasRoute<Route.TrekDetail>() == true &&
                current.toRoute<Route.TrekDetail>().trekId == trekId
            if (!showing) navController.navigate(Route.TrekDetail(trekId, source = "notification"))
            openTrekId.value = null
        }
        // The trail recording notification and its "Recording stopped" alert open
        // the recorder.
        val recorderToOpen by openRecorder.collectAsState()
        LaunchedEffect(recorderToOpen, isLoggedIn) {
            val resume = recorderToOpen ?: return@LaunchedEffect
            if (!isLoggedIn) return@LaunchedEffect
            val showing = navController.currentBackStackEntry?.destination?.hasRoute<Route.Recorder>() == true
            if (!showing || resume) {
                navController.navigate(Route.Recorder(resume)) { launchSingleTop = true }
            }
            openRecorder.value = null
        }
        Scaffold(
            bottomBar = {
                if (showBottomBar) {
                    BottomNavigationBar(navController = navController)
                }
            },
            modifier = Modifier.fillMaxSize()
        ) { paddingValues ->
            NavHost(
                navController = navController,
                startDestination = Route.ViaHimalayaGraph,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .background(MaterialTheme.colorScheme.background)
            ) {
                navigation<Route.ViaHimalayaGraph>(
                    startDestination = startDestination
                ) {
                    composable<Route.SignIn> {
                        SignInScreenRoot(
                            viewModel = authViewModel,
                            onSignedIn = {
                                navController.navigate(Route.Explore) {
                                    popUpTo(navController.graph.startDestinationId) {
                                        inclusive = true
                                    }
                                }
                            }
                        )
                    }
                    composable<Route.Explore> {
                        val viewModel = koinViewModel<ExploreViewModel>()
                        ExploreScreenRoot(
                            onTrekClicked = { trek ->
                                val source = if (viewModel.state.value.isSearching) "search" else "list"
                                navController.navigate(
                                    Route.TrekDetail(trek.id, source)
                                )
                            },
                            viewModel = viewModel
                        )
                    }
                    composable<Route.Profile> {
                        ProfileScreenRoot(
                            authViewModel,
                            onSignOutCompleted = {
                                navController.navigate(Route.SignIn) {
                                    popUpTo(navController.graph.startDestinationId) {
                                        inclusive = true
                                    }
                                }
                            },
                            onDownloadedTrekClicked = {
                                navController.navigate(Route.DownloadedTrek)
                            },
                            onAboutClicked = {
                                navController.navigate(Route.About)
                            },
                            onRecordTrailClicked = {
                                navController.navigate(Route.Recorder())
                            }
                        )
                    }
                    composable<Route.Recorder> { entry ->
                        TrailRecorderScreenRoot(
                            viewModel = koinViewModel<TrailRecorderViewModel>(),
                            resume = entry.toRoute<Route.Recorder>().resume,
                            onBack = { navController.popBackStack() },
                            onOpenTrails = { navController.navigate(Route.Trails) { launchSingleTop = true } }
                        )
                    }
                    composable<Route.Trails> {
                        RecordedTrailsScreenRoot(
                            viewModel = koinViewModel<RecordedTrailsViewModel>(),
                            onBack = { navController.popBackStack() },
                            onOpen = { id -> navController.navigate(Route.Trail(id)) }
                        )
                    }
                    composable<Route.Trail> { entry ->
                        RecordedTrailScreenRoot(
                            viewModel = koinViewModel<RecordedTrailsViewModel>(),
                            trailId = entry.toRoute<Route.Trail>().id,
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable<Route.About> {
                        AboutScreenRoot(onBack = { navController.popBackStack() })
                    }
                    composable<Route.TrekDetail> { entry ->
                        val viewModel = koinViewModel<TrekDetailViewModel>()
                        val args = entry.toRoute<Route.TrekDetail>()
                        TrekDetailScreenRoot(
                            viewModel,
                            args.trekId,
                            source = args.source,
                            onBackClick = { navController.navigateUp() },
                            onPlanClick = {
                                navController.navigate(
                                    Route.TrekPlan(args.trekId)
                                )
                            }
                        )
                    }
                    composable<Route.TrekPlan> { entry ->
                        // Its own ViewModel instance, scoped to this back stack
                        // entry - planning state should not leak back into the
                        // detail screen when the user returns.
                        val viewModel = koinViewModel<TrekDetailViewModel>()
                        val planViewModel = koinViewModel<TrekPlanViewModel>()
                        val args = entry.toRoute<Route.TrekPlan>()
                        TrekPlanScreenRoot(
                            viewModel = viewModel,
                            planViewModel = planViewModel,
                            trekId = args.trekId,
                            onBackClick = { navController.navigateUp() }
                        )
                    }
                    composable<Route.DownloadedTrek> {
                        val viewModel = koinViewModel<DownloadedTrekViewModel>()
                        DownloadedTrekScreenRoot(
                            viewModel = viewModel,
                            onTrekClicked = { trek ->
                                navController.navigate(
                                    Route.TrekDetail(trek.id, "downloads")
                                )
                            },
                            onDeleteTrek = { trek ->
                                viewModel.deleteDownloadedTrek(trek)
                            }
                        )
                    }
                }
            }
        }
    }
}
