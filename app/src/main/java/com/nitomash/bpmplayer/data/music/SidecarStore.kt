package com.nitomash.bpmplayer.data.music

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SidecarStore @Inject constructor(
    private val contentResolver: ContentResolver,
    private val scanner: FolderScanner,
) {

    suspend fun readFileRecords(uri: Uri): List<SidecarTrackRecord>? = withContext(Dispatchers.IO) {
        readText(uri)
            ?.let(SidecarCodec::decode)
            ?.records
    }

    suspend fun writeContent(uri: Uri, content: String): Boolean = withContext(Dispatchers.IO) {
        try {
            contentResolver.openOutputStream(uri, "wt")?.use { output ->
                output.write(content.toByteArray(Charsets.UTF_8))
                output.flush()
                true
            } ?: false
        } catch (e: Exception) {
            Log.w(TAG, "write failed for $uri", e)
            false
        }
    }

    suspend fun readAllSources(treeUri: Uri): List<SidecarSource> = withContext(Dispatchers.IO) {
        scanner.findSidecarDocs(treeUri).sortedWith(compareBy<SidecarDoc> { it.directoryPath.isEmpty() }
            .thenBy { it.directoryPath }.thenBy { it.uri.toString() }).mapNotNull { doc ->
            val records = readFileRecords(doc.uri) ?: return@mapNotNull null
            SidecarSource(directoryPath = doc.directoryPath, records = records)
        }
    }

    suspend fun writeSidecar(
        treeUri: Uri,
        folderName: String,
        records: List<SidecarTrackRecord>,
    ) {
        withContext(Dispatchers.IO) {
            val baseName = sanitizeFileName(folderName)
            val fileName = "$baseName.$SIDECAR_EXTENSION"
            val operationId = UUID.randomUUID().toString()
            val tmpName = ".$fileName.$operationId.tmp"
            val backupName = ".$fileName.$operationId.backup"
            try {
                val children = scanner.listChildren(treeUri)
                var existing = children.firstOrNull { it.second == fileName }?.first
                if (existing == null) {
                    val backups = children.filter { (_, name) -> name.startsWith(".$fileName.") && name.endsWith(".backup") }
                    check(backups.size <= 1) { "Multiple previous sidecar backups require recovery" }
                    existing = backups.singleOrNull()?.first?.let {
                        DocumentsContract.renameDocument(contentResolver, it, fileName)
                            ?: error("Cannot restore previous sidecar")
                    }
                }
                val rootDocumentId = FolderScanner.startingDocumentId(treeUri)
                val rootDocumentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocumentId)

                replaceSidecar(
                    create = { DocumentsContract.createDocument(contentResolver, rootDocumentUri, SIDECAR_MIME, tmpName)
                        ?: error("Cannot create temporary sidecar") },
                    write = { temporary ->
                        val wrote = contentResolver.openOutputStream(temporary, "wt")?.use { output ->
                            val writer = BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8), WRITE_BUFFER_CHARS)
                            SidecarCodec.encodeTo(records, writer)
                            writer.flush()
                            true
                        } ?: false
                        check(wrote) { "Cannot write temporary sidecar" }
                    },
                    backup = { existing?.let { DocumentsContract.renameDocument(contentResolver, it, backupName)
                        ?: error("Cannot preserve previous sidecar") } },
                    publish = { temporary -> DocumentsContract.renameDocument(contentResolver, temporary, fileName)
                        ?: error("Cannot publish sidecar") },
                    restore = { previous -> DocumentsContract.renameDocument(contentResolver, previous, fileName)
                        ?: error("Cannot restore previous sidecar") },
                    delete = { uri -> DocumentsContract.deleteDocument(contentResolver, uri) },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "writeSidecar failed for $folderName", e)
                throw e
            }
        }
    }

    private companion object {
        const val TAG = "BpmSidecar"
        const val WRITE_BUFFER_CHARS = 8 * 1024
    }

    private fun readText(uri: Uri): String? = try {
        contentResolver.openInputStream(uri)?.use { input ->
            input.readBytes().toString(Charsets.UTF_8)
        }
    } catch (e: Exception) {
        Log.w(TAG, "read failed for $uri", e)
        null
    }

    private fun sanitizeFileName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
            .take(64)
            .ifBlank { "music" }
}
