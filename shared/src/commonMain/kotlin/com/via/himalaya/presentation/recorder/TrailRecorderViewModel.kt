package com.via.himalaya.presentation.recorder

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.via.himalaya.data.models.Loc
import com.via.himalaya.domain.ActiveRecording
import com.via.himalaya.domain.HikeRecorder
import com.via.himalaya.domain.HikeRecording
import com.via.himalaya.domain.LocationEmitter
import com.via.himalaya.domain.RecordingJournal
import com.via.himalaya.domain.RecordingKind
import com.via.himalaya.domain.model.LocationResponse
import com.via.himalaya.domain.repo.AuthRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TrailRecorderState(
    /** Where the phone is, from the one-off fix on opening; null until it comes. */
    val currentLocation: Loc? = null,
    val locating: Boolean = false,
    /** Location is off in the phone's settings: the screen asks to turn it on. */
    val locationSettingOff: LocationResponse.SettingDisabled? = null,
    /** Whatever records, hike or trail. */
    val recording: HikeRecording? = null,
    /** The trail drawn so far, with the part before a resume. */
    val trail: List<Loc> = emptyList(),
    /** A trail the app lost when it died, offered for resuming. */
    val lostTrail: ActiveRecording? = null,
    val message: String? = null,
) {
    val recordingTrail: Boolean get() = recording?.kind == RecordingKind.TRAIL
}

/**
 * Profile > Record a trail. The recording itself is [HikeRecorder]'s, app-wide,
 * like a hike's; this screen starts, shows and stops it.
 */
class TrailRecorderViewModel(
    private val recorder: HikeRecorder,
    private val locationEmitter: LocationEmitter,
    private val authRepository: AuthRepository,
    private val journal: RecordingJournal,
) : ViewModel() {

    private val _state = MutableStateFlow(TrailRecorderState())
    val state: StateFlow<TrailRecorderState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            recorder.recording.collect { rec -> _state.update { it.copy(recording = rec) } }
        }
        viewModelScope.launch {
            recorder.trail.collect { line -> _state.update { it.copy(trail = line) } }
        }
        refreshLostTrail()
    }

    private var autoResume = false

    private fun refreshLostTrail() = viewModelScope.launch {
        val lost = if (recorder.recording.value == null) journal.lostTrail() else null
        _state.update { it.copy(lostTrail = lost) }
        if (autoResume && lost != null) resume()
    }

    /**
     * Opened from the "Recording stopped" alert: resume the lost trail as soon
     * as it is known, without another tap.
     */
    fun resumeWhenReady() {
        autoResume = true
        if (_state.value.lostTrail != null) resume()
    }

    /** A one-off fix to centre the map; call once location is allowed. */
    fun locate() {
        if (_state.value.locating) return
        _state.update { it.copy(locating = true, locationSettingOff = null) }
        locationEmitter.getLocation { response ->
            _state.update {
                when (response) {
                    is LocationResponse.Location -> it.copy(currentLocation = response.loc, locating = false)
                    is LocationResponse.SettingDisabled -> it.copy(locationSettingOff = response, locating = false)
                    else -> it.copy(locating = false)
                }
            }
        }
    }

    fun start() = viewModelScope.launch {
        if (blockedByOther()) return@launch
        // The account id, not the email: an Apple account may share no email,
        // and "My trails" finds a person's trails by it (trail API).
        val profile = authRepository.getCurrentUser()
        val user = profile?.uid?.ifBlank { null } ?: profile?.email.orEmpty()
        if (!recorder.startTrail(user)) blockedByOther()
        _state.update { it.copy(lostTrail = null) }
    }

    /** Carries on the trail the app lost, under the same recording. */
    fun resume() = viewModelScope.launch {
        autoResume = false
        val lost = _state.value.lostTrail ?: return@launch
        if (blockedByOther()) return@launch
        if (!recorder.startTrail(lost.user, resume = lost)) blockedByOther()
        _state.update { it.copy(lostTrail = null) }
    }

    /** Leaves the lost trail as it is (its points still upload) and starts fresh next time. */
    fun discardLost() {
        journal.end()
        _state.update { it.copy(lostTrail = null) }
    }

    fun stop() = recorder.stop("user")

    fun clearMessage() = _state.update { it.copy(message = null) }

    /** True, with the message, when a hike (or this trail) is already recording. */
    private fun blockedByOther(): Boolean {
        val other = recorder.recording.value ?: return false
        val message = if (other.kind == RecordingKind.TRAIL) {
            "A trail is already recording."
        } else {
            "A hike on ${other.trekName} is recording. Stop it first."
        }
        _state.update { it.copy(message = message) }
        return true
    }
}
