package com.nitomash.bpmplayer.data.music

import com.nitomash.bpmplayer.data.db.entity.BpmSource
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class BpmUpdatePlannerTest {
    @Test
    fun `update uses direct duration compatibility and stays within collection`() {
        val short = track(1, duration = 180_000)
        val unknown = track(2)
        val long = track(3, duration = 300_000)
        val otherFolder = track(4, folder = 2)
        val changes = planBpmUpdates(listOf(short), listOf(short, unknown, long, otherFolder), mapOf(1L to 93.0), BpmSource.MANUAL)
        assertEquals(mapOf(1L to 93.0, 2L to 93.0), changes.toMap())
    }

    @Test
    fun `later edit wins even when it restores the original value`() {
        val first = track(1, bpm = 100.0, source = BpmSource.MANUAL)
        val second = track(2, bpm = 100.0, source = BpmSource.MANUAL)
        val changes = planBpmUpdates(listOf(first, second), listOf(first, second), linkedMapOf(1L to 120.0, 2L to 100.0), BpmSource.MANUAL)
        assertEquals(emptyList<Pair<Long, Double>>(), changes)
    }

    @Test
    fun `missing bpm is filled from a directly compatible copy`() {
        val short = track(1, duration = 180_000, bpm = 93.0)
        val unknown = track(2)
        val long = track(3, duration = 300_000)
        assertEquals(listOf(2L to 1L), planMissingBpm(listOf(short, unknown, long)).map { it.first.id to it.second.id })
    }

    private fun track(id: Long, folder: Long = 1, duration: Long = 0, bpm: Double? = null, source: BpmSource? = null) = TrackEntity(
        id = id, folderId = folder, accessUri = "uri$id", relativePath = "$id/track.mp3",
        fileName = "track.mp3", title = "track", artist = "", album = "", durationMs = duration,
        bpm = bpm, bpmSource = source, addedAtMs = 0,
    )
}
