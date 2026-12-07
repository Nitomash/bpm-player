package com.nitomash.bpmplayer.data.linkimport

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.nitomash.bpmplayer.data.music.collectionDisplayPath
import com.nitomash.bpmplayer.data.music.collectionLeafName
import com.nitomash.bpmplayer.data.music.renamedCollectionPath
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.data.db.entity.TrackSourceEntity
import com.nitomash.bpmplayer.data.db.entity.TrackSourceKind
import com.nitomash.bpmplayer.data.db.entity.TrackSourceAvailability
import com.nitomash.bpmplayer.domain.linkimport.ImportFileKind
import com.nitomash.bpmplayer.domain.linkimport.PlannedFile
import com.nitomash.bpmplayer.domain.linkimport.RelativeImportPath
import com.nitomash.bpmplayer.domain.linkimport.RemoteFile
import org.junit.Assert.assertEquals
import org.junit.Test

class OnlineCollectionRepositoryTest {

    @Test
    fun `indexed local track matches its remote counterpart but not another file`() {
        val local = track(7, "Set/Track.mp3")
        val source = TrackSourceEntity(
            id = 3,
            trackId = local.id,
            kind = TrackSourceKind.LOCAL_SAF,
            localUri = local.accessUri,
            fileName = local.fileName,
            availability = TrackSourceAvailability.AVAILABLE,
        )
        val matching = file("Set/Track.mp3").let { it.copy(source = it.source.copy(sizeBytes = 100)) }
        val other = file("Set/Other.mp3").let { it.copy(source = it.source.copy(sizeBytes = 100)) }
        val sizes = mapOf(local.accessUri to 100L)

        val matches = matchLocalRemoteSources(listOf(local), listOf(source), listOf(matching, other), sizes)

        assertEquals(mapOf(matching to local.id), matches)
        assertEquals(listOf(3L), matchedLocalSourceIds(matches, listOf(source), sizes))
    }

    @Test
    fun `local update requires normalized path name and known equal size`() {
        val local = track(1, " folder /Track.mp3")
        val source = TrackSourceEntity(trackId = 1, kind = TrackSourceKind.LOCAL_SAF, localUri = local.accessUri, fileName = local.fileName, availability = TrackSourceAvailability.AVAILABLE)
        val remote = file("Folder/track.MP3").let { it.copy(source = it.source.copy(sizeBytes = 100)) }
        fun match(file: PlannedFile, sizes: Map<String, Long> = mapOf(local.accessUri to 100L)) =
            matchLocalRemoteSources(listOf(local), listOf(source), listOf(file), sizes)

        assertEquals(1L, match(remote)[remote])
        assertTrue(match(remote, mapOf(local.accessUri to 101L)).isEmpty())
        assertTrue(match(remote, emptyMap()).isEmpty())
        assertTrue(match(remote.copy(source = remote.source.copy(sizeBytes = null))).isEmpty())
        assertTrue(match(remote.copy(source = remote.source.copy(displayName = "different.mp3"))).isEmpty())
        val otherPath = file("Other/track.MP3").let { it.copy(source = it.source.copy(sizeBytes = 100)) }
        assertTrue(match(otherPath).isEmpty())
        assertTrue(matchLocalRemoteSources(listOf(local), listOf(source), listOf(remote, remote.copy(source = remote.source.copy(remoteId = "other"))), mapOf(local.accessUri to 100L)).isEmpty())
    }

    @Test
    fun `confirmed match marks only the matching local copy`() {
        val remote = file("Track.mp3").let { it.copy(source = it.source.copy(sizeBytes = 100)) }
        val sources = listOf(
            TrackSourceEntity(id = 1, trackId = 7, kind = TrackSourceKind.LOCAL_SAF, localUri = "one", fileName = "Track.mp3", availability = TrackSourceAvailability.AVAILABLE),
            TrackSourceEntity(id = 2, trackId = 7, kind = TrackSourceKind.LOCAL_SAF, localUri = "two", fileName = "Track.mp3", availability = TrackSourceAvailability.AVAILABLE),
            TrackSourceEntity(id = 3, trackId = 8, kind = TrackSourceKind.LOCAL_SAF, localUri = "three", fileName = "Track.mp3", availability = TrackSourceAvailability.AVAILABLE),
        )
        assertEquals(listOf(1L), matchedLocalSourceIds(mapOf(remote to 7L), sources, mapOf("one" to 100, "two" to 99, "three" to 100)))
        assertTrue(matchedLocalSourceIds(emptyMap(), sources, mapOf("one" to 100)).isEmpty())
    }

    @Test
    fun `remote access uri keeps provider and remote identity`() {
        val first = remoteAccessUri("yandex_disk", "key\u001F/music/first.mp3")
        val second = remoteAccessUri("yandex_disk", "key\u001F/music/second.mp3")

        assertTrue(first.startsWith("remote://yandex_disk/"))
        assertNotEquals(first, second)
    }

    @Test
    fun `collection path derives its physical display and leaf name`() {
        assertEquals("sets/collection", collectionDisplayPath(null, "sets/collection"))
        assertEquals("BPM/sets/collection", collectionDisplayPath("BPM", "sets/collection"))
        assertEquals("BPM", collectionDisplayPath("BPM", ""))
        assertEquals(
            "BPM/wcs-collective111",
            collectionDisplayPath("BPM", "wcs-collective111"),
        )
        assertEquals(
            "BPM/wcs-collective111",
            collectionDisplayPath("BPM", "BPM/wcs-collective111"),
        )
        assertEquals("wcs-collective111", collectionLeafName("wcs-collective111"))
        assertEquals("sets/wcs-collective222", renamedCollectionPath("sets/wcs-collective111", "wcs-collective222"))
    }

    @Test
    fun `existing remote identity retains its track on refresh`() {
        val remote = file("Folder/Track.mp3")
        val source = TrackSourceEntity(
            trackId = 42,
            kind = TrackSourceKind.REMOTE_PROVIDER,
            providerId = remote.source.providerId,
            remoteId = remote.source.remoteId,
            fileName = remote.source.displayName,
        )
        assertEquals(42L, matchExistingRemoteSources(listOf(source), listOf(remote))[remote])
        assertTrue(matchExistingRemoteSources(listOf(source, source.copy(trackId = 43)), listOf(remote)).isEmpty())
    }

    @Test
    fun `sidecar-only source attaches to existing online collection`() {
        val sidecar = file("set.bpmmeta", ImportFileKind.SIDECAR)

        assertTrue(canAttachOnlineCollection(emptyList(), listOf(sidecar), hasExistingFolder = true))
        assertFalse(canAttachOnlineCollection(emptyList(), listOf(sidecar), hasExistingFolder = false))
    }

    private fun file(
        path: String,
        kind: ImportFileKind = ImportFileKind.AUDIO,
    ): PlannedFile = PlannedFile(
        source = RemoteFile("test", path, path.substringAfterLast('/')),
        relativePath = RelativeImportPath.of(path)!!,
        kind = kind,
    )

    private fun track(id: Long, path: String): TrackEntity = TrackEntity(
        id = id,
        folderId = 1,
        accessUri = "content://test/$id",
        relativePath = path,
        fileName = path.substringAfterLast('/'),
        title = path.substringAfterLast('/').substringBeforeLast('.'),
        artist = "",
        album = "",
        durationMs = 0,
        bpm = null,
        addedAtMs = 0,
    )
}
