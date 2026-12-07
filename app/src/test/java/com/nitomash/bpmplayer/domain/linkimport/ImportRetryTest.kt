package com.nitomash.bpmplayer.domain.linkimport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImportRetryTest {
    @Test
    fun `opening old attempt selects current attempt of the same source`() {
        val old = job(ImportJobStatus.CANCELLED, "link").copy(id = ImportJobId("old"), sourceIndex = 0)
        val latest = old.copy(id = ImportJobId("new"), status = ImportJobStatus.DOWNLOADING)
        val other = old.copy(id = ImportJobId("other"), sourceIndex = 1)

        assertEquals(latest, currentOperationAttempt(old, listOf(other, latest)))
        assertEquals(old, currentOperationAttempt(old, listOf(other)))
    }

    @Test
    fun `notification for finished source selects active retry of another source`() {
        val finished = job(ImportJobStatus.COMPLETED, "first").copy(sourceIndex = 0)
        val retry = job(ImportJobStatus.DOWNLOADING, "second").copy(
            id = ImportJobId("retry"), chainId = "new-chain", sourceIndex = 1,
        )
        val unrelated = retry.copy(id = ImportJobId("unrelated"), operationId = "other")

        assertEquals(retry, currentOperationAttempt(finished, listOf(unrelated, finished, retry)))
        assertEquals(finished, currentOperationAttempt(finished, listOf(unrelated, finished)))
    }

    @Test
    fun `retry maps operation sources back to original form rows`() {
        assertEquals(listOf(3), retryFormIndices(listOf(1), listOf(1, 3)))
        assertEquals(listOf(1, 3), retryFormIndices(listOf(0, 1), listOf(1, 3)))
    }

    @Test
    fun `completed sources are skipped and pending request keeps its parameters`() {
        val requests = retryRequests(listOf(
            job(ImportJobStatus.COMPLETED, null),
            job(ImportJobStatus.FAILED, "link").copy(online = true, targetDirectoryUri = "content://target", sourceIndex = 1, origin = ImportOrigin.UPDATE),
        ))!!
        assertEquals(1, requests.size)
        assertEquals(1, requests.single().first)
        assertEquals(ImportRequest("link", "set", "content://target", online = true, operationId = "operation", sourceIndex = 1, origin = ImportOrigin.UPDATE), requests.single().second)
    }

    @Test
    fun `missing pending link blocks retry but offline track does not need one`() {
        assertNull(retryRequests(listOf(job(ImportJobStatus.CANCELLED, null))))
        assertEquals(7L, retryRequests(listOf(job(ImportJobStatus.FAILED, null).copy(offlineTrackId = 7L)))!!.single().second.offlineTrackId)
    }

    @Test
    fun `failed source is retried using its saved link`() {
        val failed = job(ImportJobStatus.FAILED, "link").copy(errorMessage = "inspection failed")

        val request = retryRequests(listOf(failed))!!.single().second

        assertEquals("link", request.link)
    }

    @Test
    fun `partially completed source is included in retry`() {
        val completed = job(ImportJobStatus.COMPLETED, "first")
        val partial = job(ImportJobStatus.COMPLETED_WITH_ERRORS, "second").copy(sourceIndex = 1)

        assertEquals(listOf(1), retryRequests(listOf(completed, partial))!!.map { it.first })
    }

    private fun job(status: ImportJobStatus, link: String?) = ImportJobSnapshot(
        id = ImportJobId("job"), chainId = "chain", link = link, targetFolderName = "set",
        status = status, sourceName = null, destinationUri = null, folderId = 0,
        currentPath = null, completedFiles = 0, totalFiles = 0, downloadedBytes = 0,
        totalBytes = null, downloadedFiles = 0, skippedFiles = 0, errorMessage = null, operationId = "operation",
    )
}
