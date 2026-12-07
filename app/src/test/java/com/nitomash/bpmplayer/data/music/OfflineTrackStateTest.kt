package com.nitomash.bpmplayer.data.music

import com.nitomash.bpmplayer.data.db.entity.LocalSourceRole
import com.nitomash.bpmplayer.data.db.entity.TrackSourceAvailability
import com.nitomash.bpmplayer.data.db.entity.TrackSourceEntity
import com.nitomash.bpmplayer.data.db.entity.TrackSourceKind
import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineTrackStateTest {
    private val remote = TrackSourceEntity(trackId = 1, kind = TrackSourceKind.REMOTE_PROVIDER, fileName = "x.mp3", availability = TrackSourceAvailability.AVAILABLE)
    private fun local(role: LocalSourceRole) = TrackSourceEntity(trackId = 1, kind = TrackSourceKind.LOCAL_SAF, localUri = "content://local", localRole = role, fileName = "x.mp3", availability = TrackSourceAvailability.AVAILABLE)

    @Test
    fun `only managed offline copy permits removal`() {
        assertEquals(OfflineTrackState.ONLINE, offlineTrackState(listOf(remote)))
        assertEquals(OfflineTrackState.DOWNLOADED, offlineTrackState(listOf(remote, local(LocalSourceRole.OFFLINE_COPY))))
        assertEquals(OfflineTrackState.UNAVAILABLE, offlineTrackState(listOf(remote, local(LocalSourceRole.INDEXED))))
    }
}
