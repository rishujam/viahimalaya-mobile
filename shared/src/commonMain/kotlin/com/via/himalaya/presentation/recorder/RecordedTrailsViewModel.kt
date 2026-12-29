package com.via.himalaya.presentation.recorder

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.via.himalaya.data.models.RecordedTrail
import com.via.himalaya.data.models.RecordedTrailSummary
import com.via.himalaya.data.repository.RecordedTrailRepository
import com.via.himalaya.data.repository.TrailsRefresh
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RecordedTrailsState(
    val refreshing: Boolean = false,
    /** Said under the title when the list could not be brought up to date. */
    val notice: String? = null,
)

/** "My trails": the list (shown from the phone, refreshed from the server) and one trail. */
class RecordedTrailsViewModel(
    private val repository: RecordedTrailRepository,
) : ViewModel() {

    /** Null until the phone's copy has been read once. */
    val trails: StateFlow<List<RecordedTrailSummary>?> =
        repository.trails().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _state = MutableStateFlow(RecordedTrailsState())
    val state: StateFlow<RecordedTrailsState> = _state.asStateFlow()

    fun trail(id: String): Flow<RecordedTrail?> = repository.trail(id)

    fun refresh() {
        if (_state.value.refreshing) return
        _state.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            val notice = when (repository.refresh()) {
                TrailsRefresh.UPDATED -> null
                TrailsRefresh.OFFLINE -> "No internet: showing the trails on this phone."
                TrailsRefresh.FAILED -> "Could not update: showing the trails on this phone."
            }
            _state.update { it.copy(refreshing = false, notice = notice) }
        }
    }
}
