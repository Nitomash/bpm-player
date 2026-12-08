package com.nitomash.bpmplayer.data.music

import com.nitomash.bpmplayer.data.db.entity.BpmSource
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.data.db.trackDuplicateKey
import kotlin.math.abs

data class SidecarSource(
    val directoryPath: String,
    val records: List<SidecarTrackRecord>,
)

data class SidecarPatch(
    val trackId: Long,
    val title: String?,
    val artist: String?,
    val durationMs: Long?,
    val bpm: Double?,
    val source: BpmSource?,
    val tags: List<SidecarTag>?,
)

fun mergeSidecarSources(sources: List<SidecarSource>): List<SidecarTrackRecord> {
    val records = mutableListOf<SidecarTrackRecord>()
    sources.filter { it.directoryPath.isNotEmpty() }.forEach { source ->
        val prefix = normalizePath(source.directoryPath).trimEnd('/')
        source.records.forEach { record ->
            val legacyPath = record.legacyPath
            records += if (!prefix.isEmpty() && legacyPath != null) {
                record.copy(legacyPath = "$prefix/${normalizePath(legacyPath).trimStart('/')}")
            } else {
                record
            }
        }
    }
    sources.filter { it.directoryPath.isEmpty() }.forEach { source ->
        records += source.records
    }
    return records
}

fun planImport(
    tracks: List<TrackEntity>,
    records: List<SidecarTrackRecord>,
): List<SidecarPatch> {
    val tracksByKey = tracks.groupBy { trackDuplicateKey(it.fileName) }
    val byTrackId = LinkedHashMap<Long, SidecarPatch>()
    records.forEach { record ->
        val candidates = tracksByKey[trackDuplicateKey(record.fileName)].orEmpty()
            .filter { durationsCompatible(it.durationMs, record.durationMs) }
        candidates.forEach { track ->
            val patch = buildPatch(track, record).let {
                if (candidates.size == 1) it else it.copy(title = null, artist = null, durationMs = null, tags = null)
            }
            val current = byTrackId[track.id]
            byTrackId[track.id] = if (current == null) patch else mergePatches(current, patch)
        }
    }
    return byTrackId.values.toList()
}

fun countImportedTracks(tracks: List<TrackEntity>, patches: List<SidecarPatch>): Int {
    val matchedIds = patches.mapTo(HashSet()) { it.trackId }
    return tracks.asSequence()
        .filter { it.id in matchedIds }
        .map { it.folderId to trackDuplicateKey(it.fileName) }
        .distinct()
        .count()
}

private fun mergePatches(current: SidecarPatch, next: SidecarPatch): SidecarPatch = SidecarPatch(
    trackId = current.trackId,
    title = next.title?.takeIf { it.isNotBlank() } ?: current.title,
    artist = next.artist?.takeIf { it.isNotBlank() } ?: current.artist,
    durationMs = next.durationMs?.takeIf { it > 0 } ?: current.durationMs,
    bpm = next.bpm ?: current.bpm,
    source = if (next.bpm != null) next.source else current.source,
    tags = next.tags?.takeIf { it.isNotEmpty() } ?: current.tags ?: next.tags,
)

fun durationsCompatible(first: Long, second: Long?): Boolean {
    if (first <= 0 || second == null || second <= 0) return true
    return abs(first - second) <= DURATION_TOLERANCE_MS
}

private fun buildPatch(track: TrackEntity, record: SidecarTrackRecord): SidecarPatch = SidecarPatch(
    trackId = track.id,
    title = record.title,
    artist = record.artist,
    durationMs = record.durationMs?.takeIf { it > 0 && track.durationMs <= 0 },
    bpm = record.bpm?.takeIf { it in 1.0..999.0 },
    source = record.source.takeIf { record.bpm != null && record.bpm in 1.0..999.0 },
    tags = record.tags,
)

fun trackToRecord(
    track: TrackEntity,
    tags: List<SidecarTag>,
): SidecarTrackRecord = SidecarTrackRecord(
    fileName = track.fileName,
    title = track.title.takeIf { it.isNotEmpty() },
    artist = track.artist.takeIf { it.isNotEmpty() },
    durationMs = track.durationMs.takeIf { it > 0 },
    bpm = track.bpm,
    source = track.bpmSource,
    tags = tags.takeIf { it.isNotEmpty() },
)

private const val DURATION_TOLERANCE_MS = 2_000L
