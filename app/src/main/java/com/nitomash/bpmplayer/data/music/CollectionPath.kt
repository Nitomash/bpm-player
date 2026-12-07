package com.nitomash.bpmplayer.data.music

fun collectionDisplayPath(rootName: String?, storagePath: String): String {
    val path = storagePath.trim('/')
    val root = rootName.orEmpty().trim('/')
    return when {
        root.isBlank() -> path
        path.isBlank() -> root
        path == root || path.startsWith("$root/") -> path
        else -> "$root/$path"
    }
}

fun collectionLeafName(storagePath: String): String =
    storagePath.trim('/').substringAfterLast('/')

fun renamedCollectionPath(storagePath: String, newName: String): String {
    val parent = storagePath.trim('/').substringBeforeLast('/', "")
    return if (parent.isBlank()) newName else "$parent/$newName"
}
