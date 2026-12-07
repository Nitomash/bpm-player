package com.nitomash.bpmplayer.data.linkimport

import com.nitomash.bpmplayer.domain.linkimport.ImportJobId
import com.nitomash.bpmplayer.domain.linkimport.ImportJobSnapshot
import com.nitomash.bpmplayer.domain.linkimport.ImportJobState
import com.nitomash.bpmplayer.domain.linkimport.ImportJobStatus
import com.nitomash.bpmplayer.domain.linkimport.ImportPreview
import com.nitomash.bpmplayer.domain.linkimport.ImportRequest
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkImportUseCase
import com.nitomash.bpmplayer.domain.linkimport.ResolvedImportName
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportCoordinatorTest {
    private val request = ImportRequest("link", "folder")

    @Test
    fun `new session invalidates late preparation`() = runBlocking {
        val imports = FakeImports()
        val coordinator = ImportCoordinator(imports)
        val first = coordinator.open()!!
        val second = coordinator.open()!!
        assertFalse(coordinator.isCurrent(first))
        assertNull(coordinator.enqueue(first, listOf(request)))
        assertNotNull(coordinator.enqueue(second, listOf(request)))
        assertEquals(1, imports.enqueues)
    }

    @Test
    fun `opening during registration is rejected`() = runBlocking {
        val imports = FakeImports()
        imports.release = CompletableDeferred()
        val coordinator = ImportCoordinator(imports)
        val session = coordinator.open()!!
        val registration = async { coordinator.enqueue(session, listOf(request)) }
        imports.started.await()
        assertNull(coordinator.open())
        imports.release!!.complete(Unit)
        registration.await()
        assertNull(coordinator.open())
        imports.active = false
        assertNotNull(coordinator.open())
    }

    @Test
    fun `failed registration permits a new session`() = runBlocking {
        val imports = FakeImports()
        val coordinator = ImportCoordinator(imports)
        val session = coordinator.open()!!
        imports.fail = true
        try {
            coordinator.enqueue(session, listOf(request))
        } catch (_: IllegalStateException) {
        }
        assertNotNull(coordinator.open())
    }

    @Test
    fun `active import survives coordinator recreation until cancelled`() = runBlocking {
        val imports = FakeImports()
        val first = ImportCoordinator(imports)
        first.enqueue(first.open()!!, listOf(request))
        val restored = ImportCoordinator(imports)
        assertNull(restored.open())
        imports.cancel(ImportJobId("job"))
        assertNotNull(restored.open())
    }

    @Test
    fun `opening during cancellation is rejected`() = runBlocking {
        val imports = FakeImports()
        val coordinator = ImportCoordinator(imports)
        coordinator.enqueue(coordinator.open()!!, listOf(request))
        imports.cancelRelease = CompletableDeferred()
        val cancelling = async { coordinator.cancel(ImportJobId("job")) }
        imports.cancelStarted.await()
        assertNull(coordinator.open())
        imports.cancelRelease!!.complete(Unit)
        cancelling.await()
        assertNotNull(coordinator.open())
    }

    @Test
    fun `cancelling registration cancels work once registered`() = runBlocking {
        val imports = FakeImports()
        imports.release = CompletableDeferred()
        val coordinator = ImportCoordinator(imports)
        val session = coordinator.open()!!
        val registration = async { coordinator.enqueue(session, listOf(request)) }
        imports.started.await()
        registration.cancel()
        imports.release!!.complete(Unit)
        registration.join()
        assertFalse(imports.active)
        assertNotNull(coordinator.open())
    }

    @Test
    fun `restoring operation is serialized with cancellation`() = runBlocking {
        val imports = FakeImports()
        val coordinator = ImportCoordinator(imports)
        imports.resumeRelease = CompletableDeferred()
        val restoring = async { coordinator.resume(ImportJobId("job")) }
        imports.resumeStarted.await()
        val cancelling = async { coordinator.cancel(ImportJobId("job")) }
        yield()
        assertFalse(imports.cancelStarted.isCompleted)
        imports.resumeRelease!!.complete(Unit)
        restoring.await()
        cancelling.await()
        assertTrue(imports.cancelStarted.isCompleted)
    }

    private class FakeImports : PublicLinkImportUseCase {
        var active = false
        var fail = false
        var enqueues = 0
        val started = CompletableDeferred<Unit>()
        var release: CompletableDeferred<Unit>? = null
        val cancelStarted = CompletableDeferred<Unit>()
        var cancelRelease: CompletableDeferred<Unit>? = null
        val resumeStarted = CompletableDeferred<Unit>()
        var resumeRelease: CompletableDeferred<Unit>? = null

        override suspend fun enqueueChain(requests: List<ImportRequest>): List<ImportJobId> {
            enqueues++
            started.complete(Unit)
            release?.await()
            check(!fail)
            active = true
            return listOf(ImportJobId("job"))
        }

        override suspend fun resume(jobId: ImportJobId?): ImportJobSnapshot? {
            resumeStarted.complete(Unit)
            resumeRelease?.await()
            return if (!active) null else ImportJobSnapshot(
                id = ImportJobId("job"), chainId = "chain", link = "link", targetFolderName = "folder",
                status = ImportJobStatus.QUEUED, sourceName = null, destinationUri = null, folderId = 0,
                currentPath = null, completedFiles = 0, totalFiles = 0, downloadedBytes = 0,
                totalBytes = null, downloadedFiles = 0, skippedFiles = 0, errorMessage = null,
            )
        }

        override suspend fun enqueue(request: ImportRequest): ImportJobId = enqueueChain(listOf(request)).single()
        override suspend fun cancel(jobId: ImportJobId) {
            cancelStarted.complete(Unit)
            cancelRelease?.await()
            active = false
        }
        override suspend fun resolveName(link: String): ResolvedImportName = error("unused")
        override suspend fun inspect(link: String): ImportPreview = error("unused")
        override fun observe(jobId: ImportJobId): Flow<ImportJobState> = error("unused")
        override fun observeDetails(jobId: ImportJobId): Flow<com.nitomash.bpmplayer.domain.linkimport.ImportJobDetails> = error("unused")
    }
}
