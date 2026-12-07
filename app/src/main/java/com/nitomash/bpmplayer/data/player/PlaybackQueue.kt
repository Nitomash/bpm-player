package com.nitomash.bpmplayer.data.player

data class PlaybackQueue(
    val source: List<PlayerTrack>,
    val order: List<PlayerTrack>,
    val index: Int,
) {
    val current: PlayerTrack?
        get() = order.getOrNull(index)

    val size: Int
        get() = order.size

    fun moveTo(newIndex: Int): PlaybackQueue {
        if (order.isEmpty()) return copy(index = 0)
        return copy(index = newIndex.coerceIn(0, order.lastIndex))
    }

    fun withDurationIfUnknown(trackId: Long, durationMs: Long): PlaybackQueue {
        if (durationMs <= 0L) return this
        fun List<PlayerTrack>.updated() = map {
            if (it.trackId == trackId && it.durationMs <= 0L) it.copy(durationMs = durationMs) else it
        }
        return copy(source = source.updated(), order = order.updated())
    }

    companion object {
        val Empty = PlaybackQueue(emptyList(), emptyList(), 0)
    }
}
