package com.nitomash.bpmplayer.ui.playlists

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nitomash.bpmplayer.R
import com.nitomash.bpmplayer.data.db.entity.FolderEntity
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.data.generation.resolvePlaylistIdsForGeneration
import com.nitomash.bpmplayer.data.generation.selectTracksByFolders
import com.nitomash.bpmplayer.data.generation.selectTracksByPlaylists
import com.nitomash.bpmplayer.data.music.MusicRepository
import com.nitomash.bpmplayer.data.player.GeneratedPlaylist
import com.nitomash.bpmplayer.data.player.GeneratedPlaylistStore
import com.nitomash.bpmplayer.data.player.PlaybackSession
import com.nitomash.bpmplayer.data.player.toPlayerTrack
import com.nitomash.bpmplayer.data.playlist.PlaylistListSorter
import com.nitomash.bpmplayer.data.settings.GeneratorOrderStore
import com.nitomash.bpmplayer.data.playlist.PlaylistRepository
import com.nitomash.bpmplayer.data.playlist.PlaylistSummary
import com.nitomash.bpmplayer.data.settings.SettingsRepository
import com.nitomash.bpmplayer.data.testing.TesterBeacon
import com.nitomash.bpmplayer.data.testing.TesterProgress
import com.nitomash.bpmplayer.domain.playlist.PlaylistGenerator
import com.nitomash.bpmplayer.domain.playlist.PlaylistNameSpec
import com.nitomash.bpmplayer.domain.playlist.PlaylistOrder
import com.nitomash.bpmplayer.domain.playlist.PlaylistTrack
import com.nitomash.bpmplayer.domain.tempo.TempoUnit
import com.nitomash.bpmplayer.domain.linkimport.AppLibraryRootRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

