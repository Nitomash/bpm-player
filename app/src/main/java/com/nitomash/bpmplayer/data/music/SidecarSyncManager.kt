package com.nitomash.bpmplayer.data.music

import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SidecarSyncManager @Inject constructor(
    private val repository: MusicRepository,
    private val sidecarStore: SidecarStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = FlushQueue()
    private val wakeup = Channel<Unit>(Channel.CONFLATED)
    private val _failedFolders = MutableStateFlow<Set<Long>>(emptySet())
    val failedFolders = _failedFolders.asStateFlow()

    init {
        scope.launch { process() }
    }

    fun requestFlush(folderId: Long) {
        val added = queue.enqueue(folderId)

        if (added) wakeup.trySend(Unit)
    }

    private suspend fun process() {
        while (true) {
            if (!queue.hasWork) wakeup.receive()
            delay(DEBOUNCE_MS)
            val batch = queue.drain()

            for (folderId in batch) {
                try {
                    flushFolder(folderId)
                    _failedFolders.value -= folderId
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "flush failed for folder $folderId", e)
                    _failedFolders.value += folderId
                    delay(RETRY_DELAY_MS)
                    requestFlush(folderId)
                }
            }

        }
    }

    private suspend fun flushFolder(folderId: Long) {
        val folder = repository.getFolders().firstOrNull { it.id == folderId } ?: return
        if (!folder.rootUri.startsWith("content://")) return
        val records = repository.buildSidecarRecords(folderId)

        sidecarStore.writeSidecar(Uri.parse(folder.rootUri), collectionLeafName(folder.storagePath), records)
    }

    private companion object {
        const val TAG = "BpmSidecarSync"
        const val DEBOUNCE_MS = 400L
        const val RETRY_DELAY_MS = 5_000L
    }
}
