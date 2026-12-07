package com.nitomash.bpmplayer.data.linkimport

import com.nitomash.bpmplayer.domain.linkimport.ImportJobId
import com.nitomash.bpmplayer.domain.linkimport.ImportJobSnapshot
import com.nitomash.bpmplayer.domain.linkimport.ImportJobStatus
import com.nitomash.bpmplayer.domain.linkimport.ImportRequest
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkImportUseCase
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ImportCoordinator @Inject constructor(
    private val imports: PublicLinkImportUseCase,
) {
    private val mutex = Mutex()
    @Volatile private var generation = 0L
    @Volatile private var operation = 0L
    @Volatile private var committing = false

    suspend fun open(): Long? {
        val observedOperation = operation
        if (committing) return null
        return mutex.withLock {
            if (committing || observedOperation != operation || hasActiveImport()) return@withLock null
            ++generation
        }
    }

    fun isCurrent(session: Long): Boolean = generation == session

    fun currentSession(): Long = generation

    suspend fun resume(jobId: ImportJobId?): ImportJobSnapshot? = mutex.withLock {
        imports.resume(jobId)
    }

    suspend fun enqueue(session: Long, requests: List<ImportRequest>): List<ImportJobId>? {
        val caller = currentCoroutineContext()[Job]
        var registered = emptyList<ImportJobId>()
        try {
            return mutex.withLock {
                if (!isCurrent(session) || hasActiveImport()) return@withLock null
                committing = true
                operation++
                try {
                    withContext(NonCancellable) {
                        registered = imports.enqueueChain(requests)
                    }
                    caller?.ensureActive()
                    registered
                } finally {
                    committing = false
                }
            }
        } catch (error: CancellationException) {
            withContext(NonCancellable) {
                registered.firstOrNull()?.let { cancel(it) }
            }
            throw error
        }
    }

    suspend fun cancel(jobId: ImportJobId) = withContext(NonCancellable) {
        mutex.withLock {
            committing = true
            operation++
            try {
                imports.cancel(jobId)
            } finally {
                committing = false
            }
        }
    }

    private suspend fun hasActiveImport(): Boolean = when (imports.resume(null)?.status) {
        ImportJobStatus.QUEUED,
        ImportJobStatus.PLANNING,
        ImportJobStatus.DOWNLOADING,
        ImportJobStatus.INDEXING,
        ImportJobStatus.CANCELLING,
        -> true
        else -> false
    }
}
