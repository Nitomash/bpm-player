package com.nitomash.bpmplayer.ui.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nitomash.bpmplayer.R
import com.nitomash.bpmplayer.data.player.GeneratedPlaylist
import com.nitomash.bpmplayer.data.player.GeneratedPlaylistStore
import com.nitomash.bpmplayer.data.player.PlaybackSession
import com.nitomash.bpmplayer.data.player.toPlayerTrack
import com.nitomash.bpmplayer.data.playlist.PlaylistRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class GeneratedPlaylistContent(
    val playlist: GeneratedPlaylist?,
    val trackIndices: Map<Long, Int>,
)

@HiltViewModel
class GeneratedPlaylistViewModel @Inject constructor(
    private val store: GeneratedPlaylistStore,
    private val playbackSession: PlaybackSession,
    private val playlistRepository: PlaylistRepository,
    @ApplicationContext private val context: android.content.Context,
) : ViewModel() {
    val content: StateFlow<GeneratedPlaylistContent?> = combine(
        store.current,
        playbackSession.isRestoring,
    ) { playlist, restoring ->
        if (playlist == null && restoring) {
            null
        } else {
            GeneratedPlaylistContent(
                playlist = playlist,
                trackIndices = playlist?.tracks?.mapIndexed { index, track -> track.id to index }?.toMap().orEmpty(),
            )
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val currentTrackId = playbackSession.currentTrackId
    val currentPlaylistId = playbackSession.currentPlaylistId
    val isPreview = playbackSession.isPreview

    private val _savedEvents = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    val savedEvents: SharedFlow<Long> = _savedEvents.asSharedFlow()

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()

    fun playFrom(index: Int) {
        val playlist = store.current.value ?: return
        val queue = playlist.tracks.map { it.toPlayerTrack() }
        if (queue.isEmpty()) return
        playbackSession.openQueue(
            queue,
            playlistId = playlist.savedPlaylistId,
            startIndex = index,
            generated = playlist.savedPlaylistId == null,
            playlistName = playlist.name,
        )
    }

    fun save() {
        val playlist = store.current.value ?: return
        if (playlist.savedPlaylistId != null || _saving.value) return
        _saving.value = true
        viewModelScope.launch {
            try {
                val name = playlist.name.ifBlank { context.getString(R.string.generated_playlist_default_name) }
                val id = playlistRepository.create(name)
                playlistRepository.addTracks(id, playlist.tracks.map { it.id })
                if (store.markSaved(playlist, id) && playbackSession.isGeneratedQueue.value) {
                    playbackSession.setCurrentPlaylistId(id, playlist.name)
                }
                _savedEvents.emit(id)
            } finally {
                _saving.value = false
            }
        }
    }

    companion object {
        const val ROUTE = "generated_playlist"
    }
}
