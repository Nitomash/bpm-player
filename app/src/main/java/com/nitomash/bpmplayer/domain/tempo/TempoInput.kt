package com.nitomash.bpmplayer.domain.tempo

data class TempoInput(
    val text: String,
    val bpm: Double?,
    val unit: TempoUnit,
) {
    fun edit(value: String, currentUnit: TempoUnit): TempoInput = TempoInput(
        text = value,
        bpm = value.trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.let(currentUnit::toBpm),
        unit = currentUnit,
    )

    fun inUnit(newUnit: TempoUnit): TempoInput = when {
        unit == newUnit -> this
        bpm != null -> copy(text = newUnit.format(bpm), unit = newUnit)
        else -> copy(unit = newUnit)
    }

    companion object {
        fun fromBpm(bpm: Double?, unit: TempoUnit): TempoInput =
            TempoInput(bpm?.let(unit::format) ?: "", bpm, unit)
    }
}
