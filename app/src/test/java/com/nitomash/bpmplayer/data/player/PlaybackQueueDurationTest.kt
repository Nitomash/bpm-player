package com.nitomash.bpmplayer.data.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackQueueDurationTest {
    @Test
    fun `updates unknown durations in both queue lists without changing known values`() {
        val unknown = PlayerTrack(1, "", "unknown")
        val known = PlayerTrack(2, "", "known", durationMs = 42_000)
        val queue = PlaybackQueue(listOf(unknown, known, unknown), listOf(known, unknown, unknown), 1)

        val updated = queue.withDurationIfUnknown(1, 123_000)

        assertEquals(listOf(123_000L, 42_000L, 123_000L), updated.source.map { it.durationMs })
        assertEquals(listOf(42_000L, 123_000L, 123_000L), updated.order.map { it.durationMs })
        assertEquals(1, updated.index)
        assertEquals(42_000L, updated.withDurationIfUnknown(2, 99_000).source[1].durationMs)
        assertEquals(queue, queue.withDurationIfUnknown(1, 0))
    }
}
