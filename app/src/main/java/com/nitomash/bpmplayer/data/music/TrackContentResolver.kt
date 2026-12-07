package com.nitomash.bpmplayer.data.music

import android.content.Context
import android.net.Uri
import com.nitomash.bpmplayer.data.db.dao.TrackDao
import com.nitomash.bpmplayer.data.db.dao.TrackSourceDao
import com.nitomash.bpmplayer.data.db.entity.LocalSourceRole
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.data.db.entity.TrackSourceAvailability
import com.nitomash.bpmplayer.data.db.entity.TrackSourceEntity
import com.nitomash.bpmplayer.data.db.entity.TrackSourceKind
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkProviderRegistry
import com.nitomash.bpmplayer.domain.linkimport.RemoteFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

sealed interface LocalPlaybackResource {
    data class Uri(val value: String) : LocalPlaybackResource
    data object Missing : LocalPlaybackResource
}

sealed interface PlaybackResource {
    data class Uri(val value: String, val isRemote: Boolean) : PlaybackResource
    data object Missing : PlaybackResource
}

sealed interface TrackResource {
    data class Local(val uri: String, val sourceId: Long? = null) : TrackResource
    data class Remote(val file: RemoteFile) : TrackResource
}

@Singleton
class TrackContentResolver @Inject constructor(
    @ApplicationContext private val context: Context,
    private val trackDao: TrackDao,
    private val trackSourceDao: TrackSourceDao,
    private val providers: PublicLinkProviderRegistry,
) {

    suspend fun resolveLocalPlayback(trackId: Long): LocalPlaybackResource {
        val track = trackDao.getById(trackId) ?: return LocalPlaybackResource.Missing
        return resolveLocalPlayback(track, trackSourceDao.getByTrackId(trackId))
    }

    suspend fun resolvePlayback(trackId: Long): PlaybackResource {
        resolveResources(trackId).forEach { resource ->
            when (resource) {
                is TrackResource.Local -> {
                    if (canOpen(resource.uri)) {
                        return PlaybackResource.Uri(resource.uri, isRemote = false)
                    }
                    resource.sourceId?.let { sourceId ->
                        trackSourceDao.updateAvailability(sourceId, TrackSourceAvailability.MISSING)
                    }
                }

                is TrackResource.Remote -> {
                    val provider = providers.findById(resource.file.providerId) ?: return@forEach
                    return PlaybackResource.Uri(
                        value = provider.resolvePlaybackUrl(resource.file),
                        isRemote = true,
                    )
                }
            }
        }
        return PlaybackResource.Missing
    }

    suspend fun resolveResources(trackId: Long): List<TrackResource> {
        val track = trackDao.getById(trackId) ?: return emptyList()
        val sources = trackSourceDao.getByTrackId(trackId)
        return resolveTrackResources(track, sources)
    }

    private suspend fun canOpen(uri: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.use { true } ?: false
        }.getOrDefault(false)
    }
}

internal fun resolveTrackResources(
    track: TrackEntity,
    sources: List<TrackSourceEntity>,
): List<TrackResource> = buildList {
    localSourcesInPlaybackOrder(sources).forEach { source ->
        source.localUri?.let { uri -> add(TrackResource.Local(uri, source.id.takeIf { it > 0L })) }
    }
    track.accessUri.takeIf { it.isNotBlank() && !it.startsWith("remote://") }?.let { uri ->
        if (none { it is TrackResource.Local && it.uri == uri }) add(TrackResource.Local(uri))
    }
    sources.filter {
        it.kind == TrackSourceKind.REMOTE_PROVIDER &&
            it.availability == TrackSourceAvailability.AVAILABLE &&
            !it.providerId.isNullOrBlank() &&
            !it.remoteId.isNullOrBlank()
    }.sortedBy { it.id }.forEach { source ->
        add(
            TrackResource.Remote(
                RemoteFile(
                    providerId = source.providerId.orEmpty(),
                    remoteId = source.remoteId.orEmpty(),
                    displayName = source.fileName,
                    modifiedAtMs = source.modifiedAtMs,
                    sizeBytes = source.sizeBytes,
                ),
            ),
        )
    }
}

internal fun resolveLocalPlayback(
    track: TrackEntity,
    sources: List<TrackSourceEntity>,
): LocalPlaybackResource {
    val uri = localSourcesInPlaybackOrder(sources).firstOrNull()?.localUri ?: track.accessUri
    return uri?.takeIf(String::isNotBlank)?.let(LocalPlaybackResource::Uri)
        ?: LocalPlaybackResource.Missing
}
private fun localSourcesInPlaybackOrder(sources: List<TrackSourceEntity>): List<TrackSourceEntity> =
    sources.filter {
        it.kind == TrackSourceKind.LOCAL_SAF &&
            it.availability == TrackSourceAvailability.AVAILABLE &&
            !it.localUri.isNullOrBlank()
    }.sortedWith(
        compareBy<TrackSourceEntity> {
            when (it.localRole) {
                LocalSourceRole.OFFLINE_COPY -> 0
                LocalSourceRole.INDEXED -> 1
                null -> 2
            }
        }.thenBy { it.id },
    )
