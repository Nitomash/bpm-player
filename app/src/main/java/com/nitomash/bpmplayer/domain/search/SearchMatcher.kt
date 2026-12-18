package com.nitomash.bpmplayer.domain.search

fun interface SearchMatcher {
    fun prepare(query: String): (String) -> Boolean
}
