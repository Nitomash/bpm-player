package com.nitomash.bpmplayer.data.linkimport

import com.nitomash.bpmplayer.domain.linkimport.ImportDestination
import com.nitomash.bpmplayer.domain.linkimport.ImportEntry
import com.nitomash.bpmplayer.domain.linkimport.ImportNameKey
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.UUID

internal fun temporaryFileName(name: String, operationId: String): String = ".$name.$operationId.part"

internal suspend fun removeInterruptedTemporaryFile(
    destination: ImportDestination,
    parent: String,
    name: String,
    operationId: String,
    children: List<ImportEntry>? = null,
): Boolean {
    val temporaryName = temporaryFileName(name, operationId)
    val matches = (children ?: destination.listChildren(parent)).filter { ImportNameKey.matches(it.name, temporaryName) }
    if (matches.size > 1) throw PublicLinkException.Protocol("ambiguous temporary file")
    if (matches.isNotEmpty() && !destination.delete(matches.single().uri)) {
        throw PublicLinkException.Protocol("cannot remove interrupted temporary file")
    }
    return matches.isNotEmpty()
}

internal suspend fun restoreInterruptedPublication(
    destination: ImportDestination,
    parent: String,
    name: String,
    children: List<ImportEntry>? = null,
): Boolean {
    val targetExists = if (children == null) {
        destination.findChild(parent, name) != null
    } else {
        children.any { ImportNameKey.matches(it.name, name) }
    }
    if (targetExists) return false
    val prefix = ".$name."
    val backups = (children ?: destination.listChildren(parent)).filter { entry ->
        val id = entry.name.removePrefix(prefix).removeSuffix(".backup")
        entry.name.startsWith(prefix) && entry.name.endsWith(".backup") &&
            runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)
    }
    if (backups.isEmpty()) return false
    if (backups.size != 1 || !destination.rename(backups.single().uri, name)) {
        throw PublicLinkException.Protocol("cannot restore preserved file")
    }
    if (destination.findChild(parent, name) == null) {
        throw PublicLinkException.Protocol("cannot locate restored file")
    }
    return true
}

internal suspend fun publishDownloadedFile(
    destination: ImportDestination,
    parent: String,
    temporary: String,
    name: String,
    existing: String?,
): String = withContext(NonCancellable) {
    val backupName = ".$name.${UUID.randomUUID()}.backup"
    var backup: String? = null
    if (existing != null) {
        if (!destination.rename(existing, backupName)) {
            throw PublicLinkException.Protocol("cannot preserve existing file")
        }
        backup = destination.findChild(parent, backupName)
            ?: throw PublicLinkException.Protocol("cannot locate preserved file")
    }
    if (!destination.rename(temporary, name)) {
        if (backup != null && !destination.rename(backup, name)) {
            throw PublicLinkException.Protocol("cannot publish file or restore preserved file")
        }
        throw PublicLinkException.Protocol("cannot publish downloaded file")
    }
    val published = destination.findChild(parent, name)
        ?: throw PublicLinkException.Protocol("cannot locate published file")
    if (backup != null) destination.delete(backup)
    published
}
