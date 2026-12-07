package com.nitomash.bpmplayer.data.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeekCoordinatorTest {

    @Test
    fun `last request is the only request dispatched`() {
        val coordinator = SeekCoordinator()

        coordinator.request(trackId = 1L, fraction = 0.2f)
        coordinator.request(trackId = 1L, fraction = 0.8f)

        assertEquals(SeekCoordinator.SeekRequest(1L, 0.8f), coordinator.dispatch())
        assertNull(coordinator.dispatch())
    }

    @Test
    fun `seekable media applies only after the request is dispatched`() {
        val coordinator = SeekCoordinator()
        coordinator.request(trackId = 1L, fraction = 0.5f)

        assertNull(coordinator.onMediaReady(trackId = 1L, seekable = true))

        coordinator.dispatch()
        assertEquals(
            SeekCoordinator.Action.Apply(SeekCoordinator.SeekRequest(1L, 0.5f)),
            coordinator.onMediaReady(trackId = 1L, seekable = true),
        )
    }

    @Test
    fun `non seekable media waits for cache then reloads`() {
        val coordinator = SeekCoordinator()
        coordinator.request(trackId = 1L, fraction = 0.5f)
        coordinator.dispatch()

        assertEquals(
            SeekCoordinator.Action.Cache(SeekCoordinator.SeekRequest(1L, 0.5f)),
            coordinator.onMediaReady(trackId = 1L, seekable = false),
        )
        assertEquals(
            SeekCoordinator.Action.Reload(SeekCoordinator.SeekRequest(1L, 0.5f)),
            coordinator.onCacheReady(trackId = 1L),
        )
    }

    @Test
    fun `old player position stays hidden until a dispatched seek is confirmed`() {
        val coordinator = SeekCoordinator()
        coordinator.request(trackId = 1L, fraction = 0.8f)

        assertEquals(80_000L, coordinator.displayPosition(1L, actualPositionMs = 10_000L, durationMs = 100_000L))
        coordinator.dispatch()
        coordinator.onMediaReady(trackId = 1L, seekable = true)

        assertEquals(80_000L, coordinator.displayPosition(1L, actualPositionMs = 10_000L, durationMs = 100_000L))
        assertEquals(79_500L, coordinator.displayPosition(1L, actualPositionMs = 79_500L, durationMs = 100_000L))
        assertEquals(79_600L, coordinator.displayPosition(1L, actualPositionMs = 79_600L, durationMs = 100_000L))
    }

    @Test
    fun `cancel restores actual playback position`() {
        val coordinator = SeekCoordinator()
        coordinator.request(trackId = 1L, fraction = 0.8f)

        coordinator.cancel()

        assertEquals(10_000L, coordinator.displayPosition(1L, actualPositionMs = 10_000L, durationMs = 100_000L))
    }
}
