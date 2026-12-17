package com.nitomash.bpmplayer.data.music

import android.net.Uri
import android.util.Log
import com.nitomash.bpmplayer.data.db.BpmDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SidecarSyncManager @Inject constructor(
    private val repository: MusicRepository,
    private val sidecarStore: SidecarStore,
    private val database: BpmDatabase,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = FlushQueue()
    private val wakeup = Channel<Unit>(Channel.CONFLATED)
    private val persistentWakeup = Channel<Unit>(Channel.CONFLATED)
    private val flushMutex = Mutex()
    private val _failedFolders = MutableStateFlow<Set<Long>>(emptySet())
    val failedFolders = _failedFolders.asStateFlow()

    init {
        scope.launch { process() }
        scope.launch { processPersistent() }
        scope.launch {
            database.massBpmDao().observePendingSidecars().collect { pending ->
                if (pending.isNotEmpty()) persistentWakeup.trySend(Unit)
            }
        }
    }

    fun requestFlush(folderId: Long) {
        val added = queue.enqueue(folderId)

        if (added) wakeup.trySend(Unit)
    }

    fun wakePersistentQueue() {
        persistentWakeup.trySend(Unit)
    }

    private suspend fun processPersistent() {
        val dao = database.massBpmDao()
        while (true) {
            val pending = dao.pendingSidecars()
            if (pending.isEmpty()) {
                persistentWakeup.receive()
                continue
            }
            for (item in pending) {
                try {
                    flushMutex.withLock { flushFolder(item.folderId) }
                    dao.finishSidecar(item.folderId, item.revision)
                    _failedFolders.value -= item.folderId
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "flush failed for folder ${item.folderId}", e)
                    _failedFolders.value += item.folderId
                    delay(RETRY_DELAY_MS)
                }
            }
        }
    }

    private suspend fun process() {
        while (true) {
            if (!queue.hasWork) wakeup.receive()
            delay(DEBOUNCE_MS)
            val batch = queue.drain()

            for (folderId in batch) {
                try {
                    flushMutex.withLock { flushFolder(folderId) }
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
