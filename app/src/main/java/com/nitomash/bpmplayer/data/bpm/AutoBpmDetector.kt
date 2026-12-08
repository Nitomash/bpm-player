package com.nitomash.bpmplayer.data.bpm

import android.content.Context
import android.net.Uri
import android.util.Log
import com.nitomash.bpmplayer.data.db.entity.BpmSource
import com.nitomash.bpmplayer.data.music.PlaybackResource
import com.nitomash.bpmplayer.data.music.TrackContentResolver
import com.nitomash.bpmplayer.data.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

class AutoBpmDetector(
    private val context: Context,
    private val audioDecoder: BpmAudioDecoder,
    private val pcmBpmDetector: PcmBpmDetector,
    private val settingsRepository: SettingsRepository,
    private val trackContentResolver: TrackContentResolver,
    private val dispatcher: CoroutineDispatcher,
    private val semaphore: Semaphore,
) {
    suspend fun detect(
        trackId: Long,
        savedBpm: Double? = null,
        savedSource: BpmSource? = null,
        isActive: () -> Boolean = { true },
    ): BpmDetectionResult =
        withContext(dispatcher) {
            semaphore.withPermit { detectWithinPermit(trackId, savedBpm, savedSource, isActive) }
        }

    private suspend fun detectWithinPermit(
        trackId: Long,
        savedBpm: Double?,
        savedSource: BpmSource?,
        isActive: () -> Boolean,
    ): BpmDetectionResult {
        val settings = settingsRepository.current()
        val label = "track-$trackId"
        val resource = try {
            trackContentResolver.resolvePlayback(trackId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return BpmDetectionResult.Failure(BpmDetectionFailure.SOURCE_UNAVAILABLE)
        }
        if (resource !is PlaybackResource.Uri) {
            return BpmDetectionResult.Failure(BpmDetectionFailure.SOURCE_UNAVAILABLE)
        }
        val pcm = try {
            audioDecoder.decode(context, Uri.parse(resource.value), resource.isRemote)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("BpmDetect", "decode internal error: $label ${e.message}")
            return BpmDetectionResult.Failure(BpmDetectionFailure.INTERNAL_ERROR)
        }
        if (pcm == null) {
            Log.w("BpmDetect", "decode failed for $label")
            return BpmDetectionResult.Failure(BpmDetectionFailure.DECODE_FAILED)
        }
        val result = pcmBpmDetector.detect(
            samples = pcm.samples,
            sampleRate = pcm.sampleRate,
            minBpm = settings.detectorMinBpm,
            maxBpm = settings.detectorMaxBpm,
            isActive = isActive,
            label = label,
        )

        return result
    }
}
