package com.nitomash.bpmplayer.ui.editor

import androidx.lifecycle.SavedStateHandle
import com.nitomash.bpmplayer.data.bpm.MassBpmCoordinator
import com.nitomash.bpmplayer.data.bpm.MassBpmNotifier
import com.nitomash.bpmplayer.data.bpm.MassBpmConflictException
import com.nitomash.bpmplayer.data.db.BpmDatabase
import kotlinx.coroutines.flow.combine
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nitomash.bpmplayer.data.bpm.AutoBpmDetector
import com.nitomash.bpmplayer.data.bpm.BpmDetectionFailure
import com.nitomash.bpmplayer.data.bpm.BpmDetectionResult
import com.nitomash.bpmplayer.data.db.entity.BpmSource
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.data.music.MusicRepository
import com.nitomash.bpmplayer.data.music.collectionDisplayPath
import com.nitomash.bpmplayer.domain.linkimport.AppLibraryRootRepository
import com.nitomash.bpmplayer.data.player.PlaybackSession
import com.nitomash.bpmplayer.data.player.toPlayerTrack
import com.nitomash.bpmplayer.data.testing.TesterBeacon
import com.nitomash.bpmplayer.data.testing.TesterProgress
import com.nitomash.bpmplayer.ui.library.AutoDetectUiState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class BatchTrack(
    val trackId: Long,
    val folderId: Long,
    val folderName: String,
    val title: String,
    val accessUri: String,
    val bpm: Double?,
    val bpmSource: BpmSource?,
    val status: BatchTrackStatus,
)

private data class PendingBpm(val bpm: Double, val source: BpmSource)

private data class BatchUpdate(
    val itemIds: Set<Long>,
    val pending: Map<Long, PendingBpm>,
    val failedIds: Set<Long>,
    val detectingIds: Set<Long>,
)

