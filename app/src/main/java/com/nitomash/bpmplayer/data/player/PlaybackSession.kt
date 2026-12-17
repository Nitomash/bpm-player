package com.nitomash.bpmplayer.data.player

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.datasource.cache.CacheWriter
import com.nitomash.bpmplayer.R
import com.nitomash.bpmplayer.data.music.MusicRepository
import com.nitomash.bpmplayer.data.music.PlaybackResource
import com.nitomash.bpmplayer.data.music.TrackContentResolver
import com.nitomash.bpmplayer.data.settings.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.random.Random

enum class PlaybackSourceState {
    RESOLVING,
    LOCAL,
    NETWORK,
    UNAVAILABLE,
}

@androidx.annotation.OptIn(UnstableApi::class)
@Singleton
class PlaybackSession @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val resumeStateStore: ResumeStateStore,
    private val musicRepository: MusicRepository,
    private val trackContentResolver: TrackContentResolver,
    private val playbackCache: PlaybackCache,
    private val cachedDurationReader: CachedDurationReader,
    private val generatedPlaylistStore: GeneratedPlaylistStore,
) {
    private var controller: MediaController? = null
    private var pendingAction: ((MediaController) -> Unit)? = null
    private var virtualPlayer: VirtualQueuePlayer? = null
    private var tickerJob: Job? = null
    private var gapJob: Job? = null
    private var startDelayJob: Job? = null
    private var shuffleJob: Job? = null
    private var mode: Mode = Mode.Empty
    private var previewSnapshot: QueueSnapshot? = null
    private var queue: PlaybackQueue = PlaybackQueue.Empty
    private var appliedLimits: PlaybackLimits? = null
    private var currentPlaylistName: String? = null
    private var appliedPlaylistMetadata: androidx.media3.common.MediaMetadata? = null
    private var lastNotifiedVirtualState: VirtualPlayerState? = null
    @Volatile
    private var stopOnTrackEnd = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val resumeWrites = Channel<ResumeWrite>(Channel.UNLIMITED)
    private var resumeLoaded = false
    private var lastResumeSaveMs = 0L
    private var startDelayEnabled = false
    private var startDelaySeconds = 10
    private var startDelayActive = false
    private var tempoAdjustmentEnabled = false
    private var tempoAdjustmentPosition = 0f
    private var transientTempoAdjustmentPosition: Float? = null
    private var tempoAdjustmentJob: Job? = null
    private var resourceResolveJob: Job? = null
    private var prefetchJob: Job? = null
    private var durationResolveJob: Job? = null
    private var playbackOperation = 0L
    private val persistedDurationTrackIds = mutableSetOf<Long>()
    private val nonSeekableRemoteTrackIds = mutableSetOf<Long>()
    private val fullyCachedTrackIds = mutableSetOf<Long>()
    private val fullCacheJobs = mutableMapOf<Long, Job>()
    private val fullCacheWriters = mutableMapOf<Long, CacheWriter>()
    private var currentRemoteUri: String? = null
    private var timelineSeekJob: Job? = null
    private val seekCoordinator = SeekCoordinator()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _hasUserStarted = MutableStateFlow(false)
    val hasUserStarted: StateFlow<Boolean> = _hasUserStarted.asStateFlow()

    private val _isRestoring = MutableStateFlow(false)
    val isRestoring: StateFlow<Boolean> = _isRestoring.asStateFlow()

    private val _isPreview = MutableStateFlow(false)
    val isPreview: StateFlow<Boolean> = _isPreview.asStateFlow()

    private val _previewTrackId = MutableStateFlow<Long?>(null)
    val previewTrackId: StateFlow<Long?> = _previewTrackId.asStateFlow()

    private val _currentTitle = MutableStateFlow<String?>(null)
    val currentTitle: StateFlow<String?> = _currentTitle.asStateFlow()

    private val _currentBpm = MutableStateFlow<Double?>(null)
    val currentBpm: StateFlow<Double?> = _currentBpm.asStateFlow()

    private val _currentTrackId = MutableStateFlow<Long?>(null)
    val currentTrackId: StateFlow<Long?> = _currentTrackId.asStateFlow()

    private val _playbackSourceState = MutableStateFlow<PlaybackSourceState?>(null)
    val playbackSourceState: StateFlow<PlaybackSourceState?> = _playbackSourceState.asStateFlow()

    private val _isSeekPending = MutableStateFlow(false)
    val isSeekPending: StateFlow<Boolean> = _isSeekPending.asStateFlow()

    private val _currentPlaylistId = MutableStateFlow<Long?>(null)
    val currentPlaylistId: StateFlow<Long?> = _currentPlaylistId.asStateFlow()

    private val _isGeneratedQueue = MutableStateFlow(false)
    val isGeneratedQueue: StateFlow<Boolean> = _isGeneratedQueue.asStateFlow()

    private val _currentNumber = MutableStateFlow(0)
    val currentNumber: StateFlow<Int> = _currentNumber.asStateFlow()

    private val _queueSize = MutableStateFlow(0)
    val queueSize: StateFlow<Int> = _queueSize.asStateFlow()

    private val _hasPrevious = MutableStateFlow(false)
    val hasPrevious: StateFlow<Boolean> = _hasPrevious.asStateFlow()

    private val _hasNext = MutableStateFlow(false)
    val hasNext: StateFlow<Boolean> = _hasNext.asStateFlow()

    private val _shuffleEnabled = MutableStateFlow(false)
    val shuffleEnabled: StateFlow<Boolean> = _shuffleEnabled.asStateFlow()

    private val _repeatMode = MutableStateFlow(Player.REPEAT_MODE_OFF)
    val repeatMode: StateFlow<Int> = _repeatMode.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _gapActive = MutableStateFlow(false)
    val gapActive: StateFlow<Boolean> = _gapActive.asStateFlow()

    private val _gapRemainingMs = MutableStateFlow<Long?>(null)
    val gapRemainingMs: StateFlow<Long?> = _gapRemainingMs.asStateFlow()

    private val _limits = MutableStateFlow(PlaybackLimits())

    init {
        scope.launch(Dispatchers.IO) { processResumeWrites() }
        scope.launch { restoreIfNeeded() }
        scope.launch {
            settingsRepository.observe().collect { settings ->
                onLimitsChanged(settings.toPlaybackLimits())
                startDelayEnabled = settings.playbackStartDelayEnabled
                startDelaySeconds = settings.playbackStartDelaySeconds
                tempoAdjustmentEnabled = settings.tempoAdjustmentEnabled
                tempoAdjustmentPosition = settings.tempoAdjustmentPosition
                applyTempoAdjustment()
            }
        }
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying && (startDelayActive || gapJob?.isActive == true)) {
                _isPlaying.value = true
                return
            }
            _isPlaying.value = isPlaying
            if (isPlaying) {
                startTicker()
            } else {
                stopTicker()
                refreshPosition()
                saveResumeState()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            restoreVolume()
            refreshPosition()
            saveResumeState()
            controller
                ?.takeIf { it.playbackState == Player.STATE_READY }
                ?.let(::applySeekIfReady)
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            refreshPosition()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_READY -> {
                    refreshPosition()
                    if (_playbackSourceState.value == PlaybackSourceState.RESOLVING) {
                        _playbackSourceState.value = if (queue.current?.uri?.startsWith("remote://") == true) {
                            PlaybackSourceState.NETWORK
                        } else {
                            PlaybackSourceState.LOCAL
                        }
                    }
                    val track = queue.current
                    if (
                        track != null &&
                        currentRemoteUri != null &&
                        controller?.isCurrentMediaItemSeekable == false
                    ) {
                        nonSeekableRemoteTrackIds += track.trackId
                        ensureFullyCached(track.trackId, currentRemoteUri.orEmpty())
                    }
                    applySeekIfReady(controller ?: return)
                }
                Player.STATE_ENDED -> finishSegment(SegmentEnd.EndOfMedia)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            cancelGap()
            cancelStartDelay()
            showPlaybackError()
        }
    }

    fun openQueue(
        items: List<PlayerTrack>,
        playlistId: Long? = null,
        startIndex: Int = 0,
        generated: Boolean = false,
        randomStart: Boolean = false,
        playlistName: String? = null,
    ) {
        if (items.isEmpty()) return
        val start = startIndex.coerceIn(0, items.lastIndex)

        cancelGap()
        cancelStartDelay()
        cancelSeek()
        val queueRequest = beginImmediateReplacement()
        mode = Mode.Playlist
        _hasUserStarted.value = true
        _isPreview.value = false
        _previewTrackId.value = null
        _currentPlaylistId.value = playlistId
        _isGeneratedQueue.value = generated
        currentPlaylistName = playlistName
        previewSnapshot = null
        pendingAction = null
        scope.launch {
            val settings = settingsRepository.current()
            if (queueRequest != playbackOperation) return@launch
            val shuffle = settings.shuffleEnabled
            _shuffleEnabled.value = shuffle
            _repeatMode.value = settings.repeatMode
            val actualStart = if (randomStart && shuffle) Random.nextInt(items.size) else start
            queue = PlaybackQueue(
                source = items.toList(),
                order = buildPlaybackOrder(items, actualStart, shuffle),
                index = if (shuffle) 0 else actualStart.coerceIn(0, items.lastIndex),
            )

            syncQueueMetadata()
            startPlayback {
                loadTrack(
                    queue.index,
                    play = false,
                    startAfterLoad = {
                        startPlaybackAfterDelay(
                            enabled = settings.playbackStartDelayEnabled,
                            seconds = settings.playbackStartDelaySeconds,
                        )
                    },
                )
            }
        }
    }

    private fun buildPlaybackOrder(items: List<PlayerTrack>, startIndex: Int, shuffle: Boolean): List<PlayerTrack> {
        if (items.isEmpty()) return emptyList()
        if (!shuffle) return items.toList()
        val safeIndex = startIndex.coerceIn(0, items.lastIndex)
        val current = items[safeIndex]
        val rest = items.filterIndexed { index, _ -> index != safeIndex }.shuffled()
        return listOf(current) + rest
    }

    fun clearPlaylistIdIf(playlistId: Long) {
        if (_currentPlaylistId.value == playlistId) {
            _currentPlaylistId.value = null
            currentPlaylistName = null
            updatePlaylistMetadata()
            notifyVirtualPlayer()
        }
    }

    fun setCurrentPlaylistId(playlistId: Long?, playlistName: String? = currentPlaylistName) {
        _currentPlaylistId.value = playlistId
        _isGeneratedQueue.value = playlistId == null
        currentPlaylistName = playlistName
        updatePlaylistMetadata()
        notifyVirtualPlayer()
    }

    fun setCurrentBpm(bpm: Double?) {
        _currentBpm.value = bpm
        applyTempoAdjustment()
    }

    fun updatePlaybackOrderBpm(trackId: Long, bpm: Double?) {
        queue = queue.copy(
            source = queue.source.map { if (it.trackId == trackId) it.copy(bpm = bpm) else it },
            order = queue.order.map { if (it.trackId == trackId) it.copy(bpm = bpm) else it },
        )
        if (_currentTrackId.value == trackId) {
            _currentBpm.value = bpm
            applyTempoAdjustment()
        }
    }

    fun setTempoAdjustmentEnabled(enabled: Boolean) {
        tempoAdjustmentEnabled = enabled
        if (!enabled) transientTempoAdjustmentPosition = null
        applyTempoAdjustment()
    }

    fun previewTempoAdjustmentPosition(position: Float) {
        transientTempoAdjustmentPosition = TempoAdjustment.normalizedPosition(position)
        scheduleTempoAdjustment()
    }

    fun setTempoAdjustmentPosition(position: Float) {
        transientTempoAdjustmentPosition = null
        tempoAdjustmentPosition = TempoAdjustment.normalizedPosition(position)
        tempoAdjustmentJob?.cancel()
        tempoAdjustmentJob = null
        applyTempoAdjustment()
    }

    fun previewTrack(track: PlayerTrack) {

        cancelGap()
        cancelStartDelay()
        cancelSeek()
        val previewRequest = beginImmediateReplacement()
        val snapshot = if (mode == Mode.Preview) previewSnapshot else captureQueue()
        previewSnapshot = snapshot
        mode = Mode.Preview
        _isPreview.value = true
        _previewTrackId.value = track.trackId
        _currentTrackId.value = track.trackId
        _currentTitle.value = track.title
        _currentBpm.value = track.bpm
        notifyVirtualPlayer()
        startPlayback { player -> startPreview(player, track, previewRequest) }
    }

    fun endPreview() {
        if (mode != Mode.Preview) return
        restoreQueue()
    }

    fun stopPreviewOnFocusLoss() {
        endPreview()
    }

    fun setStopOnTrackEnd(enabled: Boolean) {
        stopOnTrackEnd = enabled
    }

    private fun captureQueue(): QueueSnapshot? {
        if (queue.size == 0) return null
        val player = controller
        val positionMs = when {
            player == null -> _positionMs.value
            isAtTrackEnd(player) -> 0L
            else -> player.currentPosition
        }
        return QueueSnapshot(
            index = queue.index,
            positionMs = positionMs,
            wasPlaying = player?.isPlaying == true,
        )
    }

    private fun startPreview(
        player: MediaController,
        track: PlayerTrack,
        request: Long = playbackOperation,
    ) {
        if (request != playbackOperation) return
        _playbackSourceState.value = PlaybackSourceState.RESOLVING
        resourceResolveJob = scope.launch {
            when (val resource = resolvePlayback(track.trackId)) {
                is PlaybackResource.Uri -> {
                    if (
                        request != playbackOperation ||
                        mode != Mode.Preview ||
                        _previewTrackId.value != track.trackId
                    ) {
                        return@launch
                    }
                    player.setMediaItems(listOf(buildMediaItem(track, resource.value)), 0, 0L)
                    _playbackSourceState.value = if (resource.isRemote) {
                        PlaybackSourceState.NETWORK
                    } else {
                        PlaybackSourceState.LOCAL
                    }
                    player.prepare()
                    applyTempoAdjustment()
                    player.play()
                    resolveDurationIfUnknown(track, resource)
                }

                PlaybackResource.Missing -> {
                    _playbackSourceState.value = PlaybackSourceState.UNAVAILABLE
                    Log.w(TAG, "preview source missing: ${track.trackId}")
                    showPlaybackError()
                }
                null -> Unit
            }
        }
    }

    private fun restoreQueue() {
        val snapshot = previewSnapshot
        previewSnapshot = null
        _isPreview.value = false
        _previewTrackId.value = null
        pendingAction = null
        cancelGap()
        val player = controller
        if (snapshot == null) {

            mode = Mode.Empty
            queue = PlaybackQueue.Empty
            _isGeneratedQueue.value = false
            currentPlaylistName = null
            _currentBpm.value = null
            _currentTrackId.value = null
            _playbackSourceState.value = null
            _currentTitle.value = null
            _currentNumber.value = 0
            _queueSize.value = 0
            _hasPrevious.value = false
            _hasNext.value = false
            _positionMs.value = 0L
            _durationMs.value = 0L
            player?.pause()
            updatePlaylistMetadata()
            notifyVirtualPlayer()
            return
        }

        mode = Mode.Playlist
        notifyVirtualPlayer()
        loadTrack(snapshot.index, play = snapshot.wasPlaying, positionMs = snapshot.positionMs)
    }

    private fun startPlayback(
        foreground: Boolean = true,
        action: (MediaController) -> Unit,
    ) {
        if (foreground) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, PlaybackService::class.java),
            )
        }
        val current = controller
        if (current != null) {
            action(current)
            pendingAction = null
        } else {
            pendingAction = action
            connect()
        }
    }

    private fun beginImmediateReplacement(): Long {
        val request = invalidatePendingPlaybackWork()
        controller?.pause()
        currentRemoteUri = null
        return request
    }

    private fun invalidatePendingPlaybackWork(): Long {
        playbackOperation += 1L
        resourceResolveJob?.cancel()
        resourceResolveJob = null
        prefetchJob?.cancel()
        prefetchJob = null
        return playbackOperation
    }

    private fun connect() {
        if (controller != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener(
            {
                runCatching {
                    val built = future.get()
                    built.addListener(listener)
                    controller = built

                    pendingAction?.let { action ->
                        action(built)
                        pendingAction = null
                    }
                    updateNavigation()
                    applyTempoAdjustment()
                    if (built.isPlaying) startTicker()
                }.onFailure { e ->
                    Log.e(TAG, "controller build failed", e)
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    private suspend fun restoreIfNeeded() {
        val state = runCatching { resumeStateStore.load() }
            .onFailure { Log.w(TAG, "cannot load resume state", it) }
            .getOrNull()
        resumeLoaded = true
        if (_hasUserStarted.value) {

            return
        }
        if (state == null) return
        _isRestoring.value = true
        try {
            val entities = state.trackIds.mapNotNull { id -> musicRepository.getById(id) }
            if (entities.isEmpty()) {

                clearResumeState()
                return
            }
            val tracks = entities.map { it.toPlayerTrack() }
            val settings = settingsRepository.current()
            val shuffle = settings.shuffleEnabled
            val safeIndex = state.trackIds.indexOf(state.currentTrackId).coerceAtLeast(0).coerceAtMost(tracks.lastIndex)
            mode = Mode.Playlist
            _isPreview.value = false
            _previewTrackId.value = null
            _currentPlaylistId.value = state.playlistId
            _isGeneratedQueue.value = state.playlistId == null
            currentPlaylistName = state.name
            if (state.playlistId == null) {
                generatedPlaylistStore.put(
                    GeneratedPlaylist(
                        name = state.name ?: context.getString(R.string.generated_playlist_default_name),
                        tracks = entities,
                    ),
                )
            }
            previewSnapshot = null
            pendingAction = null
            cancelGap()
            _shuffleEnabled.value = shuffle
            _repeatMode.value = settings.repeatMode
            queue = PlaybackQueue(
                source = tracks,
                order = buildPlaybackOrder(tracks, safeIndex, shuffle),
                index = if (shuffle) 0 else safeIndex,
            )
            syncQueueMetadata()
            _positionMs.value = state.positionMs
            startPlayback(foreground = false) {
                loadTrack(queue.index, play = false, positionMs = state.positionMs)
            }
        } finally {
            _isRestoring.value = false
        }
    }

    fun saveResumeState() {
        if (!resumeLoaded || mode == Mode.Preview) return
        val ids = queue.source.map { it.trackId }
        if (ids.isEmpty()) return
        val playlistId = _currentPlaylistId.value
        val name = if (playlistId == null) generatedPlaylistStore.current.value?.name else null
        resumeWrites.trySend(
            ResumeWrite.Save(
                ResumeState(
                    playlistId = playlistId,
                    trackIds = ids,
                    currentTrackId = _currentTrackId.value,
                    positionMs = _positionMs.value,
                    name = name,
                ),
            ),
        )
    }

    private fun clearResumeState() {
        resumeWrites.trySend(ResumeWrite.Clear)
    }

    private suspend fun processResumeWrites() {
        for (write in resumeWrites) {
            runCatching {
                when (write) {
                    ResumeWrite.Clear -> resumeStateStore.clear()
                    is ResumeWrite.Save -> resumeStateStore.save(write.state)
                }
            }.onFailure { Log.w(TAG, "cannot write resume state", it) }
        }
    }

    private sealed interface ResumeWrite {
        data object Clear : ResumeWrite
        data class Save(val state: ResumeState) : ResumeWrite
    }

    private fun onLimitsChanged(limits: PlaybackLimits) {
        val previous = appliedLimits
        if (previous == limits) return
        appliedLimits = limits
        _limits.value = limits

        if (previous != null) {
            restartCurrentTrack()
        }
    }

    private fun restartCurrentTrack() {
        val current = controller ?: return
        if (current.mediaItemCount == 0 || current.playbackState == Player.STATE_IDLE) return

        cancelGap()
        cancelStartDelay()
        current.pause()
        current.seekTo(0L)
        _positionMs.value = 0L
    }

    private fun finishSegment(cause: SegmentEnd) {
        val player = controller ?: return
        if (mode == Mode.Preview) {

            player.pause()
            player.seekTo(0L)
            _positionMs.value = 0L
            return
        }
        if (mode != Mode.Playlist) return
        if (stopOnTrackEnd) {

            player.pause()
            player.seekTo(0L)
            _positionMs.value = 0L
            return
        }
        if (queue.size == 0) return
        val advance = queue.advance(repeatModeValue())
        val pause = shouldPauseAfterSegment(
            limits = _limits.value,
            isPlaylistMode = true,
            stopOnTrackEnd = false,
            hasNextTarget = advance != QueueAdvance.EndOfQueue,
        )

        when (advance) {
            is QueueAdvance.To -> {
                loadTrack(advance.index, play = !pause)
                if (pause) startGap()
            }
            QueueAdvance.RestartQueue -> {
                restartQueue(play = !pause)
                if (pause) startGap()
            }
            QueueAdvance.EndOfQueue -> {
                loadTrack(queue.index, play = false)
                clearTemporaryCache()
            }
        }
    }

    private fun startGap() {
        val gapMs = _limits.value.gapSeconds.toLong() * 1000L
        if (gapMs <= 0L) return

        controller?.pause()
        _gapActive.value = true
        _isPlaying.value = true
        gapJob?.cancel()
        gapJob = scope.launch {
            val endsAtMs = SystemClock.elapsedRealtime() + gapMs
            while (isActive) {
                val remainingMs = (endsAtMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                _gapRemainingMs.value = remainingMs
                if (remainingMs == 0L) break
                delay(minOf(GAP_COUNTDOWN_UPDATE_INTERVAL_MS, remainingMs))
            }
            if (!isActive) return@launch
            _gapActive.value = false
            _gapRemainingMs.value = null
            gapJob = null
            controller?.play()
        }
    }

    private fun cancelGap() {
        gapJob?.cancel()
        gapJob = null
        _gapActive.value = false
        _gapRemainingMs.value = null
        restoreVolume()
    }

    private fun startPlaybackAfterDelay(
        enabled: Boolean = startDelayEnabled,
        seconds: Int = startDelaySeconds,
    ) {
        if (!enabled || seconds <= 0) {
            controller?.play()
            return
        }
        val delayMs = seconds.toLong() * SECOND_MS

        controller?.pause()
        startDelayJob?.cancel()
        startDelayActive = true
        _isPlaying.value = true
        startDelayJob = scope.launch {
            val endsAtMs = SystemClock.elapsedRealtime() + delayMs
            while (isActive) {
                val remainingMs = (endsAtMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                _gapRemainingMs.value = remainingMs
                if (remainingMs == 0L) break
                delay(minOf(GAP_COUNTDOWN_UPDATE_INTERVAL_MS, remainingMs))
            }
            if (!isActive) return@launch
            startDelayActive = false
            startDelayJob = null
            _gapRemainingMs.value = null
            controller?.play()
        }
    }

    private fun cancelStartDelay() {
        val wasActive = startDelayActive
        startDelayJob?.cancel()
        startDelayJob = null
        startDelayActive = false
        if (wasActive) {
            _gapRemainingMs.value = null
            _isPlaying.value = false
        }
    }

    fun pause() {
        cancelGap()
        cancelStartDelay()
        cancelSeek()
        controller?.pause()
    }

    fun togglePlayback() {
        if (queue.size == 0 && mode != Mode.Preview) return
        _hasUserStarted.value = true
        if (startDelayActive) {
            cancelStartDelay()
            return
        }
        if (gapJob?.isActive == true) {
            cancelGap()
            _isPlaying.value = false
            controller?.pause()
            return
        }
        val current = controller
        if (current == null) {
            if (mode == Mode.Preview) return
            startPlayback {
                loadTrack(
                    queue.index,
                    play = false,
                    positionMs = _positionMs.value,
                    startAfterLoad = { startPlaybackAfterDelay() },
                )
            }
            return
        }
        cancelGap()
        when {
            current.isPlaying -> {
                cancelSeek()
                current.pause()
            }
            current.playbackState == Player.STATE_ENDED -> {
                if (mode == Mode.Preview) {
                    val track = queue.current?.takeIf { _previewTrackId.value == it.trackId }
                    if (track != null) {
                        startPreview(current, track)
                    } else {
                        current.seekTo(0L)
                        current.play()
                    }
                } else {
                loadTrack(
                    queue.index,
                    play = false,
                    startAfterLoad = { startPlaybackAfterDelay() },
                )
                }
            }
            else -> startPlaybackAfterDelay()
        }
    }

    fun togglePreviewPlayback(track: PlayerTrack) {
        val current = controller
        if (current != null) {
            val targetId = if (_isPreview.value) _previewTrackId.value else _currentTrackId.value
            val isSameTrack = current.mediaItemCount > 0 && targetId == track.trackId
            if (isSameTrack) {
                cancelGap()
                when {
                    current.playbackState == Player.STATE_ENDED -> {
                        if (mode == Mode.Preview) startPreview(current, track) else current.seekTo(0L).also { current.play() }
                    }
                    isAtTrackEnd(current) -> previewTrack(track)
                    current.isPlaying -> current.pause()
                    else -> current.play()
                }
                return
            }
        }
        previewTrack(track)
    }

    private fun isAtTrackEnd(player: MediaController): Boolean {
        val duration = player.duration
        return duration > 0L && player.currentPosition >= duration - TRACK_END_TOLERANCE_MS
    }

    fun next() {
        if (queue.size == 0) return
        cancelSeek()
        leavePreview()
        _hasUserStarted.value = true
        val play = isPlayIntentActive()
        cancelGap()
        cancelStartDelay()
        val q = queue
        when {
            q.index < q.order.lastIndex -> loadTrack(q.index + 1, play)
            repeatModeValue() != RepeatMode.OFF -> restartQueue(play)
        }
    }

    fun previous() {
        if (queue.size == 0) return
        cancelSeek()
        leavePreview()
        _hasUserStarted.value = true
        val play = isPlayIntentActive()
        cancelGap()
        cancelStartDelay()
        val q = queue
        when {
            q.index > 0 -> loadTrack(q.index - 1, play)
            repeatModeValue() != RepeatMode.OFF -> loadTrack(q.order.lastIndex, play)
        }
    }

    private fun loadTrack(
        index: Int,
        play: Boolean,
        positionMs: Long = 0L,
        preserveSeek: Boolean = false,
        keepCurrentAudioUntilReady: Boolean = false,
        startAfterLoad: (() -> Unit)? = null,
    ) {
        val track = queue.order.getOrNull(index) ?: return
        val request = invalidatePendingPlaybackWork()
        if (!preserveSeek) cancelSeek()
        val player = controller
        if (!keepCurrentAudioUntilReady) player?.pause()
        queue = queue.moveTo(index)
        retainTemporaryCache()
        syncQueueMetadata()
        applyTempoAdjustment()
        val startPositionMs = positionMs.coerceAtLeast(0L)
        _positionMs.value = startPositionMs
        _durationMs.value = track.durationMs.coerceAtLeast(0L)
        val activeController = player ?: return
        currentRemoteUri = null
        _playbackSourceState.value = PlaybackSourceState.RESOLVING
        resourceResolveJob = scope.launch {
            when (val resource = resolvePlayback(track.trackId)) {
                is PlaybackResource.Uri -> {
                    if (
                        request != playbackOperation ||
                        mode != Mode.Playlist ||
                        queue.current?.trackId != track.trackId ||
                        controller !== activeController
                    ) {
                        return@launch
                    }
                    val activePlayer = activeController
                    currentRemoteUri = resource.value.takeIf { resource.isRemote }
                    activePlayer.setMediaItems(listOf(buildMediaItem(track, resource.value)), 0, startPositionMs)
                    _playbackSourceState.value = resolvedSourceState()
                    activePlayer.prepare()
                    if (play) activePlayer.play() else startAfterLoad?.invoke()
                    resolveDurationIfUnknown(track, resource)
                    prefetchNextRemoteTrack(request)
                }

                PlaybackResource.Missing -> {
                    _playbackSourceState.value = PlaybackSourceState.UNAVAILABLE
                    Log.w(TAG, "playback source missing: ${track.trackId}")
                    showPlaybackError()
                }
                null -> Unit
            }
        }
    }

    private fun resolveDurationIfUnknown(track: PlayerTrack, resource: PlaybackResource.Uri) {
        if (!resource.isRemote || track.durationMs > 0L || persistedDurationTrackIds.contains(track.trackId)) return
        durationResolveJob?.cancel()
        durationResolveJob = scope.launch {
            val durationMs = withContext(Dispatchers.IO) {
                runCatching {
                    MediaMetadataRetriever().run {
                        try {
                            setDataSource(resource.value, emptyMap())
                            extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        } finally {
                            release()
                        }
                    }
                }.getOrDefault(0L)
            }
            if (durationMs <= 0L) return@launch
            persistedDurationTrackIds += track.trackId
            musicRepository.updateDurationIfUnknown(track.trackId, durationMs)
            if (mode == Mode.Playlist && queue.current?.trackId == track.trackId) {
                _durationMs.value = durationMs
            }
        }
    }

    private fun ensureFullyCached(
        trackId: Long,
        uri: String,
        request: Long = playbackOperation,
    ) {
        if (trackId in fullyCachedTrackIds || fullCacheJobs[trackId]?.isActive == true) {
            return
        }
        val writer = playbackCache.newFullCacheWriter(uri, playbackCache.cacheKey(trackId))
        fullCacheWriters[trackId] = writer
        fullCacheJobs[trackId] = scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { writer.cache() }
            }
            val completed = result.isSuccess
            fullCacheWriters.remove(trackId)
            fullCacheJobs.remove(trackId)
            if (!completed) return@launch
            fullyCachedTrackIds += trackId
            scope.launch { prepareCachedDuration(trackId, request) }
            when (val action = seekCoordinator.onCacheReady(trackId)) {
                is SeekCoordinator.Action.Reload -> {
                    _isSeekPending.value = false
                    if (
                        request == playbackOperation &&
                        queue.current?.trackId == trackId &&
                        mode == Mode.Playlist
                    ) {
                        loadTrack(
                            queue.index,
                            play = controller?.isPlaying == true,
                            positionMs = action.request.positionMs(_durationMs.value),
                            preserveSeek = true,
                            keepCurrentAudioUntilReady = true,
                        )
                    }
                }
                else -> Unit
            }
        }
    }

    private fun applySeekIfReady(player: Player) {
        val track = queue.current ?: return
        if (player.currentMediaItem?.mediaId != track.trackId.toString()) return
        when (
            val action = seekCoordinator.onMediaReady(
                track.trackId,
                seekable = currentRemoteUri == null || player.isCurrentMediaItemSeekable,
            )
        ) {
            is SeekCoordinator.Action.Apply -> {
                _isSeekPending.value = false
                player.seekTo(action.request.positionMs(_durationMs.value))
            }
            is SeekCoordinator.Action.Cache -> {
                _isSeekPending.value = true
                ensureFullyCached(track.trackId, currentRemoteUri.orEmpty())
            }
            else -> Unit
        }
    }

    private fun cancelSeek() {
        timelineSeekJob?.cancel()
        timelineSeekJob = null
        seekCoordinator.cancel()
        _isSeekPending.value = false
    }

    private fun resolvedSourceState(): PlaybackSourceState =
        if (currentRemoteUri != null) PlaybackSourceState.NETWORK else PlaybackSourceState.LOCAL

    private fun retainTemporaryCache() {
        val currentTrackId = queue.current?.trackId
        val nextTrackId = queue.order.getOrNull(queue.index + 1)?.trackId
        val retained = setOfNotNull(currentTrackId, nextTrackId)
        (fullyCachedTrackIds - retained).forEach { trackId ->
            playbackCache.remove(trackId)
            fullyCachedTrackIds -= trackId
        }
        fullCacheJobs.keys.filter { it !in retained }.toList().forEach { trackId ->
            fullCacheWriters.remove(trackId)?.cancel()
            fullCacheJobs.remove(trackId)?.cancel()
            playbackCache.remove(trackId)
        }
    }

    private fun clearTemporaryCache() {
        fullyCachedTrackIds.toList().forEach { trackId ->
            playbackCache.remove(trackId)
            fullyCachedTrackIds -= trackId
        }
        fullCacheJobs.keys.toList().forEach { trackId ->
            fullCacheWriters.remove(trackId)?.cancel()
            fullCacheJobs.remove(trackId)?.cancel()
            playbackCache.remove(trackId)
        }
    }

    private fun prefetchNextRemoteTrack(request: Long = playbackOperation) {
        if (mode != Mode.Playlist) {
            return
        }
        val nextIndex = when {
            queue.index < queue.order.lastIndex -> queue.index + 1
            repeatModeValue() != RepeatMode.OFF -> 0
            else -> {
                return
            }
        }
        val nextTrack = queue.order.getOrNull(nextIndex) ?: return
        prefetchJob = scope.launch {
            when (val resource = resolvePlayback(nextTrack.trackId, notifyError = false)) {
                is PlaybackResource.Uri -> {
                    if (request != playbackOperation) {
                        return@launch
                    }
                    val currentNextIndex = when {
                        queue.index < queue.order.lastIndex -> queue.index + 1
                        repeatModeValue() != RepeatMode.OFF -> 0
                        else -> return@launch
                    }
                    if (mode != Mode.Playlist || queue.order.getOrNull(currentNextIndex)?.trackId != nextTrack.trackId) {
                        return@launch
                    }
                    if (resource.isRemote) {
                        if (nextTrack.trackId in nonSeekableRemoteTrackIds) {
                            ensureFullyCached(nextTrack.trackId, resource.value, request)
                        } else {
                            runCatching {
                                playbackCache.prefetch(resource.value, playbackCache.cacheKey(nextTrack.trackId))
                            }.onSuccess {
                                prepareCachedDuration(nextTrack.trackId, request)
                            }.onFailure {
                                Log.w(TAG, "next track prefetch failed: ${nextTrack.trackId}", it)
                            }
                        }
                    }
                }

                PlaybackResource.Missing -> Unit
                null -> Unit
            }
        }
    }

    private suspend fun resolvePlayback(trackId: Long, notifyError: Boolean = true): PlaybackResource? = try {
        withContext(Dispatchers.IO) { trackContentResolver.resolvePlayback(trackId) }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "playback source resolution failed", error)
        if (notifyError) showPlaybackError()
        null
    }

    private fun showPlaybackError() {
        _playbackSourceState.value = PlaybackSourceState.UNAVAILABLE
        _isPlaying.value = false
        Toast.makeText(context, R.string.playback_error, Toast.LENGTH_LONG).show()
    }

    private suspend fun prepareCachedDuration(trackId: Long, request: Long) {
        fun isRelevant(): Boolean {
            if (request != playbackOperation || mode != Mode.Playlist) return false
            val nextIndex = if (queue.index < queue.order.lastIndex) queue.index + 1
            else if (repeatModeValue() != RepeatMode.OFF) 0 else -1
            return queue.current?.trackId == trackId || queue.order.getOrNull(nextIndex)?.trackId == trackId
        }
        if (!isRelevant()) return
        val track = queue.order.firstOrNull { it.trackId == trackId } ?: return
        if (track.durationMs > 0L) return
        val duration = cachedDurationReader.read(trackId)

        if (duration == null || !isRelevant()) return
        musicRepository.updateDurationIfUnknown(trackId, duration)
        val savedDuration = musicRepository.getById(trackId)?.durationMs?.takeIf { it > 0L } ?: return
        if (!isRelevant()) return
        queue = queue.withDurationIfUnknown(trackId, savedDuration)
        if (queue.current?.trackId == trackId && _durationMs.value <= 0L) {
            _durationMs.value = savedDuration
        }
    }

    private fun restartQueue(play: Boolean) {
        val q = queue
        if (q.size == 0) return
        val order = if (_shuffleEnabled.value) reshuffled(q) else q.source.toList()
        queue = q.copy(order = order, index = 0)
        loadTrack(0, play)
    }

    private fun reshuffled(q: PlaybackQueue): List<PlayerTrack> {
        val previousId = q.order.lastOrNull()?.trackId
        var order = q.source.shuffled()
        var attempts = 0
        while (order.size > 1 && previousId != null && order.first().trackId == previousId && attempts < 10) {
            order = q.source.shuffled()
            attempts++
        }
        return order
    }

    fun toggleShuffle() {
        setShuffleEnabled(!_shuffleEnabled.value)
    }

    fun setShuffleEnabled(enabled: Boolean) {
        if (_shuffleEnabled.value == enabled) return
        _shuffleEnabled.value = enabled
        prefetchJob?.cancel()
        notifyVirtualPlayer()
        shuffleJob?.cancel()
        shuffleJob = scope.launch {
            val q = queue
            val curTrack = q.current
            val newOrder = withContext(Dispatchers.Default) {
                if (q.size == 0) {
                    emptyList()
                } else if (enabled) {
                    val rest = q.source.filter { it.trackId != curTrack?.trackId }.shuffled()
                    if (curTrack != null) listOf(curTrack) + rest else q.source.shuffled()
                } else {
                    q.source.toList()
                }
            }
            if (enabled != _shuffleEnabled.value) return@launch
            withContext(Dispatchers.Main) {
                if (enabled != _shuffleEnabled.value) return@withContext
                val newIndex = if (enabled) {
                    0
                } else {
                    newOrder.indexOfFirst { it.trackId == curTrack?.trackId }.coerceAtLeast(0)
                }
                val knownDurations = queue.source.filter { it.durationMs > 0L }.associate { it.trackId to it.durationMs }
                fun PlayerTrack.withKnownDuration(): PlayerTrack =
                    if (durationMs > 0L) this else knownDurations[trackId]?.let { copy(durationMs = it) } ?: this
                queue = q.copy(
                    source = q.source.map { it.withKnownDuration() },
                    order = newOrder.map { it.withKnownDuration() },
                    index = newIndex.coerceIn(0, newOrder.lastIndex.coerceAtLeast(0)),
                )
                if (previewSnapshot != null) {
                    previewSnapshot = previewSnapshot?.copy(index = queue.index)
                }
                if (mode == Mode.Preview) {
                    _queueSize.value = queue.size
                    syncNavigationFlags()
                } else {
                    syncQueueMetadata()
                    prefetchNextRemoteTrack()
                }
                settingsRepository.update { it.copy(shuffleEnabled = enabled) }
            }
        }
    }

    fun cycleRepeat() {
        val newMode = when (_repeatMode.value) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        setRepeatMode(newMode)
    }

    fun setRepeatMode(mode: Int) {
        if (_repeatMode.value == mode) return
        _repeatMode.value = mode
        prefetchJob?.cancel()
        syncNavigationFlags()
        if (mode != Player.REPEAT_MODE_ONE) prefetchNextRemoteTrack()
        scope.launch { settingsRepository.update { it.copy(repeatMode = mode) } }
    }

    fun seekTo(positionMs: Long) {
        cancelSeek()
        seekToInternal(positionMs)
    }

    private fun seekToInternal(positionMs: Long) {
        val player = seekablePlayer() ?: return
        if (controller?.isPlayingAd == true) return
        val wasGapActive = _gapActive.value
        cancelGap()
        player.seekTo(positionMs)
        if (wasGapActive) player.play()
    }

    fun seekToFraction(fraction: Float) {
        val track = queue.current ?: return
        val targetFraction = fraction.coerceIn(0f, 1f)
        val player = seekablePlayer() ?: return
        val request = seekCoordinator.request(track.trackId, targetFraction)
        timelineSeekJob?.cancel()
        timelineSeekJob = scope.launch {
            delay(TIMELINE_SEEK_DEBOUNCE_MS)
            timelineSeekJob = null
            if (seekCoordinator.dispatch() != request) return@launch
            if (player.currentMediaItem?.mediaId == track.trackId.toString() && player.playbackState == Player.STATE_READY) {
                applySeekIfReady(player)
            }
        }
    }

    fun skipForward() {
        val state = seekablePlayer() ?: return
        val duration = state.duration.takeIf { it > 0L } ?: _durationMs.value
        if (duration <= 0L) return
        val target = state.currentPosition + SKIP_FORWARD_STEP_MS
        if (target >= duration) {
            if (_isPreview.value) {
                state.pause()
                state.seekTo(0L)
                _positionMs.value = 0L
            } else {
                seekTo(duration)
                state.pause()
            }
            return
        }
        seekTo(target)
    }

    fun skipBack() {
        val state = seekablePlayer() ?: return
        val target = (state.currentPosition - SKIP_FORWARD_STEP_MS).coerceAtLeast(0L)
        seekTo(target)
    }

    private fun seekablePlayer(): Player? =
        virtualPlayer?.wrappedPlayer ?: controller

    fun seekToDefaultPosition() {
        seekTo(0L)
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                refreshPosition()
                enforceClipLimit()
                val fading = applyClipFade()
                saveResumeStateIfDue()
                delay(if (fading) FADE_STEP_MS else TICKER_INTERVAL_MS)
            }
        }
    }

    private fun saveResumeStateIfDue() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastResumeSaveMs < RESUME_SAVE_INTERVAL_MS) return
        lastResumeSaveMs = now
        saveResumeState()
    }

    private fun applyClipFade(): Boolean {
        val current = controller ?: return false
        val volume = clipFadeVolume(
            limits = _limits.value,
            positionMs = current.currentPosition,
            durationMs = current.duration,
            isPlaylistMode = mode == Mode.Playlist,
            stopOnTrackEnd = stopOnTrackEnd,
        )
        if (volume == null) {
            restoreVolume()
            return false
        }
        if (current.volume != volume) current.volume = volume
        return volume > 0f
    }

    private fun restoreVolume() {
        val current = controller ?: return
        if (current.volume != 1f) current.volume = 1f
    }

    private fun enforceClipLimit() {
        val current = controller ?: return
        val limits = _limits.value
        val positionMs = current.currentPosition
        if (
            !shouldClipNow(
                limits = limits,
                positionMs = positionMs,
                durationMs = current.duration,
                isPlaylistMode = mode == Mode.Playlist,
                gapActive = _gapActive.value,
                stopOnTrackEnd = stopOnTrackEnd,
                isPlaying = current.isPlaying,
            )
        ) {
            return
        }
        val limitMs = limits.limitSeconds.toLong() * SECOND_MS

        current.pause()
        restoreVolume()
        finishSegment(SegmentEnd.LimitReached)
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    private fun refreshPosition() {
        val current = controller ?: return
        if (current.isPlayingAd) return
        val expectedTrackId = if (mode == Mode.Preview) _previewTrackId.value else queue.current?.trackId
        if (expectedTrackId == null || current.currentMediaItem?.mediaId != expectedTrackId.toString()) return
        val duration = current.duration
        val position = current.currentPosition.coerceAtLeast(0L)
        if (duration > 0L) {
            _durationMs.value = duration
            _positionMs.value = seekCoordinator.displayPosition(expectedTrackId, position, duration)
            queue.current
                ?.takeIf { it.durationMs <= 0L && persistedDurationTrackIds.add(it.trackId) }
                ?.let { track ->
                    scope.launch(Dispatchers.IO) {
                        musicRepository.updateDurationIfUnknown(track.trackId, duration)
                    }
                }
        } else {
            val knownDuration = queue.current?.durationMs?.takeIf { it > 0L } ?: _durationMs.value.takeIf { it > 0L }
            _durationMs.value = knownDuration ?: 0L
            _positionMs.value = if (knownDuration != null) {
                seekCoordinator.displayPosition(expectedTrackId, position, knownDuration)
            } else position
        }
    }

    private fun syncQueueMetadata() {
        val q = queue
        val current = q.current
        _queueSize.value = q.size
        _currentTrackId.value = current?.trackId
        _currentBpm.value = current?.bpm
        applyTempoAdjustment()
        _currentTitle.value = current?.title
        _currentNumber.value = if (current == null) 0 else q.index + 1
        syncNavigationFlags()
        updatePlaylistMetadata()
    }

    private fun syncNavigationFlags() {
        val q = queue
        _hasPrevious.value = q.index > 0 || repeatModeValue() != RepeatMode.OFF
        _hasNext.value = q.index < q.order.lastIndex || repeatModeValue() != RepeatMode.OFF
        notifyVirtualPlayer()
    }

    private fun updateNavigation() {
        val current = controller ?: return
        _isPlaying.value = current.isPlaying
        if (mode != Mode.Preview) {
            syncQueueMetadata()
        } else {
            _queueSize.value = queue.size
            notifyVirtualPlayer()
        }
        refreshPosition()
    }

    private fun leavePreview() {
        if (mode != Mode.Preview) return
        mode = Mode.Playlist
        _isPreview.value = false
        _previewTrackId.value = null
        previewSnapshot = null
        notifyVirtualPlayer()
    }

    private fun repeatModeValue(): RepeatMode = when (_repeatMode.value) {
        Player.REPEAT_MODE_ONE -> RepeatMode.ONE
        Player.REPEAT_MODE_ALL -> RepeatMode.ALL
        else -> RepeatMode.OFF
    }

    private fun isPlayIntentActive(): Boolean =
        controller?.playWhenReady == true || _gapActive.value

    fun attachVirtualPlayer(player: VirtualQueuePlayer?) {
        virtualPlayer = player
        appliedPlaylistMetadata = null
        lastNotifiedVirtualState = null

        player?.notifyStateChanged()
    }

    fun hasQueueLoaded(): Boolean = queue.size > 0

    fun canSeekInCurrentItem(): Boolean = controller?.mediaItemCount?.let { it > 0 } == true

    suspend fun awaitResumeReady() {
        while (!resumeLoaded) {
            delay(50)
        }
    }

    fun currentResumptionMediaItem(): MediaItem? =
        queue.current?.let(::buildMediaItem)

    fun currentResumptionPositionMs(): Long = _positionMs.value.coerceAtLeast(0L)

    private fun notifyVirtualPlayer() {
        val player = virtualPlayer ?: return
        val state = VirtualPlayerState(
            hasQueue = queue.size > 0,
            hasPrevious = _hasPrevious.value,
            hasNext = _hasNext.value,
            shuffleEnabled = _shuffleEnabled.value,
            repeatMode = _repeatMode.value,
        )
        if (lastNotifiedVirtualState == state) return
        lastNotifiedVirtualState = state
        player.notifyStateChanged()
    }

    private fun buildMediaItem(track: PlayerTrack, uri: String = track.uri): MediaItem =
        track.toMediaItem(uri, _currentPlaylistId.value, currentPlaylistName)

    private fun updatePlaylistMetadata() {
        val player = controller ?: return
        val name = currentPlaylistName
        val playlistId = _currentPlaylistId.value
        val metadata = if (mode == Mode.Playlist && (name != null || playlistId != null)) {
            androidx.media3.common.MediaMetadata.Builder()
                .setTitle(name)
                .build()
        } else {
            androidx.media3.common.MediaMetadata.EMPTY
        }
        if (appliedPlaylistMetadata == metadata) return
        appliedPlaylistMetadata = metadata
        player.setPlaylistMetadata(metadata)
    }

    private fun applyTempoAdjustment(force: Boolean = true) {
        val player = controller ?: return
        val speed = if (tempoAdjustmentEnabled && mode != Mode.Preview) {
            TempoAdjustment.speed(
                trackBpm = _currentBpm.value,
                position = transientTempoAdjustmentPosition ?: tempoAdjustmentPosition,
            )
        } else {
            1f
        }
        val playbackParameters = player.playbackParameters
        val isSpeedChangeSignificant = abs(playbackParameters.speed - speed) >= TEMPO_SPEED_CHANGE_MIN
        if (
            playbackParameters.pitch != 1f ||
            playbackParameters.speed != speed && (force || isSpeedChangeSignificant)
        ) {
            player.setPlaybackParameters(PlaybackParameters(speed, 1f))
        }
    }

    private fun scheduleTempoAdjustment() {
        tempoAdjustmentJob?.cancel()
        tempoAdjustmentJob = scope.launch {
            delay(TEMPO_ADJUSTMENT_IDLE_DELAY_MS)
            tempoAdjustmentJob = null
            applyTempoAdjustment(force = false)
        }
    }

    private enum class Mode {
        Empty,
        Playlist,
        Preview,
    }

    private enum class SegmentEnd {
        EndOfMedia,
        LimitReached,
    }

    private data class QueueSnapshot(
        val index: Int,
        val positionMs: Long,
        val wasPlaying: Boolean,
    )

    private data class VirtualPlayerState(
        val hasQueue: Boolean,
        val hasPrevious: Boolean,
        val hasNext: Boolean,
        val shuffleEnabled: Boolean,
        val repeatMode: Int,
    )

    private companion object {
        const val TAG = "BpmPlayback"
        const val TICKER_INTERVAL_MS = 250L
        const val RESUME_SAVE_INTERVAL_MS = 15_000L
        const val FADE_STEP_MS = 50L
        const val GAP_COUNTDOWN_UPDATE_INTERVAL_MS = 100L
        const val SECOND_MS = 1000L
        const val SKIP_FORWARD_STEP_MS = 15_000L
        const val TRACK_END_TOLERANCE_MS = 1_000L
        const val TIMELINE_SEEK_DEBOUNCE_MS = 100L
        const val TEMPO_ADJUSTMENT_IDLE_DELAY_MS = 500L
        const val TEMPO_SPEED_CHANGE_MIN = 0.005f
    }
}
