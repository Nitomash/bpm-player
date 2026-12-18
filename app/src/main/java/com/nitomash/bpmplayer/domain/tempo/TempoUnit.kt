package com.nitomash.bpmplayer.domain.tempo

import kotlin.math.roundToInt

enum class TempoUnit(private val beatsPerUnit: Double) {
    BPM(1.0),
    BARS(4.0),
    ;

    fun fromBpm(bpm: Double): Double = bpm / beatsPerUnit

    fun toBpm(value: Double): Double = value * beatsPerUnit

    fun format(bpm: Double): String = fromBpm(bpm).roundToInt().toString()
}