@HiltViewModel
@OptIn(FlowPreview::class)
class MassBpmViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: MusicRepository,
    private val playbackSession: PlaybackSession,
    private val autoBpmDetector: AutoBpmDetector,
    private val testerProgress: TesterProgress,
    private val appLibraryRootRepository: AppLibraryRootRepository,
    private val coordinator: MassBpmCoordinator,
    private val database: BpmDatabase,
    private val notifier: MassBpmNotifier,
) : ViewModel() {

    private val allTracks: Boolean = savedStateHandle.get<Boolean>(ARG_ALL_TRACKS) ?: true
    private val expectedSession: String? = savedStateHandle.get<String>(ARG_SESSION_ID)
    private val folderIds: Set<Long> = savedStateHandle.get<String>(ARG_FOLDER_IDS)
        .orEmpty()
        .split(',')
        .mapNotNullTo(linkedSetOf()) { it.toLongOrNull() }

    private val trackIds: Set<Long>? = savedStateHandle.get<String>(ARG_TRACK_IDS)
        ?.takeIf { it.isNotEmpty() }
        ?.split(',')
        ?.mapNotNullTo(linkedSetOf()) { it.toLongOrNull() }

    private val _items = MutableStateFlow<List<BatchTrack>>(emptyList())
    val items: StateFlow<List<BatchTrack>> = _items.asStateFlow()
    val groups = items.map { it.groupBy { item -> item.folderId } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val _detecting = MutableStateFlow(false)
    val detecting: StateFlow<Boolean> = _detecting.asStateFlow()

    private val _selectedTarget = MutableStateFlow<TrackEntity?>(null)
    val selectedTarget: StateFlow<TrackEntity?> = _selectedTarget.asStateFlow()

    private val _autoDetectState = MutableStateFlow<AutoDetectUiState>(AutoDetectUiState.Idle)
    val autoDetectState: StateFlow<AutoDetectUiState> = _autoDetectState.asStateFlow()

    private val _hasChanges = MutableStateFlow(false)
    val hasChanges: StateFlow<Boolean> = _hasChanges.asStateFlow()

    private val _saved = MutableSharedFlow<Unit>()
    val saved: SharedFlow<Unit> = _saved.asSharedFlow()
    private val _discarded = MutableSharedFlow<Unit>()
    val discarded: SharedFlow<Unit> = _discarded.asSharedFlow()
    private val _confirmDiscard = MutableSharedFlow<Unit>()
    val confirmDiscard: SharedFlow<Unit> = _confirmDiscard.asSharedFlow()

    val isPlaying: StateFlow<Boolean> = playbackSession.isPlaying

    private val baseItems = mutableListOf<BatchTrack>()
    private val folderNames = mutableMapOf<Long, String>()
    private val trackById = mutableMapOf<Long, TrackEntity>()
    private val pending = mutableMapOf<Long, PendingBpm>()
    private val failedIds = mutableSetOf<Long>()
    private val detectingIds = mutableSetOf<Long>()
    private var sessionId: String? = null
    private val _saveError = MutableStateFlow<String?>(null)
    val saveError: StateFlow<String?> = _saveError.asStateFlow()
    private val _conflicts = MutableStateFlow<List<String>>(emptyList())
    val conflicts: StateFlow<List<String>> = _conflicts.asStateFlow()
    private val _editing = MutableStateFlow(false)
    val editing: StateFlow<Boolean> = _editing.asStateFlow()
    private var conflictIds = emptyList<Long>()
    private var singleDetectJob: Job? = null

    init {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.MASS_BPM_SCREEN_OPENED) }
        viewModelScope.launch {
            try {
                val session = coordinator.open(allTracks, folderIds, expectedSession, trackIds) ?: return@launch
                sessionId = session.id
                val sessionFolders = session.folderIds.split(',').mapNotNull { it.toLongOrNull() }.toSet()
                val folders = repository.getFolders().filter { it.id in sessionFolders }
                val rootName = appLibraryRootRepository.getRoot()?.displayName
                folderNames.putAll(folders.associate { it.id to collectionDisplayPath(rootName, it.storagePath) })
                val ids = database.massBpmDao().items(session.id).map { it.trackId }.toSet()
                val folderTracks = folders.flatMap { folder -> repository.getByFolder(folder.id) }
                val sessionTracks = database.trackDao().getByIds(ids.toList())
                val tracks = withContext(Dispatchers.Default) {
                    val visible = folderTracks.filter { it.id in ids }.associateBy { it.id }
                    sessionTracks.map { visible[it.id] ?: it }
                        .sortedWith(compareBy<TrackEntity> { it.folderId }.thenBy { it.title.trim().lowercase() })
                }
                trackById.putAll(tracks.associateBy { it.id })
                baseItems += tracks.map { track ->
                    BatchTrack(track.id, track.folderId, folderNames[track.folderId].orEmpty(), track.title,
                        track.accessUri, track.bpm, track.bpmSource, BatchTrackStatus.IDLE)
                }
                publish()
                viewModelScope.launch {
                    combine(database.massBpmDao().observeSession(), database.massBpmDao().observeItems(session.id)) { current, items -> current to items }
                        .sample(250)
                        .collect { (current, items) ->
                            val detecting = current?.state == "running" || current?.state == "cancelling"
                            val update = withContext(Dispatchers.Default) {
                                val ids = HashSet<Long>(items.size)
                                val pending = HashMap<Long, PendingBpm>()
                                val failed = HashSet<Long>()
                                val active = HashSet<Long>()
                                items.forEach { item ->
                                    ids += item.trackId
                                    if (item.bpm != null && item.source != null) pending[item.trackId] = PendingBpm(item.bpm, item.source)
                                    if (item.state == "failed" && !item.edited) failed += item.trackId
                                    if (item.state == "detecting" && detecting) active += item.trackId
                                }
                                BatchUpdate(ids, pending, failed, active)
                            }
                            _detecting.value = detecting
                            if (current != null) {
                                baseItems.removeAll { it.trackId !in update.itemIds }
                                trackById.keys.retainAll(update.itemIds)
                            }
                            pending.clear()
                            pending.putAll(update.pending)
                            failedIds.clear()
                            failedIds.addAll(update.failedIds)
                            detectingIds.clear()
                            detectingIds.addAll(update.detectingIds)
                            publish()
                        }
                }
                viewModelScope.launch {
                    try {
                        if (session.state == "running") coordinator.enqueue(session.id)
                        if (session.state == "cancelling") coordinator.cancel(session.id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        _saveError.value = "error"
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _saveError.value = "error"
            } finally {
                _loaded.value = true
            }
        }
    }

    fun startDetection() {
        val id = sessionId ?: return
        viewModelScope.launch {
            try {
                coordinator.start(id)
                launch { runCatching { testerProgress.mark(TesterBeacon.MASS_BPM_BATCH_DETECT_STARTED) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _saveError.value = "error"
            }
        }
    }

    fun cancelDetection() {
        val id = sessionId ?: return
        if (_editing.value) return
        _editing.value = true
        viewModelScope.launch {
            try {
                coordinator.cancel(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _saveError.value = "error"
            } finally {
                _editing.value = false
            }
        }
    }

    fun saveAll() {
        val id = sessionId ?: return
        if (_detecting.value || _editing.value) return
        _editing.value = true
        viewModelScope.launch {
            try {
                coordinator.save(id)
                launch { runCatching { testerProgress.mark(TesterBeacon.MASS_BPM_SAVED) } }
                _saved.emit(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: MassBpmConflictException) {
                conflictIds = e.trackIds
                val current = database.trackDao().getByIds(e.trackIds).associateBy { it.id }
                _conflicts.value = e.trackIds.map { trackById[it]?.title ?: current[it]?.title ?: "№$it" }
                _saveError.value = "conflict"
            } catch (e: Exception) {
                _saveError.value = "error"
            } finally {
                _editing.value = false
            }
        }
    }

    fun clearSaveError() { _saveError.value = null }

    fun resolveConflicts() {
        val id = sessionId ?: return
        viewModelScope.launch {
            try {
                coordinator.resolveConflicts(id, conflictIds)
                _saveError.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _saveError.value = "error"
            }
        }
    }

    fun setVisible(visible: Boolean) = notifier.setVisible(visible)

    fun requestBack() {
        if (_editing.value) return
        _editing.value = true
        viewModelScope.launch {
            try {
                val id = sessionId
                if (id == null) {
                    _discarded.emit(Unit)
                } else {
                    val session = database.massBpmDao().current()?.takeIf { it.id == id }
                    val hasPending = database.massBpmDao().items(id).any { it.bpm != null }
                    if (hasPending || session?.state == "running" || session?.state == "cancelling") {
                        _confirmDiscard.emit(Unit)
                    } else {
                        coordinator.discard(id)
                        _discarded.emit(Unit)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _saveError.value = "error"
            } finally {
                _editing.value = false
            }
        }
    }

    fun discard() {
        val id = sessionId ?: return
        if (_editing.value) return
        _editing.value = true
        cancelSingleDetect()
        playbackSession.endPreview()
        viewModelScope.launch {
            try {
                coordinator.discard(id)
                launch { runCatching { testerProgress.mark(TesterBeacon.MASS_BPM_DISCARDED) } }
                _discarded.emit(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _saveError.value = "error"
            } finally {
                _editing.value = false
            }
        }
    }

    fun openTarget(trackId: Long) {
        cancelSingleDetect()
        val baseTrack = trackById[trackId] ?: return
        val p = pending[trackId]
        _selectedTarget.value = baseTrack.copy(
            bpm = p?.bpm ?: baseTrack.bpm,
            bpmSource = p?.source ?: baseTrack.bpmSource,
        )
        playbackSession.setStopOnTrackEnd(true)
        playbackSession.previewTrack(baseTrack.toPlayerTrack())
    }

    fun togglePlayback() {
        val target = _selectedTarget.value ?: return
        playbackSession.togglePreviewPlayback(target.toPlayerTrack())
    }

    fun skipForward() {
        playbackSession.skipForward()
    }

    fun saveFromEditor(bpm: Double, source: BpmSource) {
        val target = _selectedTarget.value ?: return
        val id = sessionId ?: return
        if (_editing.value) return
        _editing.value = true
        viewModelScope.launch {
            try {
                database.massBpmDao().edit(id, target.id, bpm, source)
                testerProgress.mark(TesterBeacon.MASS_BPM_ITEM_EDITED)
                dismissEditor()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _saveError.value = "error"
            } finally {
                _editing.value = false
            }
        }
    }

    fun autoDetectSingle() {
        val target = _selectedTarget.value ?: return
        if (singleDetectJob?.isActive == true) return
        _autoDetectState.value = AutoDetectUiState.Detecting
        singleDetectJob = viewModelScope.launch {
            try {
                val result = autoBpmDetector.detect(
                    target.id,
                    savedBpm = target.bpm,
                    savedSource = target.bpmSource,
                ) {
                    coroutineContext.ensureActive()
                    true
                }
                _autoDetectState.value = when (result) {
                    is BpmDetectionResult.Success -> AutoDetectUiState.Detected(result.bpm)
                    is BpmDetectionResult.Failure -> AutoDetectUiState.Failed(result.reason)
                }
            } catch (e: CancellationException) {
                _autoDetectState.value = AutoDetectUiState.Idle
                throw e
            } catch (e: Exception) {
                android.util.Log.w("BpmMassDetect", "single detect crashed", e)
                _autoDetectState.value = AutoDetectUiState.Failed(BpmDetectionFailure.DECODE_FAILED)
            }
        }
    }

    fun cancelSingleDetect() {
        singleDetectJob?.cancel()
        _autoDetectState.value = AutoDetectUiState.Idle
    }

    fun dismissEditor() {
        cancelSingleDetect()
        playbackSession.setStopOnTrackEnd(false)
        playbackSession.endPreview()
        _selectedTarget.value = null
    }

    private suspend fun publish() {
        _hasChanges.value = pending.isNotEmpty()
        val current = _items.value
        val rebuilt = withContext(Dispatchers.Default) {
            val result = baseItems.mapIndexed { index, baseItem ->
                val p = pending[baseItem.trackId]
                val next = baseItem.copy(
                    status = resolveBatchStatus(baseItem.trackId, detectingIds, failedIds, pending.keys),
                    bpm = p?.bpm ?: baseItem.bpm,
                    bpmSource = p?.source ?: baseItem.bpmSource,
                )
                current.getOrNull(index)?.takeIf { it == next } ?: next
            }
            result.takeUnless { it == current }
        }
        if (rebuilt != null) _items.value = rebuilt
    }

    override fun onCleared() {
        playbackSession.endPreview()
    }

    companion object {
        const val ARG_ALL_TRACKS = "allTracks"
        const val ARG_FOLDER_IDS = "folderIds"
        const val ARG_TRACK_IDS = "trackIds"
        const val ARG_SESSION_ID = "sessionId"
        const val ROUTE = "mass_bpm"

        fun selectedRoute(trackIds: Set<Long>): String =
            "$ROUTE?trackIds=${trackIds.joinToString(",")}"

        fun route(scope: MassBpmScope, folderIds: Set<Long>): String =
            "$ROUTE?allTracks=${scope == MassBpmScope.ALL}&folderIds=${folderIds.joinToString(",")}"
    }
}
