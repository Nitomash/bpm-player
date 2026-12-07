package com.nitomash.bpmplayer.ui.importlink

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nitomash.bpmplayer.R
import com.nitomash.bpmplayer.data.db.entity.FolderEntity
import com.nitomash.bpmplayer.data.db.entity.FolderKind
import com.nitomash.bpmplayer.data.music.FolderScanner
import com.nitomash.bpmplayer.data.music.MusicRepository
import com.nitomash.bpmplayer.data.music.collectionDisplayPath
import com.nitomash.bpmplayer.data.linkimport.ImportCoordinator
import com.nitomash.bpmplayer.domain.linkimport.AppLibraryRoot
import com.nitomash.bpmplayer.domain.linkimport.AppLibraryRootRepository
import com.nitomash.bpmplayer.domain.linkimport.ImportFileKind
import com.nitomash.bpmplayer.domain.linkimport.ImportJobId
import com.nitomash.bpmplayer.domain.linkimport.ImportJobState
import com.nitomash.bpmplayer.domain.linkimport.ImportJobSnapshot
import com.nitomash.bpmplayer.domain.linkimport.ImportOrigin
import com.nitomash.bpmplayer.domain.linkimport.ImportPreview
import com.nitomash.bpmplayer.domain.linkimport.ImportRequest
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkException
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkImportUseCase
import com.nitomash.bpmplayer.domain.linkimport.SupportedImportFormats
import com.nitomash.bpmplayer.domain.linkimport.retryRequests
import com.nitomash.bpmplayer.domain.linkimport.retryFormIndices
import com.nitomash.bpmplayer.domain.sharing.CollectionShareLink
import com.nitomash.bpmplayer.domain.sharing.CollectionShareLinks
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.cancellable
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.coroutines.coroutineContext

private const val NAME_LOOKUP_DELAY_MS = 700L

