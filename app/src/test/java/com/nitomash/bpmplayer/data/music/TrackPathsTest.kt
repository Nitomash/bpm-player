package com.nitomash.bpmplayer.data.music

import org.junit.Assert.assertEquals
import org.junit.Test

class TrackPathsTest {

    @Test
    fun `unique normalized paths retain the existing track`() {
        assertEquals(
            mapOf("album/Café.mp3" to " Album /Cafe\u0301.MP3"),
            uniqueNormalizedPathMatches(listOf(" Album /Cafe\u0301.MP3"), listOf("album/Café.mp3")),
        )
    }

    @Test
    fun `ambiguous normalized paths are not matched`() {
        assertEquals(emptyMap<String, String>(), uniqueNormalizedPathMatches(listOf("A.mp3", "a.mp3"), listOf("a.MP3")))
        assertEquals(emptyMap<String, String>(), uniqueNormalizedPathMatches(listOf("A.mp3"), listOf("a.mp3", "A.MP3")))
    }

    @Test
    fun `stale paths include missing and unsupported files`() {
        val existing = listOf("album/keep.mp3", "album/gone.flac", "album/cover.jpg", "album/tracks.bpmmeta")
        val scanned = setOf("album/keep.mp3", "album/cover.jpg", "album/tracks.bpmmeta")

        assertEquals(
            setOf("album/gone.flac", "album/cover.jpg", "album/tracks.bpmmeta"),
            staleTrackPaths(existing, scanned),
        )
    }

    @Test
    fun `no stale paths when every scanned file is supported`() {
        val existing = listOf("keep.mp3", "album/mix.FLAC")

        assertEquals(emptySet<String>(), staleTrackPaths(existing, existing.toSet()))
    }
}
