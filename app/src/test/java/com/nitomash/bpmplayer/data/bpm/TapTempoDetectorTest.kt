package com.nitomash.bpmplayer.data.bpm

import com.nitomash.bpmplayer.domain.tempo.TempoUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TapTempoDetectorTest {
    @Test
    fun `one bar tap corresponds to four beats`() {
        val detector = TapTempoDetector(TempoUnit.BARS)
        assertNull(detector.tap(0))
        assertEquals(120.0, detector.tap(2000)!!, 0.000001)
    }

    @Test
    fun `slow bar taps remain in one series`() {
        val detector = TapTempoDetector(TempoUnit.BARS)
        detector.tap(0)
        assertEquals(32.0, detector.tap(7500)!!, 0.000001)
        assertEquals(2, detector.tapCount)
    }

    @Test
    fun `bpm mode preserves precision and original timeout`() {
        val detector = TapTempoDetector(TempoUnit.BPM)
        detector.tap(0)
        assertEquals(60000.0 / 350.0, detector.tap(350)!!, 0.000001)
        assertNull(detector.tap(3351))
    }
}
