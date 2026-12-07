package com.nitomash.bpmplayer.data.music

import com.nitomash.bpmplayer.domain.linkimport.SupportedImportFormats
import com.nitomash.bpmplayer.domain.linkimport.ImportNameKey

internal fun normalizedTrackPath(path: String): String = path.split('/')
    .joinToString("/") { ImportNameKey.of(it.trim()).lowercase() }

internal fun uniqueNormalizedPathMatches(existingPaths: Collection<String>, scannedPaths: Collection<String>): Map<String, String> {
    val existing = existingPaths.groupBy(::normalizedTrackPath)
    val scanned = scannedPaths.groupBy(::normalizedTrackPath)
    return scanned.mapNotNull { (key, paths) ->
        val old = existing[key].orEmpty()
        if (old.size == 1 && paths.size == 1) paths.single() to old.single() else null
    }.toMap()
}

internal fun staleTrackPaths(
    existingPaths: Collection<String>,
    scannedPaths: Set<String>,
): Set<String> {
    val unsupported = existingPaths.filterNot { path ->
        SupportedImportFormats.isSupportedAudioExtension(path.substringAfterLast('/'))
    }
    return (existingPaths.toSet() - scannedPaths) + unsupported
}
