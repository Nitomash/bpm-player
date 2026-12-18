package com.nitomash.bpmplayer.data.bpm

import androidx.room.withTransaction
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.nitomash.bpmplayer.data.db.BpmDatabase
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.data.music.MusicRepository
import com.nitomash.bpmplayer.data.music.SidecarSyncManager
import com.nitomash.bpmplayer.data.music.durationsCompatible
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

class MassBpmConflictException(val trackIds: List<Long>) : Exception()

@Singleton
class MassBpmGate @Inject constructor() {
    val mutex = Mutex()
}

@Singleton
class MassBpmCoordinator @Inject constructor(
    private val database: BpmDatabase,
    private val repository: MusicRepository,
    private val workManager: WorkManager,
    private val sidecarSync: SidecarSyncManager,
    private val notifier: MassBpmNotifier,
    private val gate: MassBpmGate,
) {
    private val dao get() = database.massBpmDao()

    suspend fun open(allTracks: Boolean, folderIds: Set<Long>, expectedId: String? = null, trackIds: Set<Long>? = null): MassBpmSession? {
        if (expectedId != null) return dao.current()?.takeIf { it.id == expectedId }
        dao.current()?.let { return it }
        val tracks = if (trackIds != null) database.trackDao().getByIds(trackIds.toList()) else
            folderIds.flatMap { repository.getByFolder(it) }.filter { allTracks || it.bpm == null }
        val sessionFolderIds = if (trackIds != null) tracks.mapTo(linkedSetOf()) { it.folderId } else folderIds
        return database.withTransaction {
            dao.current() ?: run {
                val session = MassBpmSession(UUID.randomUUID().toString(), allTracks, sessionFolderIds.joinToString(","), "idle")
                val raw = database.trackDao().getByIds(tracks.map(TrackEntity::id)).associateBy(TrackEntity::id)
                dao.insertSession(session)
                dao.insertItems(tracks.mapNotNull { track -> raw[track.id]?.let { MassBpmItem(session.id, it.id, it.bpm, it.bpmSource) } })
                dao.insertOriginals(originalsFor(session.id, raw.values.toList()))
                session
            }
        }
    }

    suspend fun start(id: String) = gate.mutex.withLock {
        val started = database.withTransaction {
            val current = dao.current()
            if (current?.id != id || current.state == "running" || current.state == "cancelling") return@withTransaction false
            dao.items(id).forEach { item ->
                if (item.state != "waiting" && item.state != "detecting") dao.setItemState(id, item.trackId, "waiting")
            }
            dao.setState(id, "running")
            true
        }
        if (started) {
            notifier.clear()
            try {
                enqueue(id, ExistingWorkPolicy.APPEND_OR_REPLACE)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                dao.transition(id, "running", "cancelled")
                throw e
            }
        }
    }

    suspend fun enqueue(id: String, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
        val request = OneTimeWorkRequestBuilder<MassBpmWorker>()
            .setInputData(workDataOf(MassBpmWorker.KEY_SESSION to id))
            .build()
        withContext(Dispatchers.IO) { workManager.enqueueUniqueWork(workName(id), policy, request).result.get() }
    }

    suspend fun cancel(id: String) {
        gate.mutex.withLock { dao.transition(id, "running", "cancelling") }
        withContext(Dispatchers.IO) { workManager.cancelUniqueWork(workName(id)).result.get() }
        dao.setState(id, "cancelled")
    }

    suspend fun discard(id: String) {
        cancel(id)
        database.withTransaction {
            dao.deleteItems(id)
            dao.deleteOriginals(id)
            dao.deleteSession(id)
        }
        runCatching { notifier.clear() }
    }

    suspend fun save(id: String) {
        database.withTransaction {
            val session = dao.current()?.takeIf { it.id == id } ?: error("missing session")
            check(session.state != "running" && session.state != "cancelling")
            val changes = dao.items(id).filter { it.bpm != null && it.source != null }
            val current = database.trackDao().getByIds(changes.map { it.trackId })
            val changedIds = changes.mapTo(hashSetOf()) { it.trackId }
            val savedOriginals = dao.originals(id).filter { it.selectedId in changedIds }
            val conflicts = (massBpmConflicts(changes, current) +
                massBpmOriginalConflicts(savedOriginals, originalsFor(id, current))).distinct()
            if (conflicts.isNotEmpty()) throw MassBpmConflictException(conflicts)
            val updates = changes.groupBy { it.source!! }.mapValues { (_, items) -> items.associate { it.trackId to it.bpm!! } }
            val folders = repository.updateBpmBatches(updates)
            folders.forEach { dao.enqueueSidecar(it) }
            dao.deleteItems(id)
            dao.deleteOriginals(id)
            dao.deleteSession(id)
        }
        sidecarSync.wakePersistentQueue()
        runCatching { notifier.clear() }
    }

    suspend fun resolveConflicts(id: String, trackIds: List<Long>) {
        database.withTransaction {
            val current = database.trackDao().getByIds(trackIds).associateBy { it.id }
            val selected = database.trackDao().getByIds(dao.items(id).map { it.trackId })
            val refreshed = originalsFor(id, selected).filter { it.trackId in trackIds }
            trackIds.forEach { trackId ->
                val track = current[trackId]
                if (track == null) {
                    dao.deleteItem(id, trackId)
                    dao.deleteOriginalSelection(id, trackId)
                } else dao.updateOriginal(id, trackId, track.bpm, track.bpmSource)
                dao.deleteOriginalTrack(id, trackId)
            }
            dao.insertOriginals(refreshed)
        }
    }

    suspend fun recover() {
        dao.current()?.let {
            if (it.state == "running") enqueue(it.id)
            if (it.state == "cancelling") cancel(it.id)
        }
    }

    private suspend fun originalsFor(id: String, selected: List<TrackEntity>): List<MassBpmOriginal> =
        selected.groupBy { it.folderId }.flatMap { (folderId, tracks) ->
            val candidates = database.trackDao().getByDuplicateKeys(folderId, tracks.map { it.duplicateKey })
                .groupBy { it.duplicateKey }
            tracks.flatMap { track ->
                candidates[track.duplicateKey].orEmpty()
                    .filter { durationsCompatible(track.durationMs, it.durationMs) }
                    .map { MassBpmOriginal(id, track.id, it.id, it.bpm, it.bpmSource) }
            }
        }

    private fun workName(id: String) = "mass-bpm-$id"
}
