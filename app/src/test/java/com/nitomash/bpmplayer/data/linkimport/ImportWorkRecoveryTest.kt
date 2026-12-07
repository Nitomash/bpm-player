package com.nitomash.bpmplayer.data.linkimport

import com.nitomash.bpmplayer.domain.linkimport.ImportJobStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class ImportWorkRecoveryTest {

    @Test
    fun `worker starts only for active operations`() {
        listOf(ImportJobStatus.QUEUED, ImportJobStatus.PLANNING, ImportJobStatus.DOWNLOADING, ImportJobStatus.INDEXING)
            .forEach { assertTrue(canExecuteImport(it)) }
        listOf(ImportJobStatus.CANCELLING, ImportJobStatus.CANCELLED, ImportJobStatus.COMPLETED, ImportJobStatus.COMPLETED_WITH_ERRORS, ImportJobStatus.FAILED, null)
            .forEach { assertFalse(canExecuteImport(it)) }
    }

    @Test
    fun `active work keeps import active`() {
        assertNull(recoveryStatus(listOf(ImportWorkState.ENQUEUED)))
        assertNull(recoveryStatus(listOf(ImportWorkState.BLOCKED, ImportWorkState.SUCCEEDED)))
    }

    @Test
    fun `missing or failed work marks import failed`() {
        assertEquals(ImportJobStatus.FAILED, recoveryStatus(emptyList()))
        assertEquals(ImportJobStatus.FAILED, recoveryStatus(listOf(ImportWorkState.FAILED)))
        assertEquals(ImportJobStatus.FAILED, recoveryStatus(listOf(ImportWorkState.SUCCEEDED)))
    }

    @Test
    fun `cancelled work marks import cancelled`() {
        assertEquals(
            ImportJobStatus.CANCELLED,
            recoveryStatus(listOf(ImportWorkState.CANCELLED)),
        )
        assertEquals(
            ImportJobStatus.CANCELLED,
            recoveryStatus(listOf(ImportWorkState.SUCCEEDED, ImportWorkState.CANCELLED)),
        )
        assertEquals(
            ImportJobStatus.FAILED,
            recoveryStatus(listOf(ImportWorkState.SUCCEEDED, ImportWorkState.FAILED, ImportWorkState.CANCELLED)),
        )
    }
}
