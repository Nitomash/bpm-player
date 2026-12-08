package com.nitomash.bpmplayer.ui.library

import android.net.Uri
import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nitomash.bpmplayer.data.db.entity.FolderEntity
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.data.music.MusicRepository
import com.nitomash.bpmplayer.data.music.OfflineTrackRepository
import com.nitomash.bpmplayer.data.music.OfflineTrackState
import com.nitomash.bpmplayer.data.linkimport.ImportCoordinator
import com.nitomash.bpmplayer.domain.linkimport.ImportRequest
import com.nitomash.bpmplayer.domain.linkimport.ImportOrigin
import com.nitomash.bpmplayer.R
import com.nitomash.bpmplayer.data.music.SidecarSyncManager
import com.nitomash.bpmplayer.data.playlist.PlaylistListSorter
import com.nitomash.bpmplayer.data.playlist.PlaylistRepository
import com.nitomash.bpmplayer.data.playlist.PlaylistSummary
import com.nitomash.bpmplayer.data.settings.SettingsRepository
import com.nitomash.bpmplayer.data.testing.TesterBeacon
import com.nitomash.bpmplayer.data.testing.TesterProgress
import com.nitomash.bpmplayer.domain.linkimport.AppLibraryRootRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val repository: MusicRepository,
    private val sidecarSync: SidecarSyncManager,
    private val playlistRepository: PlaylistRepository,
    private val settingsRepository: SettingsRepository,
    private val testerProgress: TesterProgress,
    private val appLibraryRootRepository: AppLibraryRootRepository,
    private val offlineTrackRepository: OfflineTrackRepository,
    private val importCoordinator: ImportCoordinator,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    val folders: StateFlow<List<FolderEntity>?> = repository.observeFolders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _libraryRootName = MutableStateFlow<String?>(null)
    val libraryRootName: StateFlow<String?> = _libraryRootName.asStateFlow()

    init {
        viewModelScope.launch {
            _libraryRootName.value = appLibraryRootRepository.getRoot()?.displayName
        }
    }

    val tracks: StateFlow<List<TrackEntity>?> = repository.observeTracks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val networkPlaybackTrackIds: StateFlow<Set<Long>> = repository.observeNetworkPlaybackTrackIds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _error = MutableSharedFlow<String>()
    val error: SharedFlow<String> = _error.asSharedFlow()
    val sidecarSyncFailures: StateFlow<Set<Long>> = sidecarSync.failedFolders

    private val _importResult = MutableSharedFlow<Int>()
    val importResult: SharedFlow<Int> = _importResult.asSharedFlow()

    private val _exportResult = MutableSharedFlow<Unit>()
    val exportResult: SharedFlow<Unit> = _exportResult.asSharedFlow()

    private val _sidecarBusy = MutableStateFlow(false)
    val sidecarBusy: StateFlow<Boolean> = _sidecarBusy.asStateFlow()

    private val _folderDeleted = MutableSharedFlow<Unit>()
    val folderDeleted: SharedFlow<Unit> = _folderDeleted.asSharedFlow()

    private val _exportError = MutableSharedFlow<String>()
    val exportError: SharedFlow<String> = _exportError.asSharedFlow()

    private val _folderSort = MutableStateFlow<Map<Long, TrackSort>>(emptyMap())
    val folderSort: StateFlow<Map<Long, TrackSort>> = _folderSort.asStateFlow()

    private val _collapsedFolders = MutableStateFlow<Set<Long>>(emptySet())
    val collapsedFolders: StateFlow<Set<Long>> = _collapsedFolders.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    @OptIn(FlowPreview::class)
    val filterQuery: StateFlow<String> = _searchQuery
        .debounce(SEARCH_DEBOUNCE_MS)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val content: StateFlow<LibraryContent?> = combine(
        folders,
        tracks,
        networkPlaybackTrackIds,
        filterQuery,
        _folderSort,
    ) { folderList, trackList, networkTrackIds, query, sortByFolder ->
        if (folderList == null || trackList == null) {
            null
        } else {
            buildLibraryContent(folderList, trackList, query, sortByFolder, networkTrackIds)
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val playlists: StateFlow<List<PlaylistSummary>> = combine(
        playlistRepository.observePlaylists(),
        settingsRepository.observe(),
    ) { summaries, settings ->
        PlaylistListSorter.sort(summaries, settings.playlistListSort)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _menuTrackId = MutableStateFlow<Long?>(null)
    val menuTrackId: StateFlow<Long?> = _menuTrackId.asStateFlow()

    private val _menuTrackStorageState = MutableStateFlow(OfflineTrackState.UNAVAILABLE)
    val menuTrackStorageState: StateFlow<OfflineTrackState> = _menuTrackStorageState.asStateFlow()

    val playlistsContainingMenuTrack: StateFlow<Set<Long>> = _menuTrackId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptySet())
            else playlistRepository.observePlaylistIdsContaining(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        if (query.isNotBlank()) {
            viewModelScope.launch { testerProgress.mark(TesterBeacon.LIBRARY_SEARCH_USED) }
        }
    }

    fun markTrackEditorOpened() {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.TRACK_OPEN_EDITOR) }
    }

    fun markBpmPromptAccepted() {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.LIBRARY_BPM_PROMPT_ACCEPTED) }
    }

    fun markBpmPromptDismissed() {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.LIBRARY_BPM_PROMPT_DISMISSED) }
    }
    fun markMassBpmSetupOpened() {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.MASS_BPM_SETUP_OPENED) }
    }

    fun openPlaylistMenu(trackId: Long) {
        _menuTrackId.value = trackId
        viewModelScope.launch {
            _menuTrackStorageState.value = offlineTrackRepository.state(trackId)
        }
    }

    fun closePlaylistMenu() {
        _menuTrackId.value = null
        _menuTrackStorageState.value = OfflineTrackState.UNAVAILABLE
    }

    fun downloadOfflineCopy(trackId: Long) {
        viewModelScope.launch {
            try {
                val session = importCoordinator.open()
                if (session == null || importCoordinator.enqueue(
                        session,
                        listOf(ImportRequest(link = "", targetFolderName = null, offlineTrackId = trackId, origin = ImportOrigin.OFFLINE)),
                    ) == null
                ) {
                    _error.emit(context.getString(R.string.import_busy))
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                _error.emit(context.getString(R.string.editor_offline_error))
            }
        }
    }

    fun removeOfflineCopy(trackId: Long) {
        viewModelScope.launch {
            if (!offlineTrackRepository.remove(trackId)) {
                _error.emit(context.getString(R.string.editor_offline_error))
            }
            if (_menuTrackId.value == trackId) {
                _menuTrackStorageState.value = offlineTrackRepository.state(trackId)
            }
        }
    }

    fun toggleTrackInPlaylist(trackId: Long, playlistId: Long) {
        val isMember = playlistId in playlistsContainingMenuTrack.value
        viewModelScope.launch {
            if (isMember) {
                playlistRepository.removeTracks(playlistId, setOf(trackId))
            } else {
                playlistRepository.addTracks(playlistId, listOf(trackId))
                testerProgress.mark(TesterBeacon.TRACK_ADD_TO_PLAYLIST_FROM_LIBRARY)
            }
        }
    }

    fun setFolderSort(folderId: Long, sort: TrackSort) {
        if (_folderSort.value[folderId] != sort) {
            viewModelScope.launch { testerProgress.mark(TesterBeacon.LIBRARY_SORT_CHANGED) }
        }
        _folderSort.value = _folderSort.value + (folderId to sort)
    }

    fun toggleFolderCollapsed(folderId: Long) {
        viewModelScope.launch { testerProgress.mark(TesterBeacon.FOLDER_EXPAND_COLLAPSE) }
        _collapsedFolders.value = if (folderId in _collapsedFolders.value) {
            _collapsedFolders.value - folderId
        } else {
            _collapsedFolders.value + folderId
        }
    }

    data class SuggestBpmArgs(
        val folderIds: Set<Long>,
        val count: Int,
    )

    private val _suggestBpmAfterScan = MutableSharedFlow<SuggestBpmArgs>(extraBufferCapacity = 1)
    val suggestBpmAfterScan: SharedFlow<SuggestBpmArgs> = _suggestBpmAfterScan.asSharedFlow()

    fun addFolder(uri: Uri) {
        viewModelScope.launch {
            _isScanning.value = true
            try {
                val result = repository.addFolder(uri)
                sidecarSync.requestFlush(result.folderId)
                testerProgress.mark(TesterBeacon.FOLDER_ADDED)
                suggestBpmIfNeeded(setOf(result.folderId), result.newUndefinedTracks)
            } catch (e: Exception) {
                Log.e(TAG, "addFolder failed for $uri", e)
                _error.emit(e.toString())
            } finally {
                _isScanning.value = false
            }
        }
    }

    fun removeFolder(folderId: Long) {
        viewModelScope.launch {
            repository.removeFolder(folderId)
            testerProgress.mark(TesterBeacon.FOLDER_REMOVED)
            _folderDeleted.emit(Unit)
        }
    }

    fun renameFolder(folderId: Long, displayName: String) {
        viewModelScope.launch { repository.renameFolder(folderId, displayName) }
    }

    fun rescanFolder(folderId: Long) {
        viewModelScope.launch {
            _isScanning.value = true
            try {
                val result = repository.rescanFolder(folderId)
                sidecarSync.requestFlush(folderId)
                testerProgress.mark(TesterBeacon.FOLDER_RESCAN)
                if (result != null) {
                    suggestBpmIfNeeded(setOf(folderId), result.newUndefinedTracks)
                }
            } catch (e: Exception) {
                Log.e(TAG, "rescanFolder failed for $folderId", e)
                _error.emit(e.toString())
            } finally {
                _isScanning.value = false
            }
        }
    }

    fun refreshAll() {
        viewModelScope.launch {
            if (_isScanning.value) return@launch
            _isScanning.value = true
            testerProgress.mark(TesterBeacon.LIBRARY_REFRESH_ALL)
            try {
                val folderList = repository.getFolders()
                val affected = linkedSetOf<Long>()
                var newUndefined = 0
                folderList.forEach { folder ->
                    try {
                        val result = repository.rescanFolder(folder.id)
                        sidecarSync.requestFlush(folder.id)
                        if (result != null) {
                            affected.add(folder.id)
                            newUndefined += result.newUndefinedTracks
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "refreshAll failed for ${folder.id}", e)
                        _error.emit(e.toString())
                    }
                }
                suggestBpmIfNeeded(affected, newUndefined)
            } catch (e: Exception) {
                Log.e(TAG, "refreshAll failed", e)
                _error.emit(e.toString())
            } finally {
                _isScanning.value = false
            }
        }
    }

    private suspend fun suggestBpmIfNeeded(folderIds: Set<Long>, newUndefinedTracks: Int) {
        if (newUndefinedTracks <= 0 || folderIds.isEmpty()) return
        if (settingsRepository.current().suppressBpmPromptAfterScan) return
        _suggestBpmAfterScan.tryEmit(
            SuggestBpmArgs(folderIds = folderIds, count = newUndefinedTracks),
        )
    }

    fun importSidecarFile(folderId: Long, uri: Uri) {
        if (_sidecarBusy.value) return
        viewModelScope.launch {
            _sidecarBusy.value = true
            try {
                val count = repository.importSidecarFile(folderId, uri)
                if (count > 0) {
                    sidecarSync.requestFlush(folderId)
                    testerProgress.mark(TesterBeacon.SIDECAR_IMPORT)
                }
                _importResult.emit(count)
            } catch (e: Exception) {
                Log.e(TAG, "importSidecarFile failed for $uri", e)
                _error.emit(e.toString())
            } finally {
                _sidecarBusy.value = false
            }
        }
    }

    fun exportSidecarFile(folderId: Long, uri: Uri) {
        if (_sidecarBusy.value) return
        viewModelScope.launch {
            _sidecarBusy.value = true
            try {
                val ok = repository.exportSidecarFile(folderId, uri)
                if (ok) {
                    testerProgress.mark(TesterBeacon.SIDECAR_EXPORT)
                    _exportResult.emit(Unit)
                } else {
                    _exportError.emit("write failed")
                }
            } catch (e: Exception) {
                Log.e(TAG, "exportSidecarFile failed for $uri", e)
                _exportError.emit(e.toString())
            } finally {
                _sidecarBusy.value = false
            }
        }
    }

    fun suppressBpmPromptAfterScan() {
        viewModelScope.launch {
            settingsRepository.update { it.copy(suppressBpmPromptAfterScan = true) }
        }
    }

    companion object {
        private const val TAG = "LibraryViewModel"
        private const val SEARCH_DEBOUNCE_MS = 250L
    }
}
