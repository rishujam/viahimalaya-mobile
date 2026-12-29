package com.via.himalaya.presentation.trekDetail

import com.via.himalaya.util.userErrorMessage
import com.via.himalaya.util.Constants
import com.via.himalaya.domain.Tracker
import com.via.himalaya.domain.DownloadGate
import com.via.himalaya.domain.NetworkMonitor
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.via.himalaya.data.local.UserPreferences
import com.via.himalaya.data.models.Loc
import com.via.himalaya.data.models.Trek
import com.via.himalaya.data.models.TrekDetail
import com.via.himalaya.data.repository.FirebaseAuthRepository
import com.via.himalaya.domain.LocationEmitter
import com.via.himalaya.domain.HikeRecorder
import com.via.himalaya.domain.RecordingKind
import com.via.himalaya.domain.model.Feature
import com.via.himalaya.domain.model.LocationResponse
import com.via.himalaya.domain.model.RouteNetwork
import com.via.himalaya.domain.model.RouteStep
import com.via.himalaya.domain.repo.AppConfigRepository
import com.via.himalaya.domain.repo.TrekRepository
import com.via.himalaya.util.Result
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class TrekDetailViewModel(
    private val trekRepository: TrekRepository,
    private val locationEmitter: LocationEmitter,
    private val hikeRecorder: HikeRecorder,
    private val authRepository: FirebaseAuthRepository,
    private val appConfigRepository: AppConfigRepository,
    private val userPreferences: UserPreferences,
    private val tracker: Tracker,
    private val downloadGate: DownloadGate,
    private val networkMonitor: NetworkMonitor
) : ViewModel() {

    private val _state = MutableStateFlow(TrekDetailScreenUIState())
    val state: StateFlow<TrekDetailScreenUIState> = _state.asStateFlow()

    /** The trek this screen shows, once [setInitialData] has run. */
    private val screenTrekId = MutableStateFlow<String?>(null)

    init {
        observeFeatures()
        observeDownloads()
        observeRecording()
    }

    /**
     * Mirrors the app-wide recording: "Stop Hike" and the live location while
     * this screen's trek is the one recording, so reopening the app mid-hike
     * shows the hike instead of offering a second one.
     */
    private fun observeRecording() = viewModelScope.launch {
        combine(screenTrekId, hikeRecorder.recording) { id, rec -> id to rec }
            .collect { (id, rec) ->
                val mine = rec != null && rec.trekId == id
                _state.update {
                    it.copy(
                        isTrekking = mine,
                        liveLocation = when {
                            mine -> rec?.lastLocation ?: it.liveLocation
                            it.isTrekking -> null        // the hike just stopped
                            else -> it.liveLocation
                        }
                    )
                }
            }
    }

    /** Which trek is downloading anywhere in the app: Download is disabled while one is. */
    private fun observeDownloads() = viewModelScope.launch {
        downloadGate.current.collect { trekId ->
            _state.update { it.copy(downloadingTrekId = trekId) }
        }
    }

    /**
     * Mirrors the remote feature switches into this screen. Config is fetched
     * once at launch and may arrive after the screen opens, so this keeps
     * collecting rather than reading once.
     */
    private fun observeFeatures() = viewModelScope.launch {
        appConfigRepository.config.collect { config ->
            _state.update { it.copy(isPlannerEnabled = config.isEnabled(Feature.PLANNER)) }
        }
    }

    /** trek_view is logged once per visit, not again on coming back from the planner. */
    private var viewLogged = false

    /**
     * [source] is where the user came from (search, list, downloads), for the
     * trek_view event; null from screens that are not a visit, like the planner.
     */
    fun setInitialData(trekId: String, source: String? = null) = viewModelScope.launch(Dispatchers.IO) {
        screenTrekId.value = trekId
        if (source != null && !viewLogged) {
            viewLogged = true
            tracker.track(Constants.Events.TREK_VIEW, mapOf("trek_id" to trekId, "source" to source))
        }
        launch {
            val user = authRepository.getCurrentUser()
            _state.update {
                it.copy(userEmail = user?.email)
            }
        }
        launch {
            getTrekMeta(trekId)
        }
        // A downloaded trek is read from the phone, so check the server for a newer
        // routes file (or a download from before routes) and redo it now, if the
        // background job has not. Returns at once for a trek that is not downloaded.
        launch {
            val refreshed = trekRepository.refreshDownloadedTrek(trekId)
            val trek = (refreshed as? Result.Success)?.data ?: return@launch
            _state.update { it.copy(trek = trek) }
            getRoutes(trek)
        }
    }

    fun getInitialLocation() = viewModelScope.launch {
        locationEmitter.getLocation { locationResponse ->
            _state.update {
                it.copy(initialLocation = locationResponse)
            }
            if(locationResponse is LocationResponse.Location) {
                _state.update {
                    it.copy(liveLocation = locationResponse.loc)
                }
            }
            when(locationResponse) {
                is LocationResponse.Location -> {
//                    val coordinates = trekRepository.prepareSampleTrekCoordinates(
//                        locationResponse.loc.lat,
//                        locationResponse.loc.lon,
//                        "test"
//                    )
//                    val boundingBox = coordinates.geometry.calculateBoundingBox()
//                    val trek = TrekDetail(
//                        id = "test",
//                        name = "test",
//                        location = "India",
//                        distance = "0",
//                        elevation = "0",
//                        boundingBox = boundingBox,
//                        coordinateUrl = ""
//                    )
//                    _state.update {
//                        it.copy(
//                            trek = trek,
//                            geoData = coordinates
//                        )
//                    }
                    checkLocationInBoundingBox(locationResponse.loc)
                }
                is LocationResponse.ErrorFetchingLocation -> {
                    _state.update {
                        it.copy(
                            errorToast = locationResponse.error
                        )
                    }
                }
                else -> {}
            }
        }
    }

    private fun getTrekMeta(trekId: String) = viewModelScope.launch {
        _state.update { it.copy(isLoading = true) }
        val trek = trekRepository.getTrek(trekId)
        if (trek is Result.Success && trek.data != null) {
            _state.update {
                it.copy(
                    isLoading = false,
                    trek = trek.data
                )
            }
            getRoutes(trek.data)
            val currentLocation = _state.value.initialLocation
            if(currentLocation is LocationResponse.Location) {
                checkLocationInBoundingBox(currentLocation.loc)
            }
        } else {
            _state.update {
                it.copy(
                    isLoading = false,
                    errorToast = userErrorMessage(trek.message)
                )
            }
        }
    }

    /**
     * The GPS button: a fresh fix, then the camera on the user in the trekking
     * area, or the "not in the trekking area" prompt outside it - shown even
     * while a hike records, since the user asked where they are.
     */
    private fun locateMe() = viewModelScope.launch {
        locationEmitter.getLocation { response ->
            when (response) {
                is LocationResponse.Location -> {
                    _state.update { it.copy(liveLocation = response.loc) }
                    checkLocationInBoundingBox(response.loc)
                    _state.update {
                        if (it.isNearTrekStart) it.copy(recenterOn = response.loc)
                        else it.copy(showAreaPrompt = true)
                    }
                }
                // Android turns this into the "turn on location" dialog.
                is LocationResponse.SettingDisabled -> {
                    _state.update { it.copy(initialLocation = response) }
                }
                is LocationResponse.ErrorFetchingLocation -> {
                    _state.update { it.copy(errorToast = "Couldn't get your location. Please try again.") }
                }
            }
        }
    }

    private fun checkLocationInBoundingBox(currentLocation: Loc) {
        val trek = _state.value.trek ?: return
        val boundingBox = trek.boundingBox
        if (boundingBox.size >= 4) {
            val isInBox = isLocationInBoundingBox(
                lat = currentLocation.lat,
                lon = currentLocation.lon,
                minLon = boundingBox[0],
                minLat = boundingBox[1],
                maxLon = boundingBox[2],
                maxLat = boundingBox[3]
            )
            println(
                "TrekDetailViewModel: Test location check - " +
                        "lat=${currentLocation.lat}, lon=${currentLocation.lon}, " +
                        "isInBox=$isInBox, boundingBox=$boundingBox"
            )
            _state.update {
                it.copy(
                    isNearTrekStart = isInBox,
                    showAreaPrompt = it.showAreaPrompt || (!isInBox && !it.isTrekking)
                )
            }
        } else {
            _state.update {
                it.copy(isNearTrekStart = false)
            }
        }
    }

    /**
     * The routes file, which replaced the coordinate file: the map, the slider and
     * every distance come from it. There is no fallback to the old file - a trek
     * without one cannot be drawn. That only happens to a download from before
     * routes, opened offline, and the screen says so.
     */
    private fun getRoutes(trek: TrekDetail) = viewModelScope.launch(Dispatchers.IO) {
        val routesUrl = trek.routesUrl
        if (routesUrl.isNullOrBlank()) {
            _state.update { it.copy(needsConnection = true) }
            return@launch
        }
        _state.update { it.copy(isLoading = true) }
        val result = trekRepository.getTrekRoutes(routesUrl, trek.id, trek.routesUpdatedAt)
        val network = result.data?.let(::RouteNetwork)
        val default = network?.defaultRoute()
        if (network == null || default == null) {
            _state.update {
                it.copy(
                    isLoading = false,
                    errorToast = if (network == null) userErrorMessage(result.message) else "Could not read this trek's route"
                )
            }
            return@launch
        }
        _state.update {
            placed(
                it.copy(
                    isLoading = false,
                    needsConnection = false,
                    network = network,
                    routeView = RouteView.of(network, default)
                )
            )
        }
        offerRouteHint(network, default)
    }

    /** The one-time hint, if it has never shown and this trek has a path to add. */
    private suspend fun offerRouteHint(network: RouteNetwork, steps: List<RouteStep>) {
        if (userPreferences.isRouteHintShown()) return
        val point = routeHintPoint(network, steps) ?: return
        _state.update { it.copy(routeHint = point) }
    }

    /**
     * A tap on the map, near a path: add it to the route or swap it in. A path to a
     * trailhead asks first, start or finish there.
     */
    private fun onMapTap(lon: Double, lat: Double, toleranceM: Double) {
        val current = _state.value
        val network = current.network ?: return
        val view = current.routeView ?: return
        // A light path first, so a tap near a junction picks the path the user
        // can see is tappable; then any path, so an added side trip can come off.
        val sectionId = network.nearestSection(lon, lat, toleranceM, view.others)
            ?: network.nearestSection(lon, lat, toleranceM, network.routes.sections)
            ?: return
        network.trailheadChoice(view.steps, sectionId)?.let { choice ->
            _state.update { it.copy(trailheadChoice = choice) }
            return
        }
        val steps = network.tap(view.steps, sectionId) ?: return
        _state.update { placed(it.copy(routeView = RouteView.of(network, steps))) }
    }

    /** The answer to the trailhead question: the route starting or finishing there. */
    private fun pickTrailhead(start: Boolean) {
        val current = _state.value
        val network = current.network ?: return
        val choice = current.trailheadChoice ?: return
        val steps = if (start) choice.start else choice.finish
        _state.update {
            val cleared = it.copy(trailheadChoice = null)
            if (steps == null) cleared else placed(cleared.copy(routeView = RouteView.of(network, steps)))
        }
    }

    /** [state] with its POIs measured along its route. */
    private fun placed(state: TrekDetailScreenUIState): TrekDetailScreenUIState {
        val network = state.network
        val view = state.routeView
        if (network == null || view == null) return state
        val (pois, offRoute) = placePois(network, view.steps)
        return state.copy(pois = pois, offRoutePoiIds = offRoute)
    }

    private fun startTrekking(trekId: String) {
        val line = _state.value.routeView?.line.orEmpty()
        if (line.isEmpty()) return
        tracker.track(
            Constants.Events.TREK_START,
            mapOf("trek_id" to trekId, "in_area" to if (_state.value.isNearTrekStart) "yes" else "no")
        )
        if (!_state.value.isNearTrekStart) {
            _state.update { it.copy(showAreaPrompt = true) }
            return
        }
        val running = hikeRecorder.recording.value
        val started = running == null && hikeRecorder.start(
            trekId = trekId,
            trekName = _state.value.trek?.name ?: "your trek",
            user = _state.value.userEmail.orEmpty(),
            routeLine = _state.value.routeView?.inLine.orEmpty(),
            routeKm = _state.value.routeView?.km ?: 0.0
        )
        if (!started) {
            // One hike at a time: a hike on another trek is still recording.
            val other = hikeRecorder.recording.value ?: running
            if (other?.trekId != trekId) {
                val message = if (other?.kind == RecordingKind.TRAIL) {
                    "A trail is recording. Stop it first."
                } else {
                    "A hike on ${other?.trekName ?: "another trek"} is recording. Stop it first."
                }
                _state.update { it.copy(errorToast = message) }
            }
        }
    }

    private fun isLocationInBoundingBox(
        lat: Double,
        lon: Double,
        minLon: Double,
        minLat: Double,
        maxLon: Double,
        maxLat: Double
    ): Boolean {
        return lat >= minLat && lat <= maxLat && lon >= minLon && lon <= maxLon
    }

    /** The screen follows through [observeRecording]: Start Hike, no live location. */
    private fun stopTrekking() = hikeRecorder.stop()

    fun validateAndStartDownload(onValidationSuccess: (TrekDetail) -> Unit) =
        viewModelScope.launch {
            state.value.trek?.let { trek ->
                val downloadedTreks = trekRepository.getDownloadedTreks().data
                val downloadedTrekSize = downloadedTreks?.size
                fun logClick(result: String) = tracker.track(
                    Constants.Events.DOWNLOAD_CLICK, mapOf("trek_id" to trek.id, "result" to result)
                )
                when {
                    // One download at a time; the button is disabled too, this
                    // covers a tap that landed as the gate was taken.
                    downloadGate.current.value != null -> {
                        logClick("busy")
                        _state.update {
                            it.copy(errorToast = "Another trek is downloading. Please wait for it to finish.")
                        }
                    }

                    downloadedTreks?.any { it.id == trek.id } == true -> {
                        logClick("already_downloaded")
                        _state.update {
                            it.copy(errorToast = "Trek is already downloaded")
                        }
                    }

                    downloadedTrekSize != null && downloadedTrekSize >= 3 -> {
                        logClick("limit_reached")
                        _state.update {
                            it.copy(errorToast = "Maximum 3 treks can be downloaded. Please delete a trek to download more.")
                        }
                    }

                    !networkMonitor.isOnline() -> {
                        logClick("no_network")
                        _state.update {
                            it.copy(errorToast = "No internet connection. Connect and try again.")
                        }
                    }

                    else -> {
                        logClick("started")
                        onValidationSuccess(trek)
                    }
                }
            } ?: run {
                tracker.track(Constants.Events.DOWNLOAD_CLICK, mapOf("result" to "not_loaded"))
                _state.update {
                    it.copy(errorToast = "Trek details not present yet...")
                }
            }
        }

    fun onEvent(event: TrekDetailScreenUIEvent) {
        when (event) {
            is TrekDetailScreenUIEvent.OnStartHike -> startTrekking(event.trekId)
            is TrekDetailScreenUIEvent.OnStopHike -> stopTrekking()
            is TrekDetailScreenUIEvent.ClearErrorToast -> {
                _state.update { it.copy(errorToast = null) }
            }
            is TrekDetailScreenUIEvent.ClearAreaPrompt -> {
                _state.update { it.copy(showAreaPrompt = false) }
            }
            is TrekDetailScreenUIEvent.LocateMe -> locateMe()
            is TrekDetailScreenUIEvent.ClearRecenter -> {
                _state.update { it.copy(recenterOn = null) }
            }
            is TrekDetailScreenUIEvent.OnMapTap -> onMapTap(event.lon, event.lat, event.toleranceM)
            is TrekDetailScreenUIEvent.RouteHintShown -> {
                viewModelScope.launch { userPreferences.setRouteHintShown() }
            }
            is TrekDetailScreenUIEvent.ClearRouteHint -> {
                _state.update { it.copy(routeHint = null) }
            }
            is TrekDetailScreenUIEvent.PickTrailhead -> pickTrailhead(event.start)
            is TrekDetailScreenUIEvent.DismissTrailhead -> {
                _state.update { it.copy(trailheadChoice = null) }
            }
        }
    }


}
