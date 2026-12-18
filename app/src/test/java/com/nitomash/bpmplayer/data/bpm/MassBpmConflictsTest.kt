package com.nitomash.bpmplayer.data.bpm

import com.nitomash.bpmplayer.data.db.entity.BpmSource
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class MassBpmConflictsTest {
    @Test
    fun `detects removed tracks and changes to bpm or its source`() {
        val items = listOf(
            item(1, null, null), item(2, 100.0, BpmSource.AUTO),
            item(3, 100.0, BpmSource.AUTO), item(4, 100.0, BpmSource.AUTO),
        )
        val tracks = listOf(track(1, null, null), track(2, 101.0, BpmSource.AUTO), track(3, 100.0, BpmSource.MANUAL))
        assertEquals(listOf(2L, 3L, 4L), massBpmConflicts(items, tracks))
    }

    @Test
    fun `detects changed removed and new duplicate candidates`() {
        val old = listOf(original(1, 1, 100.0), original(1, 2, 100.0), original(1, 3, null))
        val current = listOf(original(1, 1, 100.0), original(1, 2, 101.0), original(1, 4, null))
        assertEquals(listOf(2L, 3L, 4L), massBpmOriginalConflicts(old, current))
    }

    @Test
    fun `resuming retries interrupted items and leaves completed results alone`() {
        val items = listOf(
            item(1, null, null).copy(state = "waiting"),
            item(2, null, null).copy(state = "detecting"),
            item(3, null, null).copy(state = "done"),
            item(4, null, null).copy(state = "failed"),
        )
        assertEquals(listOf(1L, 2L), pendingMassBpmItems(items).map { it.trackId })
    }

    @Test
    fun `queue follows displayed folder and title order with stable ties`() {
        val items = listOf(item(1, null, null), item(2, null, null), item(3, null, null), item(4, null, null))
        val tracks = listOf(
            track(1, null, null).copy(folderId = 2, title = "A"),
            track(2, null, null).copy(title = " z"),
            track(3, null, null).copy(title = "b"),
            track(4, null, null).copy(title = " B "),
        )
        assertEquals(listOf(3L, 4L, 2L, 1L), orderMassBpmItems(items, tracks).map { it.trackId })
        assertEquals(listOf(3L, 4L, 2L, 1L), sortMassBpmTracks(tracks).map { it.id })
    }

    private fun original(selected: Long, id: Long, bpm: Double?) =
        MassBpmOriginal("session", selected, id, bpm, if (bpm == null) null else BpmSource.AUTO)

    private fun item(id: Long, bpm: Double?, source: BpmSource?) = MassBpmItem("session", id, bpm, source)

    private fun track(id: Long, bpm: Double?, source: BpmSource?) = TrackEntity(
        id = id, folderId = 1, accessUri = "uri", relativePath = "$id", fileName = "$id",
        title = "$id", artist = "", album = "", durationMs = 0, bpm = bpm,
        bpmSource = source, addedAtMs = 0,
    )
}
