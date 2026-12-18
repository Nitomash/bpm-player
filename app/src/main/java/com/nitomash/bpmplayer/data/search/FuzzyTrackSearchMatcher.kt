package com.nitomash.bpmplayer.data.search

import com.github.terrakok.fuzzykot.Levenshtein
import com.nitomash.bpmplayer.domain.search.SearchMatcher

object FuzzyTrackSearchMatcher : SearchMatcher {
    override fun prepare(query: String): (String) -> Boolean = { text ->
        text.contains(query) ||
            (query.length >= MIN_FUZZY_LENGTH && Levenshtein.partialRatio(text, query) >= MIN_SCORE)
    }

    private const val MIN_FUZZY_LENGTH = 4
    private const val MIN_SCORE = 80
}
