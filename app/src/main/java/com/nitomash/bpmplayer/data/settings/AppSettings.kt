package com.nitomash.bpmplayer.data.settings

import androidx.media3.common.Player
import com.nitomash.bpmplayer.data.bpm.PcmBpmDetector
import com.nitomash.bpmplayer.data.playlist.PlaylistListSort
import com.nitomash.bpmplayer.domain.playlist.PlaylistOrder

data class AppSettings(
    val schemaVersion: Int = SCHEMA_VERSION,
    val tempoInBars: Boolean = false,
    val detectorMinBpm: Double = PcmBpmDetector.DEFAULT_MIN_BPM,
    val detectorMaxBpm: Double = PcmBpmDetector.DEFAULT_MAX_BPM,
    val playlistListSort: PlaylistListSort = PlaylistListSort.DATE_MODIFIED,
    val playbackProcessingEnabled: Boolean = false,
    val playbackLimitSeconds: Int = 90,
    val playbackGapSeconds: Int = 10,
    val playbackStartDelayEnabled: Boolean = false,
    val playbackStartDelaySeconds: Int = 10,
    val tempoAdjustmentEnabled: Boolean = false,
    val tempoAdjustmentPosition: Float = 0f,
    val suppressBpmPromptAfterScan: Boolean = false,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val generatorOrder: PlaylistOrder = PlaylistOrder.RANDOM,
    val betaIntroAccepted: Boolean = false,
    val testerBeacons: Set<String> = emptySet(),
) {
    companion object {
        const val SCHEMA_VERSION = 1
        const val BPM_LIMIT_MIN = 20.0
        const val BPM_LIMIT_MAX = 300.0
        const val BPM_STEP = 1.0
        const val PLAYBACK_LIMIT_MAX = 3600
        const val PLAYBACK_GAP_MAX = 600
        const val PLAYBACK_START_DELAY_MAX = 600
    }
}
