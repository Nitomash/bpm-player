package com.nitomash.bpmplayer.data.player

import android.content.Context
import android.media.MediaDataSource
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@androidx.annotation.OptIn(UnstableApi::class)
@Singleton
class PlaybackCache @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val cache = SimpleCache(
        File(context.cacheDir, "playback-media"),
        LeastRecentlyUsedCacheEvictor(MAX_BYTES),
        StandaloneDatabaseProvider(context),
    )

    private val dataSourceFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(context))

    val mediaSourceFactory = DefaultMediaSourceFactory(context).setDataSourceFactory(dataSourceFactory)

    fun newFullCacheWriter(uri: String, cacheKey: String): CacheWriter =
        CacheWriter(
            dataSourceFactory.createDataSourceForDownloading(),
            DataSpec.Builder()
                .setUri(uri)
                .setKey(cacheKey)
                .build(),
            null,
            null,
        )

    suspend fun prefetch(uri: String, cacheKey: String) = withContext(Dispatchers.IO) {
        CacheWriter(
            dataSourceFactory.createDataSourceForDownloading(),
            DataSpec.Builder()
                .setUri(uri)
                .setKey(cacheKey)
                .setLength(PREFETCH_BYTES)
                .build(),
            null,
            null,
        ).cache()
    }

    fun remove(trackId: Long) {
        cache.removeResource(cacheKey(trackId))
    }

    fun cacheKey(trackId: Long): String = "track-$trackId"

    fun cachedMediaDataSource(trackId: Long): MediaDataSource {
        val key = cacheKey(trackId)
        val sourceFactory = CacheDataSource.Factory().setCache(cache)
        return object : MediaDataSource() {
            private var bytesRead = 0L

            override fun getSize(): Long = ContentMetadata.getContentLength(cache.getContentMetadata(key))

            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (size == 0) return 0
                val length = getSize()
                if (length >= 0 && position >= length) return -1
                if (position < 0 || position >= PREFETCH_BYTES) throw IOException("Cache read limit reached")
                if (bytesRead >= PREFETCH_BYTES * 2) throw IOException("Cache read budget exhausted")
                val requested = minOf(size.toLong(), PREFETCH_BYTES - position)
                val cached = cache.getCachedLength(key, position, requested)
                if (cached <= 0) throw IOException("Data is not cached")
                val source = sourceFactory.createDataSource()
                return try {
                    source.open(
                        DataSpec.Builder()
                            .setUri(Uri.EMPTY)
                            .setKey(key)
                            .setPosition(position)
                            .setLength(cached)
                            .build(),
                    )
                    source.read(buffer, offset, cached.toInt()).also { if (it > 0) bytesRead += it }
                } finally {
                    source.close()
                }
            }

            override fun close() = Unit
        }
    }

    private companion object {
        const val MAX_BYTES = 256L * 1024L * 1024L
        const val PREFETCH_BYTES = 8L * 1024L * 1024L
    }
}
