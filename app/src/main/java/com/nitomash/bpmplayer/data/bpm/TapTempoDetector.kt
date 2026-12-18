package com.nitomash.bpmplayer.data.bpm

import com.nitomash.bpmplayer.domain.tempo.TempoUnit

class TapTempoDetector(private val unit: TempoUnit) {
    private val detector = TapBpmDetector(seriesGapMs = if (unit == TempoUnit.BARS) 12000 else 3000)

    val tapCount: Int get() = detector.tapCount

    fun tap(timestampMs: Long): Double? = detector.tapPrecise(timestampMs)?.let(unit::toBpm)
}
