package com.nitomash.bpmplayer.data.bpm

import com.nitomash.bpmplayer.data.db.entity.TrackEntity

fun massBpmConflicts(items: List<MassBpmItem>, tracks: List<TrackEntity>): List<Long> {
    val current = tracks.associateBy { it.id }
    return items.filter { item ->
        val track = current[item.trackId]
        track == null || track.bpm != item.originalBpm || track.bpmSource != item.originalSource
    }.map { it.trackId }
}

fun massBpmOriginalConflicts(before: List<MassBpmOriginal>, now: List<MassBpmOriginal>): List<Long> {
    val old = before.associateBy { it.selectedId to it.trackId }
    val current = now.associateBy { it.selectedId to it.trackId }
    return (old.keys + current.keys).filter { old[it] != current[it] }.map { it.second }.distinct()
}

fun pendingMassBpmItems(items: List<MassBpmItem>): List<MassBpmItem> =
    items.filter { it.state == "waiting" || it.state == "detecting" }

fun sortMassBpmTracks(tracks: List<TrackEntity>): List<TrackEntity> =
    tracks.sortedWith(compareBy<TrackEntity> { it.folderId }.thenBy { it.title.trim().lowercase() }.thenBy { it.id })

fun orderMassBpmItems(items: List<MassBpmItem>, tracks: List<TrackEntity>): List<MassBpmItem> {
    val itemsById = items.associateBy { it.trackId }
    val ordered = sortMassBpmTracks(tracks).mapNotNull { itemsById[it.id] }
    val orderedIds = ordered.mapTo(hashSetOf()) { it.trackId }
    return ordered + items.filter { it.trackId !in orderedIds }
}