@HiltViewModel
class ImportViewModel @Inject constructor(
    private val importUseCase: PublicLinkImportUseCase,
    private val coordinator: ImportCoordinator,
    private val rootRepository: AppLibraryRootRepository,
    private val musicRepository: MusicRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ImportUiState())
    val uiState: StateFlow<ImportUiState> = _uiState.asStateFlow()
    private val _busyEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val busyEvents = _busyEvents.asSharedFlow()

    private var activeJobId: ImportJobId? = null
    private var lastJobId: ImportJobId? = null
    private var jobObserver: Job? = null
    private var nameLookupJob: Job? = null
    private var folderNameAutoFilled = false
    private var lastResolvedLink: String? = null
    private var updateFolder: FolderEntity? = null
    private var updateJobIds: List<ImportJobId> = emptyList()
    private var updateJobIndices: List<Int> = emptyList()
    private var operationJobIndices: List<Int> = emptyList()
    private var updateObservers: List<Job> = emptyList()
    private val initializationComplete = CompletableDeferred<Unit>()
    private var collectionPreparationJob: Job? = null
    private var collectionOpeningJob: Job? = null
    private var collectionStartJob: Job? = null
    private var collectionRequestId = 0L
    private var sessionId = 0L
    private var incomingRequestId = 0L

    init {
        viewModelScope.launch {
            val folders = musicRepository.getFolders()
            _uiState.update { it.copy(folders = folders) }
            musicRepository.observeFolders().collect { folders ->
                _uiState.update { it.copy(folders = folders) }
            }
        }
        viewModelScope.launch {
            try {
                val root = rootRepository.getRoot()
                val folders = musicRepository.getFolders()
                val requested = savedStateHandle.get<String>(IMPORT_ARG_JOB_ID)?.let(::ImportJobId)
                val job = coordinator.resume(null) ?: requested?.let { coordinator.resume(it) }
                if (job != null) {
                    restoreJob(job, root, folders)
                    return@launch
                }
                val folderId = savedStateHandle.get<Long>(IMPORT_ARG_FOLDER_ID)?.takeIf { it > 0 }
                if (folderId != null) {
                    val folder = musicRepository.getFolder(folderId)
                    if (folder == null || folder.sourceLinks.isEmpty()) {
                        _uiState.value = _uiState.value.copy(
                            root = root,
                            mode = ImportFormMode.UPDATE,
                            errorRes = R.string.import_update_empty,
                        )
                        return@launch
                    }
                    updateFolder = folder
                    _uiState.value = _uiState.value.copy(
                        root = root,
                        mode = ImportFormMode.UPDATE,
                        folderDisplayName = collectionDisplayPath(root?.displayName, folder.storagePath),
                        updateLinks = folder.sourceLinks.map(::UpdateLinkState),
                    )
                    startUpdate()
                } else {
                    val initialLinks = CollectionShareLinks.decode(
                        savedStateHandle.get<String>(IMPORT_ARG_LINKS),
                    )
                    if (initialLinks.isNotEmpty()) {
                        val session = coordinator.open()
                        if (session == null) {
                            _busyEvents.tryEmit(Unit)
                            _uiState.value = _uiState.value.copy(root = root)
                            return@launch
                        }
                        sessionId = session
                        _uiState.value = _uiState.value.copy(
                            root = root,
                            mode = ImportFormMode.COLLECTION,
                            updateLinks = initialLinks.map(::UpdateLinkState),
                        )
                        prepareCollection(autoStart = false, requestId = nextCollectionRequestId())
                        return@launch
                    }
                    _uiState.update { it.copy(root = root) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                setError(R.string.import_error_link, error.message)
            } finally {
                _uiState.value = _uiState.value.copy(loaded = true)
                initializationComplete.complete(Unit)
            }
        }
    }

    private suspend fun restoreJob(
        job: ImportJobSnapshot,
        root: AppLibraryRoot?,
        folders: List<FolderEntity>,
    ) {
        rememberJob(job.id)
        val chain = importUseCase.chain(job.id)
        if (chain.size > 1 || job.origin == ImportOrigin.COLLECTION || job.origin == ImportOrigin.UPDATE) {
            sessionId = coordinator.currentSession()
            updateFolder = if (job.origin == ImportOrigin.UPDATE) folders.firstOrNull {
                it.rootUri == job.targetDirectoryUri || it.storagePath == job.targetFolderName
            } else null
            updateJobIds = chain.map { it.id }
            updateJobIndices = chain.indices.toList()
            operationJobIndices = updateJobIndices
            val links = chain.map { item ->
                UpdateLinkState(item.link.orEmpty(), jobState = importUseCase.observe(item.id).firstOrNull(), sourceName = item.sourceName)
            }
            _uiState.update {
                it.copy(root = root,
                    mode = if (job.origin == ImportOrigin.UPDATE) ImportFormMode.UPDATE else ImportFormMode.COLLECTION,
                    folderDisplayName = (updateFolder?.storagePath ?: job.targetFolderName)
                        ?.let { path -> collectionDisplayPath(root?.displayName, path) },
                    folderName = job.targetFolderName.orEmpty(), sourceName = job.sourceName,
                    updateLinks = links)
            }
            updateJobIds.forEachIndexed { index, id -> observeUpdate(id, index) }
            return
        }
        val initialState = importUseCase.observe(job.id).firstOrNull()
        activeJobId = job.id
        folderNameAutoFilled = job.targetFolderName == null
        lastResolvedLink = job.link.takeIf { folderNameAutoFilled }
        val isSidecar = job.sourceName?.let { SupportedImportFormats.classify(it) == ImportFileKind.SIDECAR } ?: false
        val selectedFolderId = folders.firstOrNull {
            it.rootUri == job.destinationUri || it.displayName == job.targetFolderName
        }?.id
        _uiState.update {
            it.copy(root = root, link = job.link.orEmpty(), folderName = job.targetFolderName ?: job.sourceName.orEmpty(),
                sourceName = job.sourceName, isSidecar = isSidecar,
                selectedFolderId = if (isSidecar) selectedFolderId else null, jobState = initialState,
                isOfflineOperation = job.offlineTrackId != null)
        }
        observe(job.id)
    }

    fun openSharedCollection(links: List<String>) {
        if (links.isEmpty()) return
        val incomingId = ++incomingRequestId
        viewModelScope.launch {
            initializationComplete.await()
            if (incomingId != incomingRequestId) return@launch
            val session = coordinator.open()
            if (incomingId != incomingRequestId) return@launch
            if (session == null) {
                _busyEvents.emit(Unit)
                return@launch
            }
            sessionId = session
            val requestId = nextCollectionRequestId()
            collectionOpeningJob = coroutineContext[Job]
            openCollectionLinks(links, autoStart = false, requestId = requestId)
        }
    }

    fun onLinkChange(value: String) {
        if (!_uiState.value.canEdit) return
        val current = _uiState.value
        lastResolvedLink = null
        rememberJob(null)
        jobObserver?.cancel()
        jobObserver = null
        _uiState.value = current.copy(
            link = value,
            sourceName = null,
            preview = null,
            folderName = if (folderNameAutoFilled) "" else current.folderName,
            isSidecar = false,
            selectedFolderId = null,
            jobState = null,
            isOfflineOperation = false,
            errorRes = null,
            errorMessage = null,
        )
        nameLookupJob?.cancel()
        nameLookupJob = null
        if (value.isBlank()) return
        nameLookupJob = viewModelScope.launch {
            delay(NAME_LOOKUP_DELAY_MS)
            val input = value.trim()
            if (!tryOpenCollectionLink(input, autoStart = false)) resolveName(input)
        }
    }

    fun onLinkFocusLost() {
        if (!_uiState.value.canEdit) return
        val link = _uiState.value.link.trim()
        nameLookupJob?.cancel()
        nameLookupJob = null
        if (link.isBlank()) return
        nameLookupJob = viewModelScope.launch {
            if (!tryOpenCollectionLink(link, autoStart = false)) resolveName(link)
        }
    }

    fun onFolderNameChange(value: String) {
        if (!_uiState.value.canEdit) return
        folderNameAutoFilled = false
        _uiState.value = _uiState.value.copy(folderName = value)
    }

    fun onTargetFolderPicked(folderId: Long) {
        if (!_uiState.value.canEdit) return
        _uiState.value = _uiState.value.copy(selectedFolderId = folderId)
    }

    fun onRootPicked(uri: Uri) {
        viewModelScope.launch {
            val root = rootRepository.saveRoot(uri.toString(), FolderScanner.displayName(uri))
            _uiState.value = _uiState.value.copy(root = root, errorRes = null, errorMessage = null)
        }
    }

    fun start() {
        viewModelScope.launch {
            val session = coordinator.open()
            if (session == null) {
                _busyEvents.emit(Unit)
                return@launch
            }
            sessionId = session
            nextCollectionRequestId()
            startAccepted(session)
        }
    }

    private fun startAccepted(session: Long) {
        val state = _uiState.value
        val link = state.link.trim()
        if (link.isBlank()) {
            setError(R.string.import_error_link)
            return
        }
        if (state.root == null) {
            setError(R.string.import_error_root)
            return
        }
        if (isCollectionShareUrl(link)) {
            nameLookupJob?.cancel()
            nameLookupJob = null
            val links = CollectionShareLink.parse(link)
            val requestId = collectionRequestId
            collectionOpeningJob = viewModelScope.launch {
                if (coordinator.isCurrent(session)) {
                    openCollectionLinks(links, autoStart = true, requestId = requestId)
                }
            }
            return
        }
        val targetFolder = if (state.isSidecar) {
            state.folders.firstOrNull { it.id == state.selectedFolderId }
        } else null
        if (state.isSidecar && targetFolder == null) {
            setError(R.string.import_folder_select)
            return
        }
        nameLookupJob?.cancel()
        nameLookupJob = null
        jobObserver?.cancel()
        jobObserver = null
        activeJobId = null
        val folderName = state.folderName.ifBlank { state.sourceName.orEmpty() }
        _uiState.value = state.copy(
            jobState = null,
            isInspecting = false,
            isStarting = true,
            errorRes = null,
            errorMessage = null,
        )
        collectionStartJob = viewModelScope.launch {
            runCatching {
                coordinator.enqueue(
                    session,
                    listOf(
                        ImportRequest(
                            link = link,
                            targetFolderName = targetFolder?.displayName
                                ?: folderName.trim().ifBlank { null },
                            targetDirectoryUri = targetFolder?.rootUri,
                        ),
                    ),
                )
            }.onSuccess { ids ->
                coroutineContext.ensureActive()
                val jobId = ids?.singleOrNull()
                if (jobId == null || !coordinator.isCurrent(session)) {
                    _uiState.update { it.copy(isInspecting = false, isStarting = false) }
                    if (jobId == null) _busyEvents.tryEmit(Unit)
                    return@onSuccess
                }
                activeJobId = jobId
                rememberJob(jobId)
                _uiState.update { it.copy(isInspecting = false, isStarting = false, jobState = ImportJobState.Queued) }
                observe(jobId)
            }.onFailure { error ->
                if (error is CancellationException) throw error
                _uiState.update { it.copy(isInspecting = false, isStarting = false) }
                if (!coordinator.isCurrent(session)) return@onFailure
                setError(error.toErrorRes(), error.message)
            }
        }
    }

    fun addOnlineCollection() {
        val state = _uiState.value
        addOnlineCollection(state.link.trim(), state.folderName)
    }

    fun addOnlineCollectionFromSharedLink() {
        val links = _uiState.value.updateLinks
        if (links.isEmpty()) {
            setError(R.string.import_error_link)
            return
        }
        addOnlineCollections(links.map(UpdateLinkState::link), _uiState.value.folderName)
    }

    private fun addOnlineCollection(link: String, displayName: String) {
        if (link.isBlank()) {
            setError(R.string.import_error_link)
            return
        }
        addOnlineCollections(listOf(link), displayName)
    }

    private fun addOnlineCollections(links: List<String>, displayName: String) {
        collectionStartJob = viewModelScope.launch {
            val session = coordinator.open()
            if (session == null) {
                _busyEvents.emit(Unit)
                return@launch
            }
            sessionId = session
            enqueueOnline(links, displayName, session)
        }
    }

    private suspend fun enqueueOnline(links: List<String>, displayName: String, session: Long) {
        val state = _uiState.value
        val targetFolder = if (state.isSidecar) state.folders.firstOrNull { it.id == state.selectedFolderId } else null
        if (state.isSidecar && targetFolder == null) {
            setError(R.string.import_folder_select)
            return
        }
        _uiState.value = _uiState.value.copy(
            isInspecting = true,
            isStarting = true,
            errorRes = null,
            errorMessage = null,
        )
        runCatching {
            val origin = when (_uiState.value.mode) {
                ImportFormMode.NEW -> ImportOrigin.NEW
                ImportFormMode.COLLECTION -> ImportOrigin.COLLECTION
                ImportFormMode.UPDATE -> ImportOrigin.UPDATE
            }
            coordinator.enqueue(session, links.map {
                ImportRequest(
                    it,
                    targetFolder?.displayName ?: displayName.trim(),
                    targetDirectoryUri = targetFolder?.rootUri,
                    online = !state.isSidecar,
                    origin = origin,
                )
            })
        }.onSuccess { ids ->
            coroutineContext.ensureActive()
            if (!coordinator.isCurrent(session)) return@onSuccess
            if (ids == null) {
                _uiState.update { it.copy(isInspecting = false, isStarting = false) }
                _busyEvents.tryEmit(Unit)
            } else if (_uiState.value.isUpdateMode || _uiState.value.isCollectionMode) {
                trackEnqueuedJobs(ids, ids.indices.toList(), newOperation = true)
            } else {
                activeJobId = ids.singleOrNull()
                rememberJob(activeJobId)
                activeJobId?.let { id ->
                    _uiState.update { it.copy(isInspecting = false, isStarting = false, jobState = ImportJobState.Queued) }
                    observe(id)
                }
            }
        }.onFailure { error ->
            if (error is CancellationException) throw error
            if (coordinator.isCurrent(session)) {
                _uiState.update { it.copy(isInspecting = false, isStarting = false) }
                setError(error.toErrorRes(), error.message)
            }
        }
    }

    fun cancel() {
        if (_uiState.value.isStarting) {
            cancelPreparation()
            return
        }
        val jobId = activeJobId ?: return
        cancelJob(jobId)
    }

    fun resumeAll() {
        resume()
    }

    fun resume() {
        val previousId = updateJobIds.firstOrNull() ?: lastJobId ?: return
        collectionStartJob = viewModelScope.launch {
            val previous = importUseCase.chain(previousId)
            val pending = retryRequests(previous)
            if (pending == null) {
                setError(R.string.import_error_link)
                return@launch
            }
            val session = coordinator.open()
            if (session == null) {
                _busyEvents.emit(Unit)
                return@launch
            }
            sessionId = session
            _uiState.update { it.copy(isInspecting = true, isStarting = true, errorRes = null, errorMessage = null) }
            val indices = retryFormIndices(pending.map { it.first }, operationJobIndices)
            val requests = pending.map { it.second }
            try {
                val ids = coordinator.enqueue(session, requests)
                coroutineContext.ensureActive()
                if (ids == null) {
                    _uiState.update { it.copy(isInspecting = false, isStarting = false) }
                    _busyEvents.emit(Unit)
                } else if (_uiState.value.isCollectionMode || _uiState.value.isUpdateMode) {
                    trackEnqueuedJobs(ids, indices)
                } else {
                    activeJobId = ids.singleOrNull()
                    rememberJob(activeJobId)
                    _uiState.update { it.copy(isInspecting = false, isStarting = false, jobState = ImportJobState.Queued) }
                    activeJobId?.let(::observe)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _uiState.update { it.copy(isInspecting = false, isStarting = false) }
                setError(error.toErrorRes(), error.message)
            }
        }
    }

    fun startCollection() {
        val state = _uiState.value
        if (state.updateLinks.isEmpty() || state.updateLinks.any { it.link.isBlank() }) {
            setError(R.string.import_error_link)
            return
        }
        if (state.updateLinks.any { (it.preview?.supportedFileCount ?: 0) == 0 }) {
            setError(R.string.import_error_no_files)
            return
        }
        if (state.root == null) {
            setError(R.string.import_error_root)
            return
        }
        val folderName = state.folderName.trim()
        if (!state.isSidecar && folderName.isBlank()) {
            setError(R.string.import_error_name)
            return
        }
        val targetFolder = if (state.isSidecar) {
            state.folders.firstOrNull { it.id == state.selectedFolderId }
        } else null
        if (state.isSidecar && targetFolder == null) {
            setError(R.string.import_folder_select)
            return
        }
        updateObservers.forEach { it.cancel() }
        updateObservers = emptyList()
        updateJobIds = emptyList()
        updateJobIndices = emptyList()
        operationJobIndices = emptyList()
        _uiState.value = state.copy(
            isInspecting = true,
            isStarting = true,
            errorRes = null,
            errorMessage = null,
            updateLinks = state.updateLinks.map { it.copy(jobState = null) },
        )
        val requestId = collectionRequestId
        val session = sessionId
        collectionStartJob = viewModelScope.launch {
            val requests = state.updateLinks.map { item ->
                ImportRequest(item.link, folderName, targetFolder?.rootUri, origin = ImportOrigin.COLLECTION)
            }
            if (requestId != collectionRequestId || !coordinator.isCurrent(session)) return@launch
            runCatching { coordinator.enqueue(session, requests) }
                .onSuccess { ids ->
                    coroutineContext.ensureActive()
                    if (ids == null || !coordinator.isCurrent(session)) {
                        _uiState.update { it.copy(isInspecting = false, isStarting = false) }
                        return@onSuccess
                    }
                    trackEnqueuedJobs(ids, ids.indices.toList(), newOperation = true)
                }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    _uiState.update { it.copy(isInspecting = false, isStarting = false) }
                    if (coordinator.isCurrent(session)) setError(error.toErrorRes(), error.message)
                }
        }
    }

    private fun isCollectionShareUrl(value: String): Boolean =
        runCatching { CollectionShareLink.parse(value) }.isSuccess

    private suspend fun tryOpenCollectionLink(value: String, autoStart: Boolean): Boolean {
        val links = runCatching { CollectionShareLink.parse(value) }.getOrNull() ?: return false
        val session = coordinator.open()
        if (session == null) {
            _busyEvents.emit(Unit)
            return true
        }
        sessionId = session
        nameLookupJob = null
        val requestId = nextCollectionRequestId()
        collectionOpeningJob = coroutineContext[Job]
        openCollectionLinks(
            links = links,
            autoStart = autoStart,
            requestId = requestId,
        )
        return true
    }

    private suspend fun openCollectionLinks(
        links: List<String>,
        autoStart: Boolean,
        requestId: Long,
    ) {
        _uiState.value = _uiState.value.copy(
            isInspecting = true,
            isStarting = autoStart,
            errorRes = null,
            errorMessage = null,
        )
        val session = sessionId
        val supported = links.all { link ->
            val result = runCatching { importUseCase.resolveName(link) }
            coroutineContext.ensureActive()
            result.isSuccess && coordinator.isCurrent(session)
        }
        if (requestId != collectionRequestId || !coordinator.isCurrent(session)) return
        if (!supported) {
            _uiState.value = _uiState.value.copy(isInspecting = false, isStarting = false)
            setError(R.string.import_error_unsupported)
            return
        }
        _uiState.value = _uiState.value.copy(
            mode = ImportFormMode.COLLECTION,
            updateLinks = links.map(::UpdateLinkState),
            link = "",
            sourceName = null,
            preview = null,
            jobState = null,
            isSidecar = false,
            selectedFolderId = null,
            folderName = if (folderNameAutoFilled) "" else _uiState.value.folderName,
            errorRes = null,
            errorMessage = null,
        )
        folderNameAutoFilled = false
        updateFolder = null
        prepareCollection(autoStart = autoStart, requestId = requestId)
    }

    private fun prepareCollection(autoStart: Boolean, requestId: Long) {
        val session = sessionId
        val links = _uiState.value.updateLinks.map { it.link }
        _uiState.value = _uiState.value.copy(
            isInspecting = true,
            errorRes = null,
            errorMessage = null,
            updateLinks = _uiState.value.updateLinks.map { it.copy(preview = null, jobState = null) },
        )
        collectionPreparationJob = viewModelScope.launch {
            val inspected = links.map(::UpdateLinkState).toMutableList()
            var firstSourceName: String? = null
            var allSidecar = links.isNotEmpty()
            links.forEachIndexed { index, link ->
                val nameResult = runCatching { importUseCase.resolveName(link) }
                coroutineContext.ensureActive()
                if (requestId != collectionRequestId || !coordinator.isCurrent(session)) return@launch
                val resolved = nameResult.getOrNull()
                if (resolved == null) {
                    val error = nameResult.exceptionOrNull()
                    setError(error?.toErrorRes() ?: R.string.import_error_link, error?.message)
                } else {
                    if (index == 0) firstSourceName = resolved.name
                }
                val previewResult = runCatching { importUseCase.inspect(link) }
                coroutineContext.ensureActive()
                if (requestId != collectionRequestId || !coordinator.isCurrent(session)) return@launch
                val preview = previewResult.getOrNull()
                when {
                    preview == null -> {
                        val error = previewResult.exceptionOrNull()
                        setError(error?.toErrorRes() ?: R.string.import_error_link, error?.message)
                    }
                    preview.supportedFileCount == 0 -> setError(R.string.import_error_no_files)
                    !preview.isSidecarOnly -> allSidecar = false
                }
                if (index == 0 && firstSourceName == null) firstSourceName = preview?.sourceName
                inspected[index] = UpdateLinkState(link, preview = preview, sourceName = resolved?.name ?: preview?.sourceName)
                _uiState.value = _uiState.value.copy(updateLinks = inspected.toList())
            }
            if (requestId != collectionRequestId || !coordinator.isCurrent(session)) return@launch
            val current = _uiState.value
            folderNameAutoFilled = current.folderName.isBlank()
            _uiState.value = current.copy(
                isInspecting = false,
                isStarting = false,
                folderName = if (current.folderName.isBlank()) firstSourceName.orEmpty() else current.folderName,
                sourceName = firstSourceName,
                isSidecar = allSidecar,
                selectedFolderId = null,
            )
            if (autoStart && _uiState.value.errorRes == null) startCollection()
        }
    }

    private fun nextCollectionRequestId(): Long {
        collectionRequestId += 1
        rememberJob(null)
        nameLookupJob?.cancel()
        nameLookupJob = null
        collectionOpeningJob?.cancel()
        collectionOpeningJob = null
        collectionPreparationJob?.cancel()
        collectionPreparationJob = null
        collectionStartJob?.cancel()
        collectionStartJob = null
        jobObserver?.cancel()
        jobObserver = null
        activeJobId = null
        updateObservers.forEach { it.cancel() }
        updateObservers = emptyList()
        return collectionRequestId
    }

    fun cancelAll() {
        if (_uiState.value.isStarting) {
            cancelPreparation()
            return
        }
        val state = _uiState.value
        val jobId = updateJobIds.zip(updateJobIndices).firstOrNull { (_, index) ->
            state.updateLinks.getOrNull(index)?.jobState.isActive()
        }?.first ?: return
        cancelJob(jobId)
    }

    private fun cancelPreparation() {
        if (_uiState.value.isCancelling) return
        val tasks = listOfNotNull(collectionOpeningJob, collectionPreparationJob, collectionStartJob).distinct()
        _uiState.update { it.copy(isCancelling = true) }
        viewModelScope.launch {
            try {
                tasks.forEach { it.cancel() }
                tasks.forEach { it.join() }
            } finally {
                _uiState.update { it.copy(isInspecting = false, isStarting = false, isCancelling = false) }
            }
        }
    }

    private fun cancelJob(jobId: ImportJobId) {
        if (_uiState.value.isCancelling) return
        _uiState.update { it.copy(isCancelling = true) }
        viewModelScope.launch {
            try {
                coordinator.cancel(jobId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                setError(error.toErrorRes(), error.message)
            } finally {
                _uiState.update { it.copy(isCancelling = false) }
            }
        }
    }

    private fun startUpdate() {
        viewModelScope.launch {
            val session = coordinator.open()
            if (session == null) {
                _busyEvents.emit(Unit)
                return@launch
            }
            sessionId = session
            nextCollectionRequestId()
            startUpdateAccepted(session)
        }
    }

    private fun startUpdateAccepted(session: Long) {
        val folder = updateFolder ?: return
        if (folder.kind == FolderKind.HYBRID) {
            refreshOnlineCollection(folder, session)
            return
        }
        updateObservers.forEach { it.cancel() }
        updateObservers = emptyList()
        updateJobIds = emptyList()
        updateJobIndices = emptyList()
        operationJobIndices = emptyList()
        _uiState.value = _uiState.value.copy(
            isInspecting = true,
            isStarting = true,
            errorRes = null,
            errorMessage = null,
            updateLinks = _uiState.value.updateLinks.map { it.copy(preview = null, jobState = null) },
        )
        collectionStartJob = viewModelScope.launch {
            val links = _uiState.value.updateLinks.map { it.link }
            val requests = links.map { link ->
                ImportRequest(
                    link = link,
                    targetFolderName = folder.displayName,
                    targetDirectoryUri = folder.rootUri,
                    origin = ImportOrigin.UPDATE,
                )
            }
            if (requests.isEmpty()) {
                _uiState.update { it.copy(isInspecting = false, isStarting = false) }
                return@launch
            }
            runCatching { coordinator.enqueue(session, requests) }
                .onSuccess { ids ->
                    coroutineContext.ensureActive()
                    if (ids == null || !coordinator.isCurrent(session)) {
                        _uiState.update { it.copy(isInspecting = false, isStarting = false) }
                        return@onSuccess
                    }
                    trackEnqueuedJobs(ids, ids.indices.toList(), newOperation = true)
                }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    _uiState.update { it.copy(isInspecting = false, isStarting = false) }
                    if (coordinator.isCurrent(session)) setError(error.toErrorRes(), error.message)
                }
        }
    }

    private fun refreshOnlineCollection(folder: FolderEntity, session: Long) {
        collectionStartJob = viewModelScope.launch {
            enqueueOnline(folder.sourceLinks, folder.storagePath, session)
        }
    }

    private fun trackEnqueuedJobs(ids: List<ImportJobId>, indices: List<Int>, newOperation: Boolean = false) {
        require(ids.size == indices.size)
        updateObservers.forEach { it.cancel() }
        updateObservers = emptyList()
        updateJobIds = ids
        updateJobIndices = indices
        rememberJob(ids.firstOrNull())
        if (newOperation) operationJobIndices = indices
        _uiState.update { it.queued(indices.toSet()) }
        ids.forEachIndexed { index, id -> observeUpdate(id, indices[index]) }
    }

    private fun observeUpdate(jobId: ImportJobId, index: Int) {
        val session = sessionId
        updateObservers += viewModelScope.launch {
            importUseCase.observeDetails(jobId)
                .cancellable()
                .collect { details ->
                    if (!coordinator.isCurrent(session)) return@collect
                    val items = _uiState.value.updateLinks.toMutableList()
                    if (index in items.indices) items[index] = items[index].copy(
                        jobState = details.state,
                        sourceName = details.sourceName ?: items[index].sourceName,
                    )
                    _uiState.value = _uiState.value.copy(updateLinks = items)
                }
        }
    }

    private fun observe(jobId: ImportJobId) {
        jobObserver?.cancel()
        jobObserver = viewModelScope.launch {
            importUseCase.observe(jobId)
                .cancellable()
                .collect { state ->
                    _uiState.value = _uiState.value.copy(jobState = state)
                    if (state is ImportJobState.Completed || state is ImportJobState.CompletedWithErrors ||
                        state is ImportJobState.Cancelled ||
                        state is ImportJobState.Failed
                    ) {
                        activeJobId = null
                        jobObserver?.cancel()
                    }
                }
        }
    }

    private fun rememberJob(jobId: ImportJobId?) {
        lastJobId = jobId
        if (jobId == null) savedStateHandle.remove<String>(IMPORT_ARG_JOB_ID)
        else savedStateHandle[IMPORT_ARG_JOB_ID] = jobId.value
    }

    private suspend fun resolveName(link: String) {
        if (lastResolvedLink == link && _uiState.value.sourceName != null) return
        val result = runCatching { importUseCase.resolveName(link) }
        coroutineContext.ensureActive()
        val resolved = result.getOrNull()
        if (resolved == null || resolved.name.isBlank()) {
            val error = result.exceptionOrNull()
            if (error != null && error !is CancellationException) {
                setError(error.toErrorRes(), error.message)
            }
            return
        }
        if (_uiState.value.link.trim() != link) return
        lastResolvedLink = link
        val previewResult = runCatching { importUseCase.inspect(link) }
        coroutineContext.ensureActive()
        val preview = previewResult.getOrNull()
        val current = _uiState.value
        if (current.link.trim() != link || !current.canEdit) return
        if (preview == null) {
            val error = previewResult.exceptionOrNull()
            if (error != null && error !is CancellationException) {
                setError(error.toErrorRes(), error.message)
            }
            return
        }
        if (preview.supportedFileCount == 0) {
            setError(R.string.import_error_no_files)
            return
        }
        val shouldFill = current.folderName.isBlank() || folderNameAutoFilled
        _uiState.value = current.copy(
            sourceName = resolved.name,
            isSidecar = resolved.isSidecar || preview.isSidecarOnly,
            folderName = if (shouldFill) resolved.name else current.folderName,
            preview = preview,
            errorRes = null,
            errorMessage = null,
        )
        if (shouldFill) folderNameAutoFilled = true
    }

    private fun setError(errorRes: Int, message: String? = null) {
        _uiState.value = _uiState.value.copy(
            errorRes = errorRes,
            errorMessage = message,
        )
    }

    private fun Throwable.toErrorRes(): Int = when (this) {
        is PublicLinkException.UnsupportedLink -> R.string.import_error_unsupported
        is PublicLinkException.LinkNotFound,
        is PublicLinkException.LinkNotPublic,
        is PublicLinkException.AccessDenied,
        is PublicLinkException.RateLimited,
        is PublicLinkException.Network,
        is PublicLinkException.Protocol,
        is PublicLinkException.LimitExceeded,
        -> R.string.import_error_link

        is PublicLinkException.RootMissing -> R.string.import_error_root
        else -> R.string.import_error_link
    }
}
