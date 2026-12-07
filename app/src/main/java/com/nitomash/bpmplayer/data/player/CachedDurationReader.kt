package com.nitomash.bpmplayer.data.player

import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

class CachedDurationReader @Inject constructor(
    private val playbackCache: PlaybackCache,
) {
    suspend fun read(trackId: Long): Long? = withContext(Dispatchers.IO) {
        runCatching {
            playbackCache.cachedMediaDataSource(trackId).use { source ->
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(source)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull()
                        ?.takeIf { it > 0L }
                } finally {
                    retriever.release()
                }
            }
        }.getOrNull()
    }
}
