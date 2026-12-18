package com.nitomash.bpmplayer.ui.common

import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.domain.search.SearchMatcher
import com.nitomash.bpmplayer.data.search.FuzzyTrackSearchMatcher

class TrackIndex internal constructor(
    private val tracks: List<TrackEntity>,
    private val keys: Array<String>,
    private val matcher: SearchMatcher,
) {

    val size: Int get() = tracks.size

    fun query(rawQuery: String): List<TrackEntity> {
        val needle = titleKey(rawQuery)
        if (needle.isEmpty()) return tracks
        val matches = matcher.prepare(needle)
        val matched = ArrayList<TrackEntity>()
        keys.forEachIndexed { index, key ->
            if (matches(key)) matched += tracks[index]
        }
        return matched
    }
}

fun buildIndex(tracks: List<TrackEntity>, matcher: SearchMatcher = FuzzyTrackSearchMatcher): TrackIndex =
    TrackIndex(tracks, Array(tracks.size) { titleKey(tracks[it].title) }, matcher)

fun titleKey(value: String): String = value.trim().lowercase()
