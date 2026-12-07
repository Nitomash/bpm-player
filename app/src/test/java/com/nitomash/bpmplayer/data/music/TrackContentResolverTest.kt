package com.nitomash.bpmplayer.data.music

import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.data.db.entity.LocalSourceRole
import com.nitomash.bpmplayer.data.db.entity.TrackSourceAvailability
import com.nitomash.bpmplayer.data.db.entity.TrackSourceEntity
import com.nitomash.bpmplayer.data.db.entity.TrackSourceKind
import org.junit.Assert.assertEquals
import org.junit.Test

class TrackContentResolverTest {

    @Test
    fun `available local source takes precedence over legacy uri`() {
        val result = resolveLocalPlayback(
            track = track(accessUri = "content://legacy"),
            sources = listOf(localSource(uri = "content://offline")),
        )

        assertEquals(LocalPlaybackResource.Uri("content://offline"), result)
    }

    @Test
    fun `legacy uri is used until local sources are created`() {
        val result = resolveLocalPlayback(track(accessUri = "content://legacy"), emptyList())

        assertEquals(LocalPlaybackResource.Uri("content://legacy"), result)
    }

    @Test
    fun `unavailable local source falls back to legacy uri`() {
        val result = resolveLocalPlayback(
            track = track(accessUri = "content://legacy"),
            sources = listOf(
                localSource(
                    uri = "content://offline",
                    availability = TrackSourceAvailability.MISSING,
                ),
            ),
        )

        assertEquals(LocalPlaybackResource.Uri("content://legacy"), result)
    }

    @Test
    fun `resources keep local source before available network source`() {
        val resources = resolveTrackResources(
            track(accessUri = "remote://provider/legacy"),
            listOf(
                localSource(uri = "content://offline"),
                remoteSource(),
            ),
        )

        assertEquals(TrackResource.Local("content://offline"), resources[0])
        assertEquals("remote-id", (resources[1] as TrackResource.Remote).file.remoteId)
    }

    @Test
    fun `offline copy is selected before indexed local source`() {
        val resources = resolveTrackResources(
            track(accessUri = "remote://provider/legacy"),
            listOf(
                localSource(uri = "content://indexed", role = LocalSourceRole.INDEXED),
                localSource(uri = "content://offline", role = LocalSourceRole.OFFLINE_COPY),
            ),
        )

        assertEquals("content://offline", (resources[0] as TrackResource.Local).uri)
        assertEquals("content://indexed", (resources[1] as TrackResource.Local).uri)
    }

    private fun track(accessUri: String) = TrackEntity(
        id = 7L,
        folderId = 3L,
        accessUri = accessUri,
        relativePath = "music/track.mp3",
        fileName = "track.mp3",
        title = "Track",
        artist = "",
        album = "",
        durationMs = 0L,
        bpm = null,
        addedAtMs = 0L,
    )

    private fun localSource(
        uri: String,
        availability: TrackSourceAvailability = TrackSourceAvailability.AVAILABLE,
        role: LocalSourceRole? = null,
    ) = TrackSourceEntity(
        trackId = 7L,
        kind = TrackSourceKind.LOCAL_SAF,
        localUri = uri,
        localRole = role,
        fileName = "track.mp3",
        availability = availability,
    )

    private fun remoteSource() = TrackSourceEntity(
        trackId = 7L,
        kind = TrackSourceKind.REMOTE_PROVIDER,
        providerId = "provider",
        remoteId = "remote-id",
        fileName = "track.mp3",
        availability = TrackSourceAvailability.AVAILABLE,
    )
}
