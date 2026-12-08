package com.nitomash.bpmplayer.data.music

import com.nitomash.bpmplayer.data.db.entity.BpmSource
import com.nitomash.bpmplayer.data.db.entity.TrackEntity

fun planBpmUpdates(
    selected: List<TrackEntity>,
    candidates: List<TrackEntity>,
    values: Map<Long, Double>,
    source: BpmSource,
): List<Pair<Long, Double>> {
    val byKey = candidates.groupBy { it.folderId to it.duplicateKey }
    val changes = LinkedHashMap<Long, Double>()
    selected.forEach { track ->
        byKey[track.folderId to track.duplicateKey].orEmpty().forEach { candidate ->
            if (durationsCompatible(track.durationMs, candidate.durationMs)) {
                changes[candidate.id] = values.getValue(track.id)
            }
        }
    }
    val currentById = candidates.associateBy { it.id }
    return changes.filter { (id, value) ->
        val current = currentById.getValue(id)
        current.bpm != value || current.bpmSource != source
    }.toList()
}

fun planMissingBpm(tracks: List<TrackEntity>): List<Pair<TrackEntity, TrackEntity>> {
    val byKey = tracks.groupBy { it.folderId to it.duplicateKey }
    return tracks.filter { it.bpm == null }.mapNotNull { target ->
        val source = byKey[target.folderId to target.duplicateKey].orEmpty()
            .asSequence()
            .filter { it.bpm != null && durationsCompatible(target.durationMs, it.durationMs) }
            .minByOrNull { it.relativePath }
        source?.let { target to it }
    }
}
