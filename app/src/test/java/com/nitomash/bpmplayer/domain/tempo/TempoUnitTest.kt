package com.nitomash.bpmplayer.domain.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TempoUnitTest {
    @Test
    fun convertsWithoutRoundingAndFormatsOnlyAtTheEnd() {
        assertEquals(31.4, TempoUnit.BARS.fromBpm(125.6), 0.000001)
        assertEquals(125.6, TempoUnit.BARS.toBpm(31.4), 0.000001)
        assertEquals("31", TempoUnit.BARS.format(125.6))
        assertEquals("32", TempoUnit.BARS.format(126.0))
        assertEquals("126", TempoUnit.BPM.format(125.6))
    }

    @Test
    fun switchingUnitsPreservesTheExactValueUntilEdited() {
        val bpm = TempoInput.fromBpm(125.6, TempoUnit.BPM)
        val bars = bpm.inUnit(TempoUnit.BARS)
        assertEquals("31", bars.text)
        assertEquals(125.6, bars.bpm!!, 0.000001)
        assertEquals("126", bars.inUnit(TempoUnit.BPM).text)
        val edited = bars.edit("32", TempoUnit.BARS)
        assertEquals(128.0, edited.bpm!!, 0.000001)
    }

    @Test
    fun invalidDraftIsNotInterpretedAsAnotherUnit() {
        val draft = TempoInput.fromBpm(null, TempoUnit.BPM).edit("1.", TempoUnit.BPM)
        val invalid = draft.edit("1.x", TempoUnit.BPM).inUnit(TempoUnit.BARS)
        assertEquals("1.x", invalid.text)
        assertNull(invalid.bpm)
        assertEquals(124.0, invalid.edit("31", TempoUnit.BARS).bpm!!, 0.000001)
    }
}