@HiltViewModel
class GeneratorViewModel @Inject constructor(
    private val repository: MusicRepository,
    private val playlistRepository: PlaylistRepository,
    private val settingsRepository: SettingsRepository,
    private val playbackSession: PlaybackSession,
    private val generatedPlaylistStore: GeneratedPlaylistStore,
    private val generatorOrderStore: GeneratorOrderStore,
    private val testerProgress: TesterProgress,
    private val appLibraryRootRepository: AppLibraryRootRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _generating = MutableStateFlow(false)
    val generating: StateFlow<Boolean> = _generating.asStateFlow()

    private val _result = MutableStateFlow<List<TrackEntity>>(emptyList())
    val result: StateFlow<List<TrackEntity>> = _result.asStateFlow()

    private val _generated = MutableStateFlow(false)
    val generated: StateFlow<Boolean> = _generated.asStateFlow()

    private val _savedToPlaylist = MutableSharedFlow<Unit>()
    val savedToPlaylist: SharedFlow<Unit> = _savedToPlaylist.asSharedFlow()

    private val _savingToPlaylist = MutableStateFlow(false)
    val savingToPlaylist: StateFlow<Boolean> = _savingToPlaylist.asStateFlow()

    val currentTitle = playbackSession.currentTitle
    val currentNumber = playbackSession.currentNumber
    val queueSize = playbackSession.queueSize
    val isPlaying = playbackSession.isPlaying
    val isRestoring = playbackSession.isRestoring
    val hasPrevious = playbackSession.hasPrevious
    val hasNext = playbackSession.hasNext
    val shuffleEnabled = playbackSession.shuffleEnabled

    val generatorOrder: StateFlow<PlaylistOrder> = generatorOrderStore.current
    private val _libraryRootName = MutableStateFlow<String?>(null)
    val libraryRootName: StateFlow<String?> = _libraryRootName.asStateFlow()

    init {
        viewModelScope.launch { _libraryRootName.value = appLibraryRootRepository.getRoot()?.displayName }
        viewModelScope.launch {
            generatedPlaylistStore.result.collect { current ->
                if (current != null) {
                    _result.value = current.tracks
                    _generated.value = true
                }
            }
        }
    }

    val folders: StateFlow<List<FolderEntity>> = repository.observeFolders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val playlists: StateFlow<List<PlaylistSummary>> = combine(
        playlistRepository.observePlaylists(),
        settingsRepository.observe(),
    ) { summaries, settings ->
        PlaylistListSorter.sort(summaries, settings.playlistListSort)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun markAdvancedOpened() {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.GENERATOR_ADVANCED_OPENED) }
    }

    fun saveGeneratorOrder(order: PlaylistOrder) {
        generatorOrderStore.set(order)
    }

    fun generate(
        scope: GenerationScope,
        allFolders: Boolean,
        folderIds: Set<Long>,
        allPlaylists: Boolean,
        playlistIds: Set<Long>,
        minText: String,
        maxText: String,
        unit: TempoUnit = TempoUnit.BPM,
        countText: String,
        order: PlaylistOrder,
    ) {
        viewModelScope.launch {
            _generating.value = true
            if (minText.isNotBlank() || maxText.isNotBlank()) {
                testerProgress.mark(TesterBeacon.GENERATOR_BPM_RANGE_SET)
            }
            if (countText.isNotBlank()) {
                testerProgress.mark(TesterBeacon.GENERATOR_COUNT_SET)
            }
            if (order != PlaylistOrder.RANDOM) {
                testerProgress.mark(TesterBeacon.GENERATOR_ORDER_CHANGED)
            }
            when (scope) {
                GenerationScope.FOLDERS -> if (!allFolders || folderIds.isNotEmpty()) {
                    testerProgress.mark(TesterBeacon.GENERATOR_SCOPE_FOLDERS_USED)
                }
                GenerationScope.PLAYLISTS -> testerProgress.mark(TesterBeacon.GENERATOR_SCOPE_PLAYLISTS_USED)
            }
            val tracks = when (scope) {
                GenerationScope.FOLDERS -> selectTracksByFolders(
                    allTracks = repository.getTracksWithBpm(),
                    folders = repository.getFolders(),
                    allFolders = allFolders,
                    selectedIds = folderIds,
                )

                GenerationScope.PLAYLISTS -> {
                    val ordered = PlaylistListSorter.sort(
                        playlistRepository.getPlaylists(),
                        settingsRepository.current().playlistListSort,
                    )
                    val resolvedIds = resolvePlaylistIdsForGeneration(ordered, allPlaylists, playlistIds)
                    val tracksByPlaylist = resolvedIds.associateWith { playlistRepository.getTracksInDisplayOrder(it) }
                    selectTracksByPlaylists(resolvedIds, tracksByPlaylist)
                }
            }
            val candidates = tracks.mapNotNull { track ->
                track.bpm?.let { bpm -> PlaylistTrack(track.id, bpm, track.title) }
            }
            val spec = PlaylistNameSpec.parse(minText, maxText, countText)
            val selected = PlaylistGenerator.generate(
                candidates = candidates,
                minBpm = spec.minBpm,
                maxBpm = spec.maxBpm,
                count = spec.trackCount,
                order = order,
            )
            val byId = tracks.associateBy { it.id }
            val selectedTracks = selected.mapNotNull { byId[it.trackId] }
            _result.value = selectedTracks
            if (selectedTracks.isNotEmpty()) {
                testerProgress.mark(TesterBeacon.GENERATOR_GENERATED)
                generatedPlaylistStore.putResult(
                    GeneratedPlaylist(
                        name = renderPlaylistName(spec, order, unit),
                        tracks = selectedTracks,
                    ),
                )
            } else {
                generatedPlaylistStore.putResult(null)
            }
            _generated.value = true
            _generating.value = false
        }
    }

    fun saveToPlaylist() {
        if (_savingToPlaylist.value) return
        _savingToPlaylist.value = true
        viewModelScope.launch {
            try {
                val generated = generatedPlaylistStore.result.value ?: return@launch
                if (generated.tracks.isEmpty()) return@launch
                val playlistId = playlistRepository.create(generated.name)
                playlistRepository.addTracks(playlistId, generated.tracks.map { it.id })
                val isCurrent = generatedPlaylistStore.markSaved(generated, playlistId)
                if (isCurrent && playbackSession.isGeneratedQueue.value) {
                    playbackSession.setCurrentPlaylistId(playlistId, generated.name)
                }
                testerProgress.mark(TesterBeacon.GENERATOR_SAVED_TO_PLAYLIST)
                _savedToPlaylist.emit(Unit)
            } finally {
                _savingToPlaylist.value = false
            }
        }
    }

    fun openPlayer() {
        val queue = _result.value.map { it.toPlayerTrack() }
        if (queue.isEmpty()) return
        val generated = generatedPlaylistStore.result.value ?: return
        generatedPlaylistStore.put(generated)
        val savedPlaylistId = generated.savedPlaylistId
        playbackSession.openQueue(
            queue,
            playlistId = savedPlaylistId,
            startIndex = 0,
            generated = savedPlaylistId == null,
            randomStart = true,
            playlistName = generated.name,
        )
        viewModelScope.launch { testerProgress.mark(TesterBeacon.GENERATOR_RESULT_OPEN_PLAYER) }
    }

    fun playFrom(index: Int) {
        val queue = _result.value.map { it.toPlayerTrack() }
        if (queue.isEmpty()) return
        val generated = generatedPlaylistStore.result.value ?: return
        generatedPlaylistStore.put(generated)
        val savedPlaylistId = generated.savedPlaylistId
        playbackSession.openQueue(
            queue,
            playlistId = savedPlaylistId,
            startIndex = index,
            generated = savedPlaylistId == null,
            playlistName = generated.name,
        )
        viewModelScope.launch { testerProgress.mark(TesterBeacon.GENERATOR_RESULT_PLAY_FROM_TRACK) }
    }

    private fun renderPlaylistName(spec: PlaylistNameSpec, order: PlaylistOrder, unit: TempoUnit): String {
        val range = when {
            spec.minBpm != null && spec.maxBpm != null -> context.getString(
                if (unit == TempoUnit.BARS) R.string.bars_name_range_both else R.string.playlist_name_range_both,
                unit.format(spec.minBpm),
                unit.format(spec.maxBpm),
            )
            spec.minBpm != null -> context.getString(if (unit == TempoUnit.BARS) R.string.bars_name_range_min else R.string.playlist_name_range_min, unit.format(spec.minBpm))
            spec.maxBpm != null -> context.getString(if (unit == TempoUnit.BARS) R.string.bars_name_range_max else R.string.playlist_name_range_max, unit.format(spec.maxBpm))
            else -> context.getString(if (unit == TempoUnit.BARS) R.string.bars_name_range_any else R.string.playlist_name_range_any)
        }
        val orderLabel = context.getString(playlistOrderLabelRes(order))
        val createdAt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date())
        return context.getString(R.string.playlist_name_full, range, orderLabel, createdAt)
    }
}
