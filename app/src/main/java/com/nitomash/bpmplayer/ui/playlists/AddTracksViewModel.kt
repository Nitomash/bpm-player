package com.nitomash.bpmplayer.ui.playlists

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.data.player.PlaybackSession
import com.nitomash.bpmplayer.data.player.toPlayerTrack
import com.nitomash.bpmplayer.data.playlist.PlaylistRepository
import com.nitomash.bpmplayer.data.testing.TesterBeacon
import com.nitomash.bpmplayer.data.testing.TesterProgress
import com.nitomash.bpmplayer.ui.common.SelectAll
import com.nitomash.bpmplayer.ui.common.buildIndex
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AddTracksState(
    val loaded: Boolean = false,
    val tracks: List<TrackEntity> = emptyList(),
)

@HiltViewModel
class AddTracksViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val playlistRepository: PlaylistRepository,
    private val playbackSession: PlaybackSession,
    private val testerProgress: TesterProgress,
) : ViewModel() {

    val playlistId: Long = savedStateHandle.get<Long>(ARG_PLAYLIST_ID)
        ?: error("playlistId argument missing")

    private val _candidates = MutableStateFlow<List<TrackEntity>>(emptyList())
    val candidates: StateFlow<List<TrackEntity>> = _candidates.asStateFlow()

    private val _selectedIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedIds: StateFlow<Set<Long>> = _selectedIds.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _loaded = MutableStateFlow(false)

    @OptIn(FlowPreview::class)
    val filterQuery: StateFlow<String> = _searchQuery
        .debounce(SEARCH_DEBOUNCE_MS)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val state: StateFlow<AddTracksState> = combine(_candidates, filterQuery, _loaded) { candidates, query, loaded ->
        AddTracksState(
            loaded = loaded,
            tracks = buildIndex(candidates).query(query),
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AddTracksState())

    private val _saved = MutableSharedFlow<Unit>()
    val saved: SharedFlow<Unit> = _saved.asSharedFlow()

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()

    val isPlaying: StateFlow<Boolean> = playbackSession.isPlaying
    val previewTrackId: StateFlow<Long?> = playbackSession.previewTrackId

    init {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.PLAYLIST_ADD_TRACKS_OPENED) }
        viewModelScope.launch {
            try {
                _candidates.value = playlistRepository.getTracksNotInPlaylist(playlistId)
            } finally {
                _loaded.value = true
            }
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        if (query.isNotBlank()) {
            viewModelScope.launch { testerProgress.mark(TesterBeacon.PLAYLIST_ADD_TRACKS_SEARCH_USED) }
        }
    }

    fun toggleSelected(trackId: Long) {
        _selectedIds.value = if (trackId in _selectedIds.value) {
            _selectedIds.value - trackId
        } else {
            _selectedIds.value + trackId
        }
    }

    fun toggleSelectAll() {
        _selectedIds.value = SelectAll.toggledWithin(
            state.value.tracks.map { it.id },
            _selectedIds.value,
        )
    }

    fun togglePreview(trackId: Long) {
        if (previewTrackId.value == trackId) {
            playbackSession.endPreview()
            return
        }
        val track = _candidates.value.firstOrNull { it.id == trackId } ?: return
        playbackSession.previewTrack(track.toPlayerTrack())
        viewModelScope.launch { testerProgress.mark(TesterBeacon.PLAYLIST_ADD_TRACKS_PREVIEW) }
    }

    fun save() {
        val selected = _selectedIds.value
        if (selected.isEmpty() || _saving.value) return
        _saving.value = true
        viewModelScope.launch {
            try {
                playlistRepository.addTracks(playlistId, selectedInCandidateOrder(selected))
                testerProgress.mark(TesterBeacon.PLAYLIST_TRACKS_ADDED)
                _saved.emit(Unit)
            } finally {
                _saving.value = false
            }
        }
    }

    private fun selectedInCandidateOrder(selected: Set<Long>): List<Long> =
        _candidates.value.map { it.id }.filter { it in selected }

    override fun onCleared() {
        playbackSession.endPreview()
    }

    companion object {
        const val ROUTE = "playlist_add"
        const val ARG_PLAYLIST_ID = "playlistId"
        private const val SEARCH_DEBOUNCE_MS = 250L

        fun route(playlistId: Long): String = "$ROUTE/$playlistId"
    }
}
