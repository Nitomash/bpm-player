package com.nitomash.bpmplayer.data.player

import kotlin.math.abs

internal class SeekCoordinator(
    private val settleToleranceMs: Long = DEFAULT_SETTLE_TOLERANCE_MS,
) {
    private var state: State = State.Idle

    fun request(trackId: Long, fraction: Float): SeekRequest {
        val request = SeekRequest(trackId, fraction.coerceIn(0f, 1f))
        state = State.Debouncing(request)
        return request
    }

    fun dispatch(): SeekRequest? {
        val request = (state as? State.Debouncing)?.request ?: return null
        state = State.AwaitingMedia(request)
        return request
    }

    fun onMediaReady(trackId: Long, seekable: Boolean): Action? {
        val request = (state as? State.AwaitingMedia)?.request ?: return null
        if (request.trackId != trackId) return null
        return if (seekable) {
            state = State.AwaitingConfirmation(request)
            Action.Apply(request)
        } else {
            state = State.AwaitingCache(request)
            Action.Cache(request)
        }
    }

    fun onCacheReady(trackId: Long): Action? {
        val request = (state as? State.AwaitingCache)?.request ?: return null
        if (request.trackId != trackId) return null
        state = State.AwaitingConfirmation(request)
        return Action.Reload(request)
    }

    fun displayPosition(trackId: Long, actualPositionMs: Long, durationMs: Long): Long {
        val request = state.requestOrNull?.takeIf { it.trackId == trackId }
            ?: return actualPositionMs
        val targetPosition = request.positionMs(durationMs)
        if (state is State.AwaitingConfirmation && abs(actualPositionMs - targetPosition) <= settleToleranceMs) {
            state = State.Idle
            return actualPositionMs
        }
        return targetPosition
    }

    fun isAwaitingCache(trackId: Long): Boolean =
        (state as? State.AwaitingCache)?.request?.trackId == trackId

    fun cancel() {
        state = State.Idle
    }

    internal data class SeekRequest(
        val trackId: Long,
        val fraction: Float,
    ) {
        fun positionMs(durationMs: Long): Long =
            (fraction * durationMs).toLong().coerceIn(0L, durationMs.coerceAtLeast(0L))
    }

    internal sealed interface Action {
        val request: SeekRequest

        data class Apply(override val request: SeekRequest) : Action
        data class Cache(override val request: SeekRequest) : Action
        data class Reload(override val request: SeekRequest) : Action
    }

    private sealed interface State {
        val requestOrNull: SeekRequest?

        data object Idle : State {
            override val requestOrNull: SeekRequest? = null
        }

        data class Debouncing(val request: SeekRequest) : State {
            override val requestOrNull: SeekRequest = request
        }

        data class AwaitingMedia(val request: SeekRequest) : State {
            override val requestOrNull: SeekRequest = request
        }

        data class AwaitingCache(val request: SeekRequest) : State {
            override val requestOrNull: SeekRequest = request
        }

        data class AwaitingConfirmation(val request: SeekRequest) : State {
            override val requestOrNull: SeekRequest = request
        }
    }

    private companion object {
        const val DEFAULT_SETTLE_TOLERANCE_MS = 1_000L
    }
}
