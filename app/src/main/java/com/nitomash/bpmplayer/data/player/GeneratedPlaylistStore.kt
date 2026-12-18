package com.nitomash.bpmplayer.data.player

import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class GeneratedPlaylist(
    val name: String,
    val tracks: List<TrackEntity>,
    val savedPlaylistId: Long? = null,
)

@Singleton
class GeneratedPlaylistStore @Inject constructor() {

    private val _current = MutableStateFlow<GeneratedPlaylist?>(null)
    val current: StateFlow<GeneratedPlaylist?> = _current.asStateFlow()
    private val _result = MutableStateFlow<GeneratedPlaylist?>(null)
    val result: StateFlow<GeneratedPlaylist?> = _result.asStateFlow()

    fun put(playlist: GeneratedPlaylist) {
        _current.value = playlist
    }

    fun putResult(playlist: GeneratedPlaylist?) {
        _result.value = playlist
    }

    fun markSaved(playlist: GeneratedPlaylist, playlistId: Long): Boolean {
        val saved = playlist.copy(savedPlaylistId = playlistId)
        val isCurrent = _current.value === playlist
        if (isCurrent) _current.value = saved
        if (_result.value === playlist) _result.value = saved
        return isCurrent
    }

    fun clearSaved(playlistId: Long) {
        val current = _current.value
        val result = _result.value
        if (current?.savedPlaylistId == playlistId) {
            val cleared = current.copy(savedPlaylistId = null)
            _current.value = cleared
            if (result === current) {
                _result.value = cleared
                return
            }
        }
        if (result?.savedPlaylistId == playlistId) {
            _result.value = result.copy(savedPlaylistId = null)
        }
    }
}
