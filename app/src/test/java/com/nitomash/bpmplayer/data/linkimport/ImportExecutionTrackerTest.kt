package com.nitomash.bpmplayer.data.linkimport

import com.nitomash.bpmplayer.domain.linkimport.ImportJobId
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportExecutionTrackerTest {
    @Test
    fun `cancellation waits until active execution finishes cleanup`() = runBlocking {
        val tracker = ImportExecutionTracker()
        val id = ImportJobId("job")
        val execution = tracker.start(id)
        val waiting = async { tracker.awaitStopped(listOf(id)) }
        yield()
        assertFalse(waiting.isCompleted)
        tracker.finish(id, execution)
        waiting.await()
        assertTrue(waiting.isCompleted)
    }

    @Test
    fun `no running execution does not block`() = runBlocking {
        ImportExecutionTracker().awaitStopped(listOf(ImportJobId("queued")))
    }
}
