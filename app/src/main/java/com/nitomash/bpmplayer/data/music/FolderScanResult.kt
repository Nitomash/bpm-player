package com.nitomash.bpmplayer.data.music

data class FolderScanResult(
    val folderId: Long,
    val newUndefinedTracks: Int,
    val addedTracks: Int = 0,
)
