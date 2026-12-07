package com.nitomash.bpmplayer.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.data.music.MusicRepository
import com.nitomash.bpmplayer.data.player.PlaybackSession
import com.nitomash.bpmplayer.data.playlist.PlaylistListSorter
import com.nitomash.bpmplayer.data.playlist.PlaylistRepository
import com.nitomash.bpmplayer.data.playlist.PlaylistSummary
import com.nitomash.bpmplayer.data.settings.AppSettings
import com.nitomash.bpmplayer.data.settings.SettingsRepository
import com.nitomash.bpmplayer.data.testing.TesterBeacon
import com.nitomash.bpmplayer.data.testing.TesterProgress
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val playbackSession: PlaybackSession,
    private val musicRepository: MusicRepository,
    private val playlistRepository: PlaylistRepository,
    private val settingsRepository: SettingsRepository,
    private val testerProgress: TesterProgress,
) : ViewModel() {

    private var tempoAdjustmentSaveJob: Job? = null

    init {
        viewModelScope.launch {
            playbackSession.currentTrackId.collectLatest { id ->
                if (id == null) {
                    playbackSession.setCurrentBpm(null)
                } else {
                    musicRepository.observeById(id).collect { track ->
                        if (track != null) {
                            playbackSession.setCurrentBpm(track.bpm)
                            playbackSession.updatePlaybackOrderBpm(id, track.bpm)
                        }
                    }
                }
            }
        }
    }

    val isPlaying = playbackSession.isPlaying
    val isPreview = playbackSession.isPreview
    val isRestoring = playbackSession.isRestoring
    val currentTitle = playbackSession.currentTitle
    val currentNumber = playbackSession.currentNumber
    val queueSize = playbackSession.queueSize
    val hasPrevious = playbackSession.hasPrevious
    val hasNext = playbackSession.hasNext
    val shuffleEnabled = playbackSession.shuffleEnabled
    val repeatMode = playbackSession.repeatMode
    val positionMs = playbackSession.positionMs
    val durationMs = playbackSession.durationMs
    val currentTrackId = playbackSession.currentTrackId
    val playbackSourceState = playbackSession.playbackSourceState
    val isSeekPending = playbackSession.isSeekPending
    val currentPlaylistId = playbackSession.currentPlaylistId
    val isGeneratedQueue = playbackSession.isGeneratedQueue
    val gapRemainingMs = playbackSession.gapRemainingMs

    val isPlaylistActive: StateFlow<Boolean> = combine(
        playbackSession.currentPlaylistId,
        playbackSession.isGeneratedQueue,
        playbackSession.queueSize,
        playbackSession.isPreview,
        playbackSession.hasUserStarted,
    ) { playlistId, generated, queueSize, isPreview, started ->
        started && queueSize > 0 && !isPreview && (playlistId != null || generated)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val appSettings: StateFlow<AppSettings> = settingsRepository.observe()
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val currentBpm = playbackSession.currentBpm

    fun updateCurrentBpm(bpm: Double?) {
        playbackSession.setCurrentBpm(bpm)
    }

    suspend fun getTrack(id: Long): TrackEntity? = musicRepository.getById(id)

    val playlists: StateFlow<List<PlaylistSummary>> = combine(
        playlistRepository.observePlaylists(),
        settingsRepository.observe(),
    ) { summaries, settings ->
        PlaylistListSorter.sort(summaries, settings.playlistListSort)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    val playlistsContainingCurrentTrack: StateFlow<Set<Long>> = currentTrackId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptySet())
            else playlistRepository.observePlaylistIdsContaining(id)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptySet(),
        )

    fun toggleCurrentTrackInPlaylist(playlistId: Long) {
        val trackId = currentTrackId.value ?: return
        viewModelScope.launch {
            if (playlistId in playlistsContainingCurrentTrack.value) {
                playlistRepository.removeTracks(playlistId, setOf(trackId))
            } else {
                playlistRepository.addTracks(playlistId, listOf(trackId))
                testerProgress.mark(TesterBeacon.PLAYER_ADD_CURRENT_TO_PLAYLIST)
            }
        }
    }

    fun markOpenPlaylist() {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.PLAYER_OPEN_PLAYLIST_FROM_PLAYER) }
    }

    fun markEditBpm() {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.PLAYER_EDIT_BPM) }
    }

    fun togglePlayback() {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.PLAYER_PLAY_PAUSE_TOGGLED) }
        playbackSession.togglePlayback()
    }

    fun setPlaybackProcessingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) testerProgress.mark(TesterBeacon.PLAYER_INTERVAL_ENABLED)
        }
        updateSettings { it.copy(playbackProcessingEnabled = enabled) }
    }

    fun setPlaybackLimitSeconds(seconds: Int) {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.PLAYER_INTERVAL_LIMIT_CHANGED) }
        updateSettings {
            it.copy(playbackLimitSeconds = seconds.coerceIn(0, AppSettings.PLAYBACK_LIMIT_MAX))
        }
    }

    fun setPlaybackGapSeconds(seconds: Int) {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.PLAYER_INTERVAL_GAP_CHANGED) }
        updateSettings {
            it.copy(playbackGapSeconds = seconds.coerceIn(0, AppSettings.PLAYBACK_GAP_MAX))
        }
    }

    fun setPlaybackStartDelayEnabled(enabled: Boolean) {
        updateSettings { it.copy(playbackStartDelayEnabled = enabled) }
    }

    fun setPlaybackStartDelaySeconds(seconds: Int) {
        updateSettings {
            it.copy(playbackStartDelaySeconds = seconds.coerceIn(0, AppSettings.PLAYBACK_START_DELAY_MAX))
        }
    }

    fun setTempoAdjustmentEnabled(enabled: Boolean) {
        playbackSession.setTempoAdjustmentEnabled(enabled)
        updateSettings { it.copy(tempoAdjustmentEnabled = enabled) }
    }

    fun previewTempoAdjustmentPosition(position: Float) {
        playbackSession.previewTempoAdjustmentPosition(position)
    }

    fun setTempoAdjustmentPosition(position: Float) {
        val normalized = position.coerceIn(-1f, 1f)
        tempoAdjustmentSaveJob?.cancel()
        tempoAdjustmentSaveJob = viewModelScope.launch {
            delay(TEMPO_ADJUSTMENT_SAVE_DELAY_MS)
            playbackSession.setTempoAdjustmentPosition(normalized)
            settingsRepository.update { it.copy(tempoAdjustmentPosition = normalized) }
        }
    }

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settingsRepository.update(transform) }
    }

    fun next() {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.PLAYER_NEXT) }
        playbackSession.next()
    }

    fun previous() {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.PLAYER_PREVIOUS) }
        playbackSession.previous()
    }

    fun toggleShuffle() {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.PLAYER_SHUFFLE_TOGGLED) }
        playbackSession.toggleShuffle()
    }

    fun cycleRepeat() {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.PLAYER_REPEAT_CYCLED) }
        playbackSession.cycleRepeat()
    }

    fun seekTo(positionMs: Long) {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.PLAYER_SEEK_USED) }
        playbackSession.seekTo(positionMs)
    }

    fun seekToFraction(fraction: Float) {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.PLAYER_SEEK_USED) }
        playbackSession.seekToFraction(fraction)
    }

    fun isRepeatOn(mode: Int) = mode != Player.REPEAT_MODE_OFF

    private companion object {
        const val TEMPO_ADJUSTMENT_SAVE_DELAY_MS = 500L
    }
}
