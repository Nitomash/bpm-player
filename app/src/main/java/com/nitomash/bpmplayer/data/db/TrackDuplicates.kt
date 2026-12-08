package com.nitomash.bpmplayer.data.db

import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.data.music.durationsCompatible
import java.text.Normalizer
import java.util.Locale

fun trackDuplicateKey(fileName: String): String =
    Normalizer.normalize(fileName.trim(), Normalizer.Form.NFC).lowercase(Locale.ROOT)

fun firstTrackOccurrences(tracks: List<TrackEntity>): List<TrackEntity> {
    val selected = LinkedHashMap<TrackIdentityKey, TrackEntity>()
    tracks.forEach { track ->
        val key = TrackIdentityKey(track.folderId, trackDuplicateKey(track.fileName))
        val current = selected[key]
        if (current == null || track.relativePath < current.relativePath) {
            selected[key] = track
        }
    }
    val candidates = tracks.groupBy { TrackIdentityKey(it.folderId, trackDuplicateKey(it.fileName)) }
    return selected.map { (key, representative) ->
        val bpmTrack = representative.takeIf { it.bpm != null } ?: candidates.getValue(key)
            .filter { it.bpm != null && durationsCompatible(representative.durationMs, it.durationMs) }
            .minByOrNull { it.relativePath }
        if (bpmTrack == null) representative else representative.copy(bpm = bpmTrack.bpm, bpmSource = bpmTrack.bpmSource)
    }
}

private data class TrackIdentityKey(
    val folderId: Long,
    val fileNameKey: String,
)
