package com.nitomash.bpmplayer.data.linkimport

import com.nitomash.bpmplayer.domain.linkimport.ImportDestination
import com.nitomash.bpmplayer.domain.linkimport.ImportEntry
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.OutputStream

class PublishDownloadedFileTest {
    @Test
    fun `only temporary file belonging to operation is removed`() = runBlocking {
        val destination = MemoryDestination(failPublication = false)
        destination.entries["owned"] = temporaryFileName("track", "operation-one")
        destination.entries["other"] = temporaryFileName("track", "operation-two")

        removeInterruptedTemporaryFile(destination, "parent", "track", "operation-one")

        assertFalse(destination.entries.containsKey("owned"))
        assertTrue(destination.entries.containsKey("other"))
        assertTrue(destination.entries.containsKey("original"))
    }

    @Test
    fun `failed publication restores original`() = runBlocking {
        val destination = MemoryDestination(failPublication = true)
        runCatching { publishDownloadedFile(destination, "parent", "temporary", "track", "original") }
        assertEquals("original", destination.findChild("parent", "track"))
        assertTrue(destination.entries.containsKey("temporary"))
    }

    @Test
    fun `successful publication removes backup`() = runBlocking {
        val destination = MemoryDestination(failPublication = false)
        assertEquals("temporary", publishDownloadedFile(destination, "parent", "temporary", "track", "original"))
        assertEquals(mapOf("temporary" to "track"), destination.entries)
    }

    @Test
    fun `interrupted replacement restores missing original`() = runBlocking {
        val destination = MemoryDestination(failPublication = false)
        destination.entries["original"] = ".track.3b0a706c-fd95-4f82-8d3e-646a4b834a09.backup"
        assertTrue(restoreInterruptedPublication(destination, "parent", "track"))
        assertEquals("original", destination.findChild("parent", "track"))
    }

    @Test
    fun `existing target prevents restoring a backup from cached entries`() = runBlocking {
        val destination = MemoryDestination(failPublication = false)
        destination.entries["backup"] = ".track.3b0a706c-fd95-4f82-8d3e-646a4b834a09.backup"
        val before = destination.entries.toMap()

        assertFalse(restoreInterruptedPublication(destination, "parent", "track", destination.listChildren("parent")))
        assertEquals(before, destination.entries)
    }

    @Test
    fun `ambiguous backups are preserved without guessing`() = runBlocking {
        val destination = MemoryDestination(failPublication = false)
        destination.entries["original"] = ".track.3b0a706c-fd95-4f82-8d3e-646a4b834a09.backup"
        destination.entries["backup"] = ".track.4b0a706c-fd95-4f82-8d3e-646a4b834a09.backup"
        val before = destination.entries.toMap()

        val error = runCatching { restoreInterruptedPublication(destination, "parent", "track") }.exceptionOrNull()

        assertTrue(error is PublicLinkException.Protocol)
        assertEquals(before, destination.entries)
    }

    private class MemoryDestination(private val failPublication: Boolean) : ImportDestination {
        val entries = mutableMapOf("original" to "track", "temporary" to "part")
        override suspend fun findChild(parent: String, name: String): String? = entries.entries.firstOrNull { it.value == name }?.key
        override suspend fun rename(entry: String, name: String): Boolean {
            if (entry == "temporary" && failPublication) return false
            if (entry !in entries) return false
            entries[entry] = name
            return true
        }
        override suspend fun delete(entry: String): Boolean = entries.remove(entry) != null
        override suspend fun listChildren(parent: String): List<ImportEntry> = entries.map { (uri, name) -> ImportEntry(name, uri, null) }
        override suspend fun sizeOf(entry: String): Long? = error("unused")
        override suspend fun createDirectory(parent: String, name: String): String = error("unused")
        override suspend fun createFile(parent: String, name: String, mimeType: String): String = error("unused")
        override suspend fun openOutput(entry: String): OutputStream = error("unused")
    }
}
