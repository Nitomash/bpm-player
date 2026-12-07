package com.nitomash.bpmplayer.data.linkimport

import com.nitomash.bpmplayer.domain.linkimport.ImportJobId
import kotlinx.coroutines.CompletableDeferred
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ImportExecutionTracker @Inject constructor() {
    private val running = mutableMapOf<ImportJobId, MutableSet<CompletableDeferred<Unit>>>()

    fun start(jobId: ImportJobId): CompletableDeferred<Unit> = synchronized(running) {
        CompletableDeferred<Unit>().also { running.getOrPut(jobId) { mutableSetOf() }.add(it) }
    }

    fun finish(jobId: ImportJobId, execution: CompletableDeferred<Unit>) {
        synchronized(running) {
            running[jobId]?.let { jobs ->
                jobs.remove(execution)
                if (jobs.isEmpty()) running.remove(jobId)
            }
            execution.complete(Unit)
        }
    }

    suspend fun awaitStopped(jobIds: List<ImportJobId>) {
        val pending = synchronized(running) { jobIds.flatMap { running[it].orEmpty() }.toList() }
        pending.forEach { it.await() }
    }
}
